package io.flowforge.api.dto;

import io.flowforge.core.model.TaskExecution;
import io.flowforge.core.model.TaskStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record TaskExecutionResponse(

        UUID executionId,
        String taskId,
        String taskName,
        String taskType,
        List<String> dependencies,
        TaskStatus status,
        Instant createdAt,
        Instant startedAt,
        Instant completedAt,
        long durationMs,
        Object result,
        String errorMessage

) {

    public TaskExecutionResponse {
        dependencies = List.copyOf(dependencies);
    }

    public static TaskExecutionResponse from(
            TaskExecution task) {

        return new TaskExecutionResponse(
                task.getExecutionId(),
                task.getDefinition().id(),
                task.getDefinition().name(),
                task.getDefinition().type(),
                task.getDefinition().dependencies(),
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