package io.flowforge.core.model;

import io.flowforge.core.retry.RetryAttempt;
import io.flowforge.core.retry.FailureType;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.List;

public final class TaskExecution {

    private final UUID executionId;
    private final TaskDefinition definition;
    private final Instant createdAt;

    private volatile TaskStatus status;

    private Instant startedAt;
    private Instant completedAt;

    private Object result;
    private String errorMessage;

    private List<RetryAttempt> attempts = List.of();

    public TaskExecution(TaskDefinition definition) {

        this(
                UUID.randomUUID(),
                definition,
                Instant.now(),
                TaskStatus.PENDING,
                null,
                null,
                null,
                null
        );
    }

    private TaskExecution(
            UUID executionId,
            TaskDefinition definition,
            Instant createdAt,
            TaskStatus status,
            Instant startedAt,
            Instant completedAt,
            Object result,
            String errorMessage) {

        this.executionId
                = Objects.requireNonNull(executionId);

        this.definition
                = Objects.requireNonNull(definition);

        this.createdAt
                = Objects.requireNonNull(createdAt);

        this.status
                = Objects.requireNonNull(status);

        this.startedAt = startedAt;
        this.completedAt = completedAt;
        this.result = result;
        this.errorMessage = errorMessage;
    }

    public static TaskExecution restore(
            UUID executionId,
            TaskDefinition definition,
            Instant createdAt,
            TaskStatus status,
            Instant startedAt,
            Instant completedAt,
            Object result,
            String errorMessage) {

        return new TaskExecution(
                executionId,
                definition,
                createdAt,
                status,
                startedAt,
                completedAt,
                result,
                errorMessage
        );
    }

    public static TaskExecution restore(
            UUID executionId,
            TaskDefinition definition,
            Instant createdAt,
            TaskStatus status,
            Instant startedAt,
            Instant completedAt,
            Object result,
            String errorMessage,
            List<RetryAttempt> attempts) {

        Objects.requireNonNull(
                attempts,
                "Attempt history is required"
        );

        TaskExecution execution = restore(
                executionId,
                definition,
                createdAt,
                status,
                startedAt,
                completedAt,
                result,
                errorMessage
        );

        if (!attempts.isEmpty()) {

            if (status != TaskStatus.COMPLETED
                    && status != TaskStatus.FAILED) {

                throw new IllegalArgumentException(
                        "Attempt history requires a completed or failed task"
                );
            }

            execution.attempts = validateAttempts(
                    definition,
                    attempts,
                    status
            );
        }

        return execution;
    }

    public synchronized void start() {

        requireStatus(TaskStatus.PENDING);

        startedAt = Instant.now();
        status = TaskStatus.RUNNING;
    }

    public synchronized boolean tryStart() {

        if (status != TaskStatus.PENDING) {
            return false;
        }

        startedAt = Instant.now();
        status = TaskStatus.RUNNING;

        return true;
    }

    public synchronized void complete(Object result) {

        requireStatus(TaskStatus.RUNNING);

        this.result = result;

        completedAt = Instant.now();
        status = TaskStatus.COMPLETED;
    }

    public synchronized void fail(String errorMessage) {

        requireStatus(TaskStatus.RUNNING);

        this.errorMessage
                = Objects.requireNonNull(errorMessage);

        completedAt = Instant.now();
        status = TaskStatus.FAILED;
    }

    public synchronized void skip() {

        requireStatus(TaskStatus.PENDING);

        completedAt = Instant.now();
        status = TaskStatus.SKIPPED;
    }

    public boolean isTerminal() {

        return switch (status) {

            case COMPLETED, FAILED, SKIPPED, CANCELLED ->
                true;

            default ->
                false;
        };
    }

    public synchronized TaskExecutionSnapshot snapshot() {

        return new TaskExecutionSnapshot(
                executionId,
                definition,
                status,
                createdAt,
                startedAt,
                completedAt,
                result,
                errorMessage,
                attempts
        );
    }

    private static List<RetryAttempt> validateAttempts(
            TaskDefinition definition,
            List<RetryAttempt> attempts,
            TaskStatus expectedStatus) {

        Objects.requireNonNull(
                attempts,
                "Attempt history is required"
        );

        List<RetryAttempt> history
                = List.copyOf(attempts);

        if (history.isEmpty()) {

            throw new IllegalArgumentException(
                    "Attempt history cannot be empty"
            );
        }

        int maxAttempts = definition
                .resiliencePolicy()
                .retryPolicy()
                .maxAttempts();

        if (history.size() > maxAttempts) {

            throw new IllegalArgumentException(
                    "Attempt history exceeds retry policy"
            );
        }

        for (int i = 0; i < history.size(); i++) {

            RetryAttempt attempt = history.get(i);

            if (attempt.attemptNumber() != i + 1) {

                throw new IllegalArgumentException(
                        "Attempt numbers must be consecutive"
                );
            }

            boolean finalAttempt
                    = i == history.size() - 1;

            if (!finalAttempt) {

                if (attempt.successful()) {

                    throw new IllegalArgumentException(
                            "Only final attempt can succeed"
                    );
                }

                if (attempt.failureType()
                        != FailureType.RETRYABLE) {

                    throw new IllegalArgumentException(
                            "Cannot retry a terminal failure"
                    );
                }
            }

            if (attempt.retryDelayMs()
                    > definition.resiliencePolicy()
                            .retryPolicy()
                            .maxDelayMs()) {

                throw new IllegalArgumentException(
                        "Retry delay exceeds policy limit"
                );
            }
        }

        RetryAttempt last = history.getLast();

        if (expectedStatus == TaskStatus.COMPLETED
                && !last.successful()) {

            throw new IllegalArgumentException(
                    "Completed task requires successful final attempt"
            );
        }

        if (expectedStatus == TaskStatus.FAILED
                && last.successful()) {

            throw new IllegalArgumentException(
                    "Failed task cannot end with success"
            );
        }

        if (last.retryDelayMs() != 0) {

            throw new IllegalArgumentException(
                    "Final attempt cannot schedule another retry"
            );
        }

        return history;
    }

    private void requireStatus(TaskStatus expected) {

        if (status != expected) {

            throw new IllegalStateException(
                    "Expected status " + expected
                    + " but found " + status
            );
        }
    }

    public synchronized Duration getDuration() {

        if (startedAt == null) {
            return Duration.ZERO;
        }

        return Duration.between(
                startedAt,
                completedAt == null
                        ? Instant.now()
                        : completedAt
        );
    }

    public synchronized void complete(
            Object result,
            List<RetryAttempt> attempts) {

        requireStatus(TaskStatus.RUNNING);

        List<RetryAttempt> validated
                = validateAttempts(
                        definition,
                        attempts,
                        TaskStatus.COMPLETED
                );

        this.result = result;

        this.attempts = validated;

        completedAt = Instant.now();

        status = TaskStatus.COMPLETED;
    }

    public synchronized void fail(
            String errorMessage,
            List<RetryAttempt> attempts) {

        requireStatus(TaskStatus.RUNNING);

        Objects.requireNonNull(
                errorMessage,
                "Error message is required"
        );

        List<RetryAttempt> validated
                = validateAttempts(
                        definition,
                        attempts,
                        TaskStatus.FAILED
                );

        this.errorMessage = errorMessage;

        this.attempts = validated;

        completedAt = Instant.now();

        status = TaskStatus.FAILED;
    }

    public UUID getExecutionId() {
        return executionId;
    }

    public TaskDefinition getDefinition() {
        return definition;
    }

    public TaskStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public synchronized Instant getStartedAt() {
        return startedAt;
    }

    public synchronized Instant getCompletedAt() {
        return completedAt;
    }

    public synchronized Object getResult() {
        return result;
    }

    public synchronized String getErrorMessage() {
        return errorMessage;
    }

    public synchronized List<RetryAttempt> getAttempts() {

        return attempts;
    }

    public synchronized int getAttemptCount() {

        return attempts.size();
    }

    public synchronized int getRetryCount() {

        return Math.max(0, attempts.size() - 1);
    }

    public synchronized boolean wasRetried() {

        return attempts.size() > 1;
    }

    public synchronized boolean hasAttemptHistory() {

        return !attempts.isEmpty();
    }

    public synchronized long getTotalRetryDelayMs() {

        return attempts.stream()
                .mapToLong(RetryAttempt::retryDelayMs)
                .sum();
    }
}
