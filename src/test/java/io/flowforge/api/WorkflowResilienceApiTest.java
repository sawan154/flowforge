package io.flowforge.api;

import io.flowforge.api.controller.WorkflowController;
import io.flowforge.api.dto.ResilienceDto;
import io.flowforge.api.dto.TaskRequest;
import io.flowforge.api.exception.GlobalExceptionHandler;
import io.flowforge.core.model.WorkflowDefinition;
import io.flowforge.core.resilience.ResiliencePolicy;
import io.flowforge.core.retry.JitterStrategy;
import io.flowforge.core.retry.RetryPolicy;
import io.flowforge.core.timeout.TimeoutPolicy;
import io.flowforge.service.WorkflowService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class WorkflowResilienceApiTest {
    private WorkflowService service;
    private MockMvc mvc;
    private WorkflowDefinition saved;

    @BeforeEach
    void setup() {
        service = mock(WorkflowService.class);
        when(service.createWorkflow(any(WorkflowDefinition.class))).thenAnswer(call -> {
            saved = call.getArgument(0);
            return saved;
        });
        when(service.getWorkflow("wf")).thenAnswer(call -> saved);
        mvc = MockMvcBuilders.standaloneSetup(new WorkflowController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private ResultActions create(String policy) throws Exception {
        String extra = policy == null ? "" : ",\"resilience\":" + policy;
        String json = """
                {"id":"wf","name":"Order","tasks":[
                  {"id":"A","name":"Receive","type":"LOG"},
                  {"id":"B","name":"Check","type":"LOG","dependencies":["A"]%s}
                ]}
                """.formatted(extra);
        return mvc.perform(post("/api/v1/workflows")
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void oldRequestsKeepResilienceDisabled() throws Exception {
        create(null).andExpect(status().isCreated());
        assertEquals(ResiliencePolicy.disabled(), saved.tasks().getLast().resiliencePolicy());
        assertEquals(ResiliencePolicy.disabled(), new TaskRequest("A","A","LOG").resilience().toPolicy());
    }

    @Test
    void emptyPolicyIsDisabled() throws Exception {
        create("{}").andExpect(status().isCreated());
        assertEquals(ResiliencePolicy.disabled(), saved.tasks().getLast().resiliencePolicy());
    }

    @Test
    void timeoutAloneKeepsOneAttempt() throws Exception {
        create("{\"timeoutMs\":600}").andExpect(status().isCreated())
                .andExpect(jsonPath("$.tasks[1].resilience.maxAttempts").value(1))
                .andExpect(jsonPath("$.tasks[1].resilience.timeoutMs").value(600));
    }

    @Test
    void retryDefaultsMatchDomain() throws Exception {
        create("{\"maxAttempts\":3}").andExpect(status().isCreated());
        assertEquals(RetryPolicy.defaultPolicy(), saved.tasks().getLast().resiliencePolicy().retryPolicy());
    }

    @Test
    void roundTripsCustomPolicyAndDependencies() throws Exception {
        create("""
                {"maxAttempts":4,"initialDelayMs":50,"backoffMultiplier":2.5,
                 "maxDelayMs":3000,"timeoutMs":900,"jitterStrategy":"FULL"}
                """).andExpect(status().isCreated())
                .andExpect(jsonPath("$.tasks[0].resilience.maxAttempts").value(1))
                .andExpect(jsonPath("$.tasks[1].resilience.jitterStrategy").value("FULL"));
        assertEquals(new ResiliencePolicy(new RetryPolicy(4, 50, 2.5, 3000),
                new TimeoutPolicy(900), JitterStrategy.FULL), saved.tasks().getLast().resiliencePolicy());
        mvc.perform(get("/api/v1/workflows/wf")).andExpect(status().isOk())
                .andExpect(jsonPath("$.tasks[1].dependencies[0]").value("A"))
                .andExpect(jsonPath("$.tasks[1].resilience.backoffMultiplier").value(2.5))
                .andExpect(jsonPath("$.tasks[1].resilience.maxDelayMs").value(3000));
    }

    @Test
    void rejectsInvalidNestedValuesBeforeSaving() throws Exception {
        for (String invalid : new String[]{"\"maxAttempts\":0", "\"maxAttempts\":11",
                "\"timeoutMs\":-1", "\"timeoutMs\":3600001", "\"initialDelayMs\":-1",
                "\"maxDelayMs\":300001", "\"backoffMultiplier\":0.5", "\"backoffMultiplier\":11"}) {
            create("{" + invalid + "}").andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.details").isNotEmpty());
        }
        verify(service, never()).createWorkflow(any());
    }

    @Test
    void rejectsReversedDelayRange() throws Exception {
        create("{\"maxAttempts\":2,\"initialDelayMs\":500,\"maxDelayMs\":100}")
                .andExpect(status().isBadRequest());
        verify(service, never()).createWorkflow(any());
    }

    @Test
    void rejectsUnknownJitter() throws Exception {
        create("{\"jitterStrategy\":\"BAD\"}").andExpect(status().isBadRequest());
        verify(service, never()).createWorkflow(any());
    }

    @Test
    void preservesEachJitterStrategy() {
        for (JitterStrategy jitter : JitterStrategy.values()) {
            var policy = new ResiliencePolicy(RetryPolicy.defaultPolicy(), new TimeoutPolicy(1000), jitter);
            assertEquals(policy, ResilienceDto.from(policy).toPolicy());
        }
    }
}
