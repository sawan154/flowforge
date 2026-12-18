package io.flowforge.api;

import io.flowforge.api.controller.WorkflowController;
import io.flowforge.api.exception.GlobalExceptionHandler;
import io.flowforge.core.model.WorkflowDefinition;
import io.flowforge.service.WorkflowService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RetryDelayValidationApiTest {
    private WorkflowService service;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        service = mock(WorkflowService.class);
        when(service.createWorkflow(any(WorkflowDefinition.class)))
                .thenAnswer(call -> call.getArgument(0));
        mvc = MockMvcBuilders.standaloneSetup(new WorkflowController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private ResultActions submit(String first, String second) throws Exception {
        String json = """
                {"id":"wf","name":"Order","tasks":[
                    {"id":"A","name":"Receive","type":"LOG","resilience":%s},
                    {"id":"B","name":"Pay","type":"LOG","resilience":%s}
                ]}
                """.formatted(first, second);
        return mvc.perform(post("/api/v1/workflows").contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    private static final String REVERSED =
            "{\"maxAttempts\":3,\"initialDelayMs\":250,\"maxDelayMs\":100}";

    @Test
    void identifiesTheSecondTaskAndField() throws Exception {
        submit("{}", REVERSED).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details['tasks[1].resilience.maxDelayMs']")
                        .value("maxDelayMs must be greater than or equal to initialDelayMs"))
                .andExpect(jsonPath("$.details['tasks[0].resilience.maxDelayMs']").doesNotExist());
        verify(service, never()).createWorkflow(any());
    }

    @Test
    void reportsBothInvalidTasksTogether() throws Exception {
        submit(REVERSED, REVERSED).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details['tasks[0].resilience.maxDelayMs']").exists())
                .andExpect(jsonPath("$.details['tasks[1].resilience.maxDelayMs']").exists());
        verify(service, never()).createWorkflow(any());
    }

    @Test
    void collectsIndependentErrorsInOneResponse() throws Exception {
        submit("{\"timeoutMs\":-1}", REVERSED).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details['tasks[0].resilience.timeoutMs']").exists())
                .andExpect(jsonPath("$.details['tasks[1].resilience.maxDelayMs']").exists());
        verify(service, never()).createWorkflow(any());
    }

    @Test
    void acceptsEqualInitialAndMaximumDelays() throws Exception {
        submit("{}", "{\"maxAttempts\":2,\"initialDelayMs\":50,\"maxDelayMs\":50}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tasks[1].resilience.maxDelayMs").value(50));
    }

    @Test
    void checksTheEffectiveDefaultInitialDelay() throws Exception {
        submit("{\"maxAttempts\":3,\"maxDelayMs\":100}", "null")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details['tasks[0].resilience.maxDelayMs']").exists());
        verify(service, never()).createWorkflow(any());
    }
}
