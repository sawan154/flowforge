package io.flowforge.core.model;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public final class TaskExecution {

    private final UUID executionId;
    private final TaskDefinition definition;
    private final Instant createdAt;

    private volatile TaskStatus status;

    private Instant startedAt;
    private Instant completedAt;

    private Object result;
    private String errorMessage;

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

        this.executionId =
                Objects.requireNonNull(executionId);

        this.definition =
                Objects.requireNonNull(definition);

        this.createdAt =
                Objects.requireNonNull(createdAt);

        this.status =
                Objects.requireNonNull(status);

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

        this.errorMessage =
                Objects.requireNonNull(errorMessage);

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

            case COMPLETED, FAILED,
                    SKIPPED, CANCELLED -> true;

            default -> false;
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
                errorMessage
        );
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
}