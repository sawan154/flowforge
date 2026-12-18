package io.flowforge.api;

import io.flowforge.api.controller.ExecutionController;
import io.flowforge.core.model.*;
import io.flowforge.core.resilience.ResiliencePolicy;
import io.flowforge.core.retry.FailureType;
import io.flowforge.core.retry.RetryAttempt;
import io.flowforge.service.WorkflowService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ExecutionHistoryApiTest {
    @Test
    void detailAndListExposeTheSameRecordedAttempts() throws Exception {
        var definition = new TaskDefinition("A", "Check", "LOG", List.of(),
                ResiliencePolicy.defaultPolicy());
        var start = Instant.parse("2026-01-01T00:00:00Z");
        var end = start.plusMillis(1020);
        var task = TaskExecution.restore(UUID.randomUUID(), definition, start,
                TaskStatus.COMPLETED, start, end, "ok", null, List.of(
                        new RetryAttempt(1, start, start.plusMillis(10), false,
                                FailureType.RETRYABLE, "internal detail", 1000),
                        new RetryAttempt(2, start.plusMillis(1010), end, true, null, null, 0)));
        var id = UUID.randomUUID();
        var workflow = WorkflowExecution.restore(id,
                new WorkflowDefinition("wf", "Order", List.of(definition)),
                List.of(task), start, WorkflowStatus.COMPLETED, start, end, null);
        var service = mock(WorkflowService.class);
        when(service.getExecution(id)).thenReturn(workflow);
        when(service.getAllExecutions()).thenReturn(List.of(workflow));
        var mvc = MockMvcBuilders.standaloneSetup(new ExecutionController(service)).build();

        mvc.perform(get("/api/v1/executions/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tasks[0].taskId").value("A"))
                .andExpect(jsonPath("$.tasks[0].attemptCount").value(2))
                .andExpect(jsonPath("$.tasks[0].retryCount").value(1))
                .andExpect(jsonPath("$.tasks[0].totalRetryDelayMs").value(1000))
                .andExpect(jsonPath("$.tasks[0].attempts[0].failureType").value("RETRYABLE"))
                .andExpect(jsonPath("$.tasks[0].attempts[0].errorMessage").doesNotExist())
                .andExpect(jsonPath("$.tasks[0].attempts[1].successful").value(true));
        mvc.perform(get("/api/v1/executions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].tasks[0].attemptCount").value(2))
                .andExpect(jsonPath("$[0].tasks[0].attempts[0].retryDelayMs").value(1000))
                .andExpect(jsonPath("$[0].tasks[0].attempts[1].attemptNumber").value(2));
    }
}
