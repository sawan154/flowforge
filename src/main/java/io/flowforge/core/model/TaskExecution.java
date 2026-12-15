
package io.flowforge.core.model;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public final class TaskExecution {

    private final UUID executionId;
    private final TaskDefinition definition;
    private final Instant createdAt;

    private TaskStatus status;
    private Instant startedAt;
    private Instant completedAt;

    private Object result;
    private String errorMessage;

    public TaskExecution(TaskDefinition definition) {

        this.executionId = UUID.randomUUID();
        this.definition = Objects.requireNonNull(definition);
        this.createdAt = Instant.now();
        this.status = TaskStatus.PENDING;
    }

    public void start() {

        requireStatus(TaskStatus.PENDING);

        this.startedAt = Instant.now();
        this.status = TaskStatus.RUNNING;
    }

    public void complete(Object result) {

        requireStatus(TaskStatus.RUNNING);

        this.result = result;
        this.completedAt = Instant.now();
        this.status = TaskStatus.COMPLETED;
    }

    public void fail(String errorMessage) {

        requireStatus(TaskStatus.RUNNING);

        this.errorMessage = Objects.requireNonNull(errorMessage);
        this.completedAt = Instant.now();
        this.status = TaskStatus.FAILED;
    }

    public void skip() {

        requireStatus(TaskStatus.PENDING);

        this.completedAt = Instant.now();
        this.status = TaskStatus.SKIPPED;
    }

    private void requireStatus(TaskStatus expected) {

        if (status != expected) {
            throw new IllegalStateException(
                    "Expected status " + expected
                    + " but found " + status);
        }
    }

    public Duration getDuration() {

        if (startedAt == null) {
            return Duration.ZERO;
        }

        Instant end = completedAt != null
                ? completedAt
                : Instant.now();

        return Duration.between(startedAt, end);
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

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public Object getResult() {
        return result;
    }

    public String getErrorMessage() {
        return errorMessage;
    }
}
