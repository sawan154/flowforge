package io.flowforge.api;

import io.flowforge.api.controller.WorkflowController;
import io.flowforge.api.exception.GlobalExceptionHandler;
import io.flowforge.core.exception.WorkflowInterruptedException;
import io.flowforge.core.model.ExecutionMode;
import io.flowforge.service.WorkflowService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request
        .MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result
        .MockMvcResultMatchers.*;

class WorkflowInterruptionApiTest {

    private WorkflowService workflowService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {

        workflowService = mock(WorkflowService.class);

        var controller =
                new WorkflowController(workflowService);

        mockMvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(
                        new GlobalExceptionHandler()
                )
                .build();
    }

    @Test
    void shouldReturn503ForInterruptedParallelExecution()
            throws Exception {

        when(workflowService.executeWorkflow(
                "workflow-1",
                ExecutionMode.PARALLEL
        )).thenThrow(
                new WorkflowInterruptedException(
                        "Execution interrupted",
                        new InterruptedException()
                )
        );

        mockMvc.perform(
                post("/api/v1/workflows/workflow-1/execute")
                        .param("mode", "PARALLEL")
        )
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.status").value(503))
        .andExpect(jsonPath("$.message")
                .value("Workflow execution was interrupted"));
    }

    @Test
    void shouldReturn503ForInterruptedAutoExecution()
            throws Exception {

        when(workflowService.executeWorkflow(
                "workflow-2",
                ExecutionMode.AUTO
        )).thenThrow(
                new WorkflowInterruptedException(
                        "Execution interrupted",
                        new InterruptedException()
                )
        );

        mockMvc.perform(
                post("/api/v1/workflows/workflow-2/execute")
                        .param("mode", "AUTO")
        )
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.status").value(503));
    }

    @Test
    void shouldNotExposeInternalExceptionDetails()
            throws Exception {

        when(workflowService.executeWorkflow(
                "workflow-3",
                ExecutionMode.PARALLEL
        )).thenThrow(
                new WorkflowInterruptedException(
                        "Internal scheduler failure",
                        new InterruptedException(
                                "Sensitive internal information"
                        )
                )
        );

        mockMvc.perform(
                post("/api/v1/workflows/workflow-3/execute")
                        .param("mode", "PARALLEL")
        )
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.message")
                .value("Workflow execution was interrupted"))
        .andExpect(jsonPath("$.stackTrace").doesNotExist())
        .andExpect(jsonPath("$.cause").doesNotExist());
    }

    @Test
    void shouldPreserveRequestPathInErrorResponse()
            throws Exception {

        when(workflowService.executeWorkflow(
                "workflow-4",
                ExecutionMode.PARALLEL
        )).thenThrow(
                new WorkflowInterruptedException(
                        "Interrupted",
                        new InterruptedException()
                )
        );

        mockMvc.perform(
                post("/api/v1/workflows/workflow-4/execute")
                        .param("mode", "PARALLEL")
        )
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.path")
                .value("/api/v1/workflows/workflow-4/execute"));
    }

    @Test
    void shouldRejectInvalidModeBeforeCallingService()
            throws Exception {

        mockMvc.perform(
                post("/api/v1/workflows/workflow-5/execute")
                        .param("mode", "INVALID")
        )
        .andExpect(status().isBadRequest());

        verifyNoInteractions(workflowService);
    }
}