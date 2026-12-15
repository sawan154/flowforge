
package io.flowforge.api.dto;

import io.flowforge.core.model.WorkflowExecution;
import io.flowforge.core.model.WorkflowStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record WorkflowExecutionResponse(

        UUID executionId,
        String workflowId,
        String workflowName,
        WorkflowStatus status,
        Instant createdAt,
        Instant startedAt,
        Instant completedAt,
        long durationMs,
        String errorMessage,
        List<TaskExecutionResponse> tasks

) {

    public static WorkflowExecutionResponse from(
            WorkflowExecution workflow) {

        return new WorkflowExecutionResponse(
                workflow.getExecutionId(),
                workflow.getDefinition().id(),
                workflow.getDefinition().name(),
                workflow.getStatus(),
                workflow.getCreatedAt(),
                workflow.getStartedAt(),
                workflow.getCompletedAt(),
                workflow.getDuration().toMillis(),
                workflow.getErrorMessage(),
                workflow.getTaskExecutions()
                        .stream()
                        .map(TaskExecutionResponse::from)
                        .toList()
        );
    }
}
