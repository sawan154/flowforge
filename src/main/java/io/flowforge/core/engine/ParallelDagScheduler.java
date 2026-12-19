package io.flowforge.core.engine;

import io.flowforge.core.concurrency.BoundedTaskRunner;
import io.flowforge.core.executor.TaskExecutorRegistry;
import io.flowforge.core.graph.WorkflowGraph;
import io.flowforge.core.graph.WorkflowValidator;
import io.flowforge.core.model.TaskExecution;
import io.flowforge.core.model.TaskStatus;
import io.flowforge.core.model.WorkflowDefinition;
import io.flowforge.core.model.WorkflowExecution;
import io.flowforge.core.concurrency.SharedTaskExecutor;
import io.flowforge.core.resilience.ResilientTaskExecutor;
import io.flowforge.core.retry.RetryExecutor;
import io.flowforge.core.timeout.TimeoutExecutor;
import io.flowforge.config.SchedulerProperties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;

public final class ParallelDagScheduler {

    private static final Logger logger
            = LoggerFactory.getLogger(
                    ParallelDagScheduler.class
            );


    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ExecutionObserver observer;

    private final WorkflowTaskRunner taskRunner;

    private final WorkflowValidator validator;

    private final SharedTaskExecutor sharedExecutor;

    private final int maxConcurrency;

    public ParallelDagScheduler(
            TaskExecutorRegistry registry,
            int maxConcurrency) {

        if (maxConcurrency <= 0) {

            throw new IllegalArgumentException(
                    "Maximum concurrency must be positive"
            );
        }

        this.maxConcurrency = maxConcurrency;

        this.validator = new WorkflowValidator();

        this.sharedExecutor = null;

        this.taskRunner = new WorkflowTaskRunner(
                Objects.requireNonNull(registry),
                new ResilientTaskExecutor(
                        new RetryExecutor(),
                        new TimeoutExecutor(maxConcurrency)
                )
        );
    }

    public ParallelDagScheduler(
            TaskExecutorRegistry registry,
            SharedTaskExecutor sharedExecutor,
            SchedulerProperties properties,
            WorkflowValidator validator) {

        this(
                registry,
                sharedExecutor,
                properties,
                validator,
                new ResilientTaskExecutor(
                        new RetryExecutor(),
                        new TimeoutExecutor(
                                properties.workflowConcurrency()
                        )
                )
        );
    }

    public ParallelDagScheduler(
            TaskExecutorRegistry registry,
            SharedTaskExecutor sharedExecutor,
            SchedulerProperties properties,
            WorkflowValidator validator,
            ResilientTaskExecutor resilientExecutor) {

        this.sharedExecutor = Objects.requireNonNull(
                sharedExecutor,
                "Shared executor is required"
        );

        this.validator = Objects.requireNonNull(
                validator,
                "Workflow validator is required"
        );

        this.maxConcurrency
                = Objects.requireNonNull(properties)
                        .workflowConcurrency();

        this.taskRunner = new WorkflowTaskRunner(
                registry,
                resilientExecutor
        );
    }

    public WorkflowExecution execute(
            WorkflowDefinition definition)
            throws InterruptedException {

        Objects.requireNonNull(definition, "Workflow definition is required");
        return executePending(new WorkflowExecution(definition));
    }

    /** Runs a previously allocated execution synchronously, preserving all execution IDs. */
    public WorkflowExecution executePending(WorkflowExecution workflow) throws InterruptedException {
        WorkflowGraph graph = PendingWorkflowClaim.validateAndStart(workflow, validator);
        WorkflowExecution result = executeClaimed(workflow, graph);
        if (observer != null) observer.finished(result, io.flowforge.core.model.ExecutionMode.PARALLEL);
        return result;
    }

    private WorkflowExecution executeClaimed(WorkflowExecution workflow, WorkflowGraph graph) throws InterruptedException {
        WorkflowDefinition definition = workflow.getDefinition();

        Map<String, TaskExecution> taskLookup
                = buildTaskLookup(workflow);

        Map<String, Integer> remainingDependencies
                = graph.copyInDegrees();

        Deque<String> readyQueue
                = new ArrayDeque<>(graph.getRootTasks());

        BlockingQueue<FutureTask<String>> completionQueue
                = new LinkedBlockingQueue<>();

        List<String> failedTasks = new ArrayList<>();

        int runningTasks = 0;
        int processedTasks = 0;

        logger.info(
                "Starting parallel workflow: id={}, concurrency={}",
                definition.id(),
                maxConcurrency
        );

        try (BoundedTaskRunner runner
                = sharedExecutor == null
                        ? new BoundedTaskRunner(maxConcurrency)
                        : null) {

            while (processedTasks < graph.getVertexCount()) {

                if (workflow.isCancellationRequested() && runningTasks == 0) {
                    workflow.finishCancellation();
                    return workflow;
                }
                while (!workflow.isCancellationRequested() && !readyQueue.isEmpty()
                        && runningTasks < maxConcurrency) {

                    String taskId
                            = readyQueue.removeFirst();

                    TaskExecution task
                            = taskLookup.get(taskId);

                    if (!dependenciesSatisfied(
                            graph,
                            taskId,
                            taskLookup)) {

                        task.skip();

                        processedTasks++;

                        resolveDependents(
                                graph,
                                taskId,
                                remainingDependencies,
                                readyQueue
                        );

                        continue;
                    }

                    FutureTask<String> future
                            = new FutureTask<>(() -> {

                                if (workflow.enterTask()) {
                                    try {
                                        executeTask(task);
                                    } finally {
                                        workflow.leaveTask();
                                    }
                                } else {
                                    task.skip();
                                }

                                return taskId;
                            });

                    java.util.concurrent.Callable<Void> worker = () -> {

                        future.run();

                        completionQueue.add(future);

                        return null;
                    };

                    if (sharedExecutor != null) {

                        sharedExecutor.submit(worker);

                    } else {

                        runner.submit(worker);
                    }

                    runningTasks++;
                }

                if (runningTasks == 0) {
                    if (workflow.isCancellationRequested()) {
                        workflow.finishCancellation();
                        return workflow;
                    }

                    if (processedTasks
                            == graph.getVertexCount()) {
                        break;
                    }

                    throw new IllegalStateException(
                            "Scheduler stalled with unfinished tasks"
                    );
                }

                FutureTask<String> completed
                        = completionQueue.take();

                String completedTaskId;

                try {

                    completedTaskId = completed.get();

                } catch (ExecutionException exception) {

                    throw new IllegalStateException(
                            "Unexpected scheduler worker failure",
                            exception.getCause()
                    );
                }

                runningTasks--;
                processedTasks++;

                TaskExecution completedTask
                        = taskLookup.get(completedTaskId);

                if (completedTask.getStatus()
                        == TaskStatus.FAILED) {

                    failedTasks.add(completedTaskId);
                }

                resolveDependents(
                        graph,
                        completedTaskId,
                        remainingDependencies,
                        readyQueue
                );
            }
        }

        if (!workflow.allTasksTerminal()) {

            throw new IllegalStateException(
                    "Workflow contains unfinished tasks"
            );
        }

        if (failedTasks.isEmpty()) {

            workflow.complete();

        } else {

            failedTasks.sort(String::compareTo);

            workflow.fail(
                    "Workflow failed. Failed tasks: "
                    + String.join(", ", failedTasks)
            );
        }

        logger.info(
                "Parallel workflow finished: id={}, status={}, duration={}",
                workflow.getExecutionId(),
                workflow.getStatus(),
                workflow.getDuration()
        );

        return workflow;
    }

    private Map<String, TaskExecution> buildTaskLookup(
            WorkflowExecution workflow) {

        Map<String, TaskExecution> lookup
                = new HashMap<>();

        for (TaskExecution task
                : workflow.getTaskExecutions()) {

            lookup.put(
                    task.getDefinition().id(),
                    task
            );
        }

        return lookup;
    }

    private boolean dependenciesSatisfied(
            WorkflowGraph graph,
            String taskId,
            Map<String, TaskExecution> taskLookup) {

        for (String dependency
                : graph.getDependencies(taskId)) {

            if (taskLookup.get(dependency).getStatus()
                    != TaskStatus.COMPLETED) {

                return false;
            }
        }

        return true;
    }

    private void resolveDependents(
            WorkflowGraph graph,
            String completedTaskId,
            Map<String, Integer> remainingDependencies,
            Deque<String> readyQueue) {

        for (String dependent
                : graph.getDependents(completedTaskId)) {

            int remaining
                    = remainingDependencies.compute(
                            dependent,
                            (id, count) -> count - 1
                    );

            if (remaining < 0) {

                throw new IllegalStateException(
                        "Negative dependency count: "
                        + dependent
                );
            }

            if (remaining == 0) {

                readyQueue.addLast(dependent);
            }
        }
    }

    private void executeTask(TaskExecution task) {

        taskRunner.execute(task);
    }
}
