
package io.flowforge.core.model;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public final class WorkflowExecution {

    private final UUID executionId;
    private final WorkflowDefinition definition;
    private final List<TaskExecution> taskExecutions;
    private final Instant createdAt;

    private WorkflowStatus status;
    private Instant startedAt;
    private Instant completedAt;
    private String errorMessage;

    public WorkflowExecution(WorkflowDefinition definition) {

        this.executionId = UUID.randomUUID();
        this.definition = Objects.requireNonNull(definition);
        this.createdAt = Instant.now();
        this.status = WorkflowStatus.PENDING;

        this.taskExecutions = definition.tasks()
                .stream()
                .map(TaskExecution::new)
                .toList();
    }

    public void start() {

        requireStatus(WorkflowStatus.PENDING);

        this.startedAt = Instant.now();
        this.status = WorkflowStatus.RUNNING;
    }

    public void complete() {

        requireStatus(WorkflowStatus.RUNNING);

        boolean allCompleted = taskExecutions.stream()
                .allMatch(task ->
                        task.getStatus() == TaskStatus.COMPLETED);

        if (!allCompleted) {
            throw new IllegalStateException(
                    "Cannot complete workflow with unfinished tasks");
        }

        this.completedAt = Instant.now();
        this.status = WorkflowStatus.COMPLETED;
    }

    public void fail(String errorMessage) {

        requireStatus(WorkflowStatus.RUNNING);

        String message = Objects.requireNonNull(errorMessage);

        boolean hasRunningTasks = taskExecutions.stream()
                .anyMatch(task ->
                        task.getStatus() == TaskStatus.RUNNING);

        if (hasRunningTasks) {
            throw new IllegalStateException(
                    "Running tasks must be resolved first");
        }

        for (TaskExecution task : taskExecutions) {
            if (task.getStatus() == TaskStatus.PENDING) {
                task.skip();
            }
        }

        this.errorMessage = message;
        this.completedAt = Instant.now();
        this.status = WorkflowStatus.FAILED;
    }

    private void requireStatus(WorkflowStatus expected) {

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

    public WorkflowDefinition getDefinition() {
        return definition;
    }

    public List<TaskExecution> getTaskExecutions() {
        return taskExecutions;
    }

    public WorkflowStatus getStatus() {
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

    public String getErrorMessage() {
        return errorMessage;
    }
}

