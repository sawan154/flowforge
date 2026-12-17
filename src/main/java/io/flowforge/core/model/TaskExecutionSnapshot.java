package io.flowforge.core.model;

import io.flowforge.core.retry.RetryAttempt;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record TaskExecutionSnapshot(

        UUID executionId,

        TaskDefinition definition,

        TaskStatus status,

        Instant createdAt,

        Instant startedAt,

        Instant completedAt,

        Object result,

        String errorMessage,

        List<RetryAttempt> attempts

) {

    public TaskExecutionSnapshot {

        Objects.requireNonNull(
                attempts,
                "Attempt history is required"
        );

        attempts = List.copyOf(attempts);
    }

    public TaskExecutionSnapshot(
            UUID executionId,
            TaskDefinition definition,
            TaskStatus status,
            Instant createdAt,
            Instant startedAt,
            Instant completedAt,
            Object result,
            String errorMessage) {

        this(
                executionId,
                definition,
                status,
                createdAt,
                startedAt,
                completedAt,
                result,
                errorMessage,
                List.of()
        );
    }

    public int attemptCount() {

        return attempts.size();
    }

    public int retryCount() {

        return Math.max(
                0,
                attempts.size() - 1
        );
    }

    public boolean wasRetried() {

        return attempts.size() > 1;
    }

    public boolean hasAttemptHistory() {

        return !attempts.isEmpty();
    }

    public long totalRetryDelayMs() {

        return attempts.stream()
                .mapToLong(RetryAttempt::retryDelayMs)
                .sum();
    }
}