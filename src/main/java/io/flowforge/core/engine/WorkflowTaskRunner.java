package io.flowforge.core.engine;

import io.flowforge.core.executor.TaskExecutor;
import io.flowforge.core.executor.TaskExecutorRegistry;

import io.flowforge.core.model.TaskExecution;

import io.flowforge.core.resilience.ResilientTaskExecutor;

import io.flowforge.core.retry.AttemptRecorder;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;

public final class WorkflowTaskRunner {

    private static final Logger logger =
            LoggerFactory.getLogger(
                    WorkflowTaskRunner.class
            );

    private final TaskExecutorRegistry registry;

    private final ResilientTaskExecutor resilientExecutor;

    public WorkflowTaskRunner(
            TaskExecutorRegistry registry,
            ResilientTaskExecutor resilientExecutor) {

        this.registry = Objects.requireNonNull(
                registry,
                "Task executor registry is required"
        );

        this.resilientExecutor = Objects.requireNonNull(
                resilientExecutor,
                "Resilient executor is required"
        );
    }

    public boolean execute(TaskExecution task) {

        Objects.requireNonNull(
                task,
                "Task execution is required"
        );

        if (!task.tryStart()) {

            throw new IllegalStateException(
                    "Task already claimed: "
                            + task.getDefinition().id()
            );
        }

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

            handleFailure(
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

    private void handleFailure(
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