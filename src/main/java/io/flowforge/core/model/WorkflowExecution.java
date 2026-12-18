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

    private volatile WorkflowStatus status;
    private boolean cancellationRequested;
    private final java.util.Set<Thread> workers = new java.util.HashSet<>();

    // The same monitor orders task admission, interruption, release and terminal transitions.
    public synchronized boolean requestCancellation() {
        if (isTerminal()) return false;
        if (!cancellationRequested) {
            cancellationRequested = true;
            workers.forEach(Thread::interrupt);
        }
        return true;
    }

    public synchronized boolean isCancellationRequested() {
        return cancellationRequested;
    }

    public synchronized boolean enterTask() {
        requireStatus(WorkflowStatus.RUNNING);
        if (cancellationRequested) return false;
        if (!workers.add(Thread.currentThread())) throw new IllegalStateException("Nested task");
        return true;
    }

    public synchronized void leaveTask() {
        if (!workers.remove(Thread.currentThread())) throw new IllegalStateException("Unknown worker");
        // Do not transfer a cancellation interrupt to persistence or the next job.
        if (cancellationRequested) Thread.interrupted();
    }

    public synchronized void finishCancellation() {
        if (!cancellationRequested || isTerminal() || !workers.isEmpty()
                || taskExecutions.stream().anyMatch(t -> t.getStatus() == TaskStatus.RUNNING)) {
            throw new IllegalStateException("Cannot finalize cancellation");
        }
        taskExecutions.stream().filter(t -> t.getStatus() == TaskStatus.PENDING)
                .forEach(TaskExecution::skip);
        completedAt = Instant.now();
        errorMessage = "Cancelled by request";
        status = WorkflowStatus.CANCELLED;
    }

    private Instant startedAt;
    private Instant completedAt;
    private String errorMessage;

    public WorkflowExecution(
            WorkflowDefinition definition) {

        this(
                UUID.randomUUID(),
                definition,
                definition.tasks()
                        .stream()
                        .map(TaskExecution::new)
                        .toList(),
                Instant.now(),
                WorkflowStatus.PENDING,
                null,
                null,
                null
        );
    }

    private WorkflowExecution(
            UUID executionId,
            WorkflowDefinition definition,
            List<TaskExecution> taskExecutions,
            Instant createdAt,
            WorkflowStatus status,
            Instant startedAt,
            Instant completedAt,
            String errorMessage) {

        this.executionId =
                Objects.requireNonNull(executionId);

        this.definition =
                Objects.requireNonNull(definition);

        this.taskExecutions =
                List.copyOf(taskExecutions);

        this.createdAt =
                Objects.requireNonNull(createdAt);

        this.status =
                Objects.requireNonNull(status);

        this.startedAt = startedAt;
        this.completedAt = completedAt;
        this.errorMessage = errorMessage;

        validateTaskExecutions();
    }

    public static WorkflowExecution restore(
            UUID executionId,
            WorkflowDefinition definition,
            List<TaskExecution> taskExecutions,
            Instant createdAt,
            WorkflowStatus status,
            Instant startedAt,
            Instant completedAt,
            String errorMessage) {

        return new WorkflowExecution(
                executionId,
                definition,
                taskExecutions,
                createdAt,
                status,
                startedAt,
                completedAt,
                errorMessage
        );
    }

    private void validateTaskExecutions() {

        if (definition.tasks().size()
                != taskExecutions.size()) {

            throw new IllegalArgumentException(
                    "Task execution count does not "
                            + "match workflow definition"
            );
        }

        for (int i = 0; i < taskExecutions.size(); i++) {

            if (!definition.tasks().get(i).equals(
                    taskExecutions.get(i).getDefinition())) {

                throw new IllegalArgumentException(
                        "Task execution does not match "
                                + "workflow definition at position "
                                + i
                );
            }
        }
    }

        public synchronized void start() {
        requireStatus(WorkflowStatus.PENDING);

        startedAt = Instant.now();
        status = WorkflowStatus.RUNNING;
    }

    public synchronized void complete() {
        if (cancellationRequested && status == WorkflowStatus.RUNNING) {
            finishCancellation();
            return;
        }
        requireStatus(WorkflowStatus.RUNNING);

        boolean allCompleted =
                taskExecutions.stream()
                        .allMatch(task ->
                                task.getStatus()
                                        == TaskStatus.COMPLETED);

        if (!allCompleted) {
            throw new IllegalStateException(
                    "Not all tasks are completed"
            );
        }

        completedAt = Instant.now();
        status = WorkflowStatus.COMPLETED;
    }

    public synchronized void fail(String errorMessage) {
        if (cancellationRequested && status == WorkflowStatus.RUNNING) {
            finishCancellation();
            return;
        }
        requireStatus(WorkflowStatus.RUNNING);

        Objects.requireNonNull(errorMessage);

        boolean hasRunningTasks =
                taskExecutions.stream()
                        .anyMatch(task ->
                                task.getStatus()
                                        == TaskStatus.RUNNING);

        if (hasRunningTasks) {
            throw new IllegalStateException(
                    "Cannot fail workflow with running tasks"
            );
        }

        taskExecutions.stream()
                .filter(task ->
                        task.getStatus() == TaskStatus.PENDING)
                .forEach(TaskExecution::skip);

        this.errorMessage = errorMessage;
        completedAt = Instant.now();
        status = WorkflowStatus.FAILED;
    }

    private void requireStatus(WorkflowStatus expected) {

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

    public synchronized Instant getStartedAt() {
        return startedAt;
    }

    public synchronized Instant getCompletedAt() {
        return completedAt;
    }

        public synchronized String getErrorMessage() {
        return errorMessage;
    }
    public synchronized boolean tryStart() {

    if (status != WorkflowStatus.PENDING) {
        return false;
    }

    startedAt = Instant.now();
    status = WorkflowStatus.RUNNING;

    return true;
}

public boolean isTerminal() {

    return switch (status) {

        case COMPLETED, FAILED, CANCELLED -> true;

        default -> false;
    };
}

public boolean allTasksTerminal() {

    return taskExecutions.stream()
            .allMatch(TaskExecution::isTerminal);
}

public synchronized WorkflowExecutionSnapshot snapshot() {

    List<TaskExecutionSnapshot> taskSnapshots =
            taskExecutions.stream()
                    .map(TaskExecution::snapshot)
                    .toList();

    return new WorkflowExecutionSnapshot(
            executionId,
            definition,
            status,
            createdAt,
            startedAt,
            completedAt,
            errorMessage,
            taskSnapshots
    );
}
}
