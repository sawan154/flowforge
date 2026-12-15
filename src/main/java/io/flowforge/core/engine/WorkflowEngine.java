
package io.flowforge.core.engine;

import io.flowforge.core.executor.TaskExecutor;
import io.flowforge.core.executor.TaskExecutorRegistry;
import io.flowforge.core.model.TaskExecution;
import io.flowforge.core.model.WorkflowDefinition;
import io.flowforge.core.model.WorkflowExecution;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public final class WorkflowEngine {

    private static final Logger logger =
            LoggerFactory.getLogger(WorkflowEngine.class);

    private final TaskExecutorRegistry registry;

    public WorkflowEngine(TaskExecutorRegistry registry) {
        this.registry = registry;
    }

    public WorkflowExecution execute(
            WorkflowDefinition definition) {

        WorkflowExecution workflow =
                new WorkflowExecution(definition);

        workflow.start();

        logger.info(
                "Starting workflow: id={}, executionId={}",
                definition.id(),
                workflow.getExecutionId()
        );

        for (TaskExecution task : workflow.getTaskExecutions()) {

            task.start();

            try {

                TaskExecutor executor =
                        registry.getExecutor(
                                task.getDefinition().type());

                Object result =
                        executor.execute(task.getDefinition());

                task.complete(result);

            } catch (Exception exception) {

                String message = exception.getMessage();

                if (message == null || message.isBlank()) {
                    message = exception.getClass().getSimpleName();
                }

                task.fail(message);

                workflow.fail(
                        "Task failed: "
                        + task.getDefinition().id()
                        + " - " + message
                );

                logger.error(
                        "Workflow execution failed: {}",
                        workflow.getExecutionId(),
                        exception
                );

                return workflow;
            }
        }

        workflow.complete();

        logger.info(
                "Workflow completed: executionId={}, duration={}",
                workflow.getExecutionId(),
                workflow.getDuration()
        );

        return workflow;
    }
}
