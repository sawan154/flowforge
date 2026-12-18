package io.flowforge.api.dto;

import io.flowforge.core.model.TaskExecution;
import io.flowforge.core.model.TaskExecutionSnapshot;
import io.flowforge.core.model.TaskStatus;

import java.time.Duration;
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
        String errorMessage,
        int attemptCount,
        int retryCount,
        long totalRetryDelayMs,
        List<RetryAttemptResponse> attempts
) {
    public TaskExecutionResponse {
        dependencies = List.copyOf(dependencies);
        attempts = List.copyOf(attempts);
    }

    // Older callers and historical records can lack attempt data.
    public TaskExecutionResponse(
            UUID executionId, String taskId, String taskName, String taskType,
            List<String> dependencies, TaskStatus status, Instant createdAt,
            Instant startedAt, Instant completedAt, long durationMs,
            Object result, String errorMessage) {
        this(executionId, taskId, taskName, taskType, dependencies, status,
                createdAt, startedAt, completedAt, durationMs, result, errorMessage,
                0, 0, 0L, List.of());
    }

    public static TaskExecutionResponse from(TaskExecution task) {
        return fromSnapshot(task.snapshot());
    }

    public static TaskExecutionResponse fromSnapshot(TaskExecutionSnapshot snapshot) {
        var definition = snapshot.definition();
        long durationMs = snapshot.startedAt() == null ? 0L : Duration.between(
                snapshot.startedAt(),
                snapshot.completedAt() == null ? Instant.now() : snapshot.completedAt()
        ).toMillis();

        return new TaskExecutionResponse(
                snapshot.executionId(),
                definition.id(),
                definition.name(),
                definition.type(),
                definition.dependencies(),
                snapshot.status(),
                snapshot.createdAt(),
                snapshot.startedAt(),
                snapshot.completedAt(),
                durationMs,
                snapshot.result(),
                snapshot.errorMessage(),
                snapshot.attemptCount(),
                snapshot.retryCount(),
                snapshot.totalRetryDelayMs(),
                snapshot.attempts().stream().map(RetryAttemptResponse::from).toList()
        );
    }
}
