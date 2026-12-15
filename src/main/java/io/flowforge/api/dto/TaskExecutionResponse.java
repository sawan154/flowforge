
package io.flowforge.api.dto;

import io.flowforge.core.model.TaskExecution;
import io.flowforge.core.model.TaskStatus;

import java.time.Instant;
import java.util.UUID;

public record TaskExecutionResponse(

        UUID executionId,
        String taskId,
        String taskName,
        String taskType,
        TaskStatus status,
        Instant createdAt,
        Instant startedAt,
        Instant completedAt,
        long durationMs,
        Object result,
        String errorMessage

) {

    public static TaskExecutionResponse from(
            TaskExecution task) {

        return new TaskExecutionResponse(
                task.getExecutionId(),
                task.getDefinition().id(),
                task.getDefinition().name(),
                task.getDefinition().type(),
                task.getStatus(),
                task.getCreatedAt(),
                task.getStartedAt(),
                task.getCompletedAt(),
                task.getDuration().toMillis(),
                task.getResult(),
                task.getErrorMessage()
        );
    }
}
