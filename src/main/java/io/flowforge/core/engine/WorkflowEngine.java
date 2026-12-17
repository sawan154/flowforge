package io.flowforge.core.engine;

import io.flowforge.core.executor.TaskExecutor;
import io.flowforge.core.executor.TaskExecutorRegistry;

import io.flowforge.core.graph.TopologicalSorter;
import io.flowforge.core.graph.WorkflowGraph;
import io.flowforge.core.graph.WorkflowValidator;

import io.flowforge.core.model.TaskExecution;
import io.flowforge.core.model.TaskStatus;
import io.flowforge.core.model.WorkflowDefinition;
import io.flowforge.core.model.WorkflowExecution;

import io.flowforge.core.resilience.ResilientTaskExecutor;

import io.flowforge.core.retry.AttemptRecorder;
import io.flowforge.core.retry.RetryExecutor;

import io.flowforge.core.timeout.TimeoutExecutor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public final class WorkflowEngine {

    private static final Logger logger =
            LoggerFactory.getLogger(WorkflowEngine.class);

    private final TaskExecutorRegistry registry;

    private final ResilientTaskExecutor resilientExecutor;

    private final WorkflowValidator validator;

    private final TopologicalSorter sorter =
            new TopologicalSorter();

    @Autowired
    public WorkflowEngine(
            TaskExecutorRegistry registry,
            ResilientTaskExecutor resilientExecutor,
            WorkflowValidator validator) {

        this.registry = Objects.requireNonNull(
                registry,
                "Task executor registry is required"
        );

        this.resilientExecutor = Objects.requireNonNull(
                resilientExecutor,
                "Resilient executor is required"
        );

        this.validator = Objects.requireNonNull(
                validator,
                "Workflow validator is required"
        );
    }

    // Compatibility constructor for existing standalone tests.
    public WorkflowEngine(TaskExecutorRegistry registry) {

        this(
                registry,
                new ResilientTaskExecutor(
                        new RetryExecutor(),
                        new TimeoutExecutor(16)
                ),
                new WorkflowValidator()
        );
    }

    public WorkflowExecution execute(
            WorkflowDefinition definition) {

        WorkflowGraph graph =
                validator.validate(definition);

        WorkflowExecution workflow =
                new WorkflowExecution(definition);

        workflow.start();

        logger.info(
                "Starting workflow: id={}, executionId={}",
                definition.id(),
                workflow.getExecutionId()
        );

        if (graph.getEdgeCount() == 0) {

            executeSequentially(workflow);

        } else {

            executeUsingDependencies(
                    workflow,
                    graph
            );
        }

        logger.info(
                "Workflow finished: executionId={}, status={}, duration={}",
                workflow.getExecutionId(),
                workflow.getStatus(),
                workflow.getDuration()
        );

        return workflow;
    }

    private void executeSequentially(
            WorkflowExecution workflow) {

        for (TaskExecution task :
                workflow.getTaskExecutions()) {

            boolean successful = executeTask(task);

            if (!successful) {

                workflow.fail(
                        "Task failed: "
                                + task.getDefinition().id()
                                + " - "
                                + task.getErrorMessage()
                );

                return;
            }
        }

        workflow.complete();
    }

    private void executeUsingDependencies(
            WorkflowExecution workflow,
            WorkflowGraph graph) {

        List<String> executionOrder =
                sorter.sort(graph);

        Map<String, TaskExecution> taskLookup =
                new HashMap<>();

        for (TaskExecution task :
                workflow.getTaskExecutions()) {

            taskLookup.put(
                    task.getDefinition().id(),
                    task
            );
        }

        List<String> failedTasks =
                new ArrayList<>();

        for (String taskId : executionOrder) {

            if (Thread.currentThread().isInterrupted()) {

                workflow.fail(
                        "Workflow execution interrupted"
                );

                return;
            }

            TaskExecution task =
                    taskLookup.get(taskId);

            boolean dependenciesSatisfied =
                    areDependenciesSatisfied(
                            graph,
                            taskId,
                            taskLookup
                    );

            if (!dependenciesSatisfied) {

                task.skip();

                logger.warn(
                        "Skipping task {} because a dependency did not complete",
                        taskId
                );

                continue;
            }

            boolean successful = executeTask(task);

            if (!successful) {

                failedTasks.add(taskId);
            }
        }

        if (!failedTasks.isEmpty()) {

            workflow.fail(
                    "Workflow failed. Failed tasks: "
                            + String.join(", ", failedTasks)
            );

            return;
        }

        workflow.complete();
    }

    private boolean areDependenciesSatisfied(
            WorkflowGraph graph,
            String taskId,
            Map<String, TaskExecution> taskLookup) {

        for (String dependencyId :
                graph.getDependencies(taskId)) {

            TaskExecution dependency =
                    taskLookup.get(dependencyId);

            if (dependency.getStatus()
                    != TaskStatus.COMPLETED) {

                return false;
            }
        }

        return true;
    }

    private boolean executeTask(TaskExecution task) {

        task.start();

        var definition = task.getDefinition();

        var recorder = new AttemptRecorder();

        Object result;

        try {

            TaskExecutor executor =
                    registry.getExecutor(
                            definition.type()
                    );

            var executionResult =
                    resilientExecutor.execute(

                            () -> executor.execute(
                                    definition
                            ),

                            definition.resiliencePolicy(),

                            recorder
                    );

            result = executionResult.result();

        } catch (Exception exception) {

            handleTaskFailure(
                    task,
                    recorder,
                    exception
            );

            return false;
        }

        task.complete(
                result,
                recorder.snapshot()
        );

        logger.info(
                "Task completed: id={}, attempts={}, retries={}, duration={}",
                definition.id(),
                task.getAttemptCount(),
                task.getRetryCount(),
                task.getDuration()
        );

        return true;
    }

    private void handleTaskFailure(
            TaskExecution task,
            AttemptRecorder recorder,
            Exception exception) {

        if (exception instanceof InterruptedException) {

            Thread.currentThread().interrupt();
        }

        String message = exception.getMessage();

        if (message == null || message.isBlank()) {

            message = exception.getClass()
                    .getSimpleName();
        }

        if (recorder.isEmpty()) {

            task.fail(message);

        } else {

            task.fail(
                    message,
                    recorder.terminalSnapshot()
            );
        }

        logger.error(
                "Task failed: id={}, attempts={}, retries={}",
                task.getDefinition().id(),
                task.getAttemptCount(),
                task.getRetryCount(),
                exception
        );
    }
}