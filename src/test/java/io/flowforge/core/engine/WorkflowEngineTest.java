
package io.flowforge.core.engine;

import io.flowforge.core.executor.*;
import io.flowforge.core.model.*;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class WorkflowEngineTest {

    private WorkflowEngine createEngine() {

        TaskExecutorRegistry registry =
                new TaskExecutorRegistry(
                        List.of(new LogTaskExecutor()));

        return new WorkflowEngine(registry);
    }

    @Test
    void shouldExecuteWorkflowSuccessfully() {

        WorkflowDefinition definition =
                new WorkflowDefinition(
                        "w1",
                        "Test Workflow",
                        List.of(
                                new TaskDefinition(
                                        "t1", "First Task", "LOG"),
                                new TaskDefinition(
                                        "t2", "Second Task", "LOG")
                        ));

        WorkflowExecution execution =
                createEngine().execute(definition);

        assertEquals(
                WorkflowStatus.COMPLETED,
                execution.getStatus());

        assertTrue(
                execution.getTaskExecutions()
                        .stream()
                        .allMatch(task ->
                                task.getStatus()
                                        == TaskStatus.COMPLETED));

        assertEquals(
                "Successfully executed: First Task",
                execution.getTaskExecutions().get(0).getResult());
    }

    @Test
    void shouldFailForUnsupportedTaskType() {

        WorkflowDefinition definition =
                new WorkflowDefinition(
                        "w2",
                        "Unsupported Workflow",
                        List.of(
                                new TaskDefinition(
                                        "t1", "Unknown", "UNKNOWN"),
                                new TaskDefinition(
                                        "t2", "Next Task", "LOG")
                        ));

        WorkflowExecution execution =
                createEngine().execute(definition);

        assertEquals(
                WorkflowStatus.FAILED,
                execution.getStatus());

        assertEquals(
                TaskStatus.FAILED,
                execution.getTaskExecutions().get(0).getStatus());

        assertEquals(
                TaskStatus.SKIPPED,
                execution.getTaskExecutions().get(1).getStatus());
    }

    @Test
    void shouldExecuteTasksInOrder() {

        List<String> executedTasks = new ArrayList<>();

        TaskExecutor executor = new TaskExecutor() {

            @Override
            public String getType() {
                return "TRACK";
            }

            @Override
            public Object execute(TaskDefinition task) {

                executedTasks.add(task.id());

                return "Success";
            }
        };

        WorkflowEngine engine = new WorkflowEngine(
                new TaskExecutorRegistry(List.of(executor)));

        WorkflowDefinition definition =
                new WorkflowDefinition(
                        "w3",
                        "Sequential Workflow",
                        List.of(
                                new TaskDefinition("t1", "One", "TRACK"),
                                new TaskDefinition("t2", "Two", "TRACK"),
                                new TaskDefinition("t3", "Three", "TRACK")
                        ));

        WorkflowExecution execution =
                engine.execute(definition);

        assertEquals(
                List.of("t1", "t2", "t3"),
                executedTasks);

        assertEquals(
                WorkflowStatus.COMPLETED,
                execution.getStatus());
    }

    @Test
    void shouldHandleExecutorException() {

        TaskExecutor failingExecutor = new TaskExecutor() {

            @Override
            public String getType() {
                return "FAIL";
            }

            @Override
            public Object execute(TaskDefinition task) {
                throw new RuntimeException("Simulated failure");
            }
        };

        WorkflowEngine engine = new WorkflowEngine(
                new TaskExecutorRegistry(
                        List.of(failingExecutor)));

        WorkflowDefinition definition =
                new WorkflowDefinition(
                        "w4",
                        "Failure Workflow",
                        List.of(
                                new TaskDefinition(
                                        "t1", "Failing Task", "FAIL")
                        ));

        WorkflowExecution execution =
                engine.execute(definition);

        assertEquals(
                WorkflowStatus.FAILED,
                execution.getStatus());

        assertEquals(
                "Simulated failure",
                execution.getTaskExecutions()
                        .get(0).getErrorMessage());
    }

    @Test
    void shouldRejectDuplicateExecutors() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new TaskExecutorRegistry(
                        List.of(
                                new LogTaskExecutor(),
                                new LogTaskExecutor()
                        )));
    }

    @Test
    void shouldCreateIndependentWorkflowRuns() {

        WorkflowEngine engine = createEngine();

        WorkflowDefinition definition =
                new WorkflowDefinition(
                        "w5",
                        "Reusable Workflow",
                        List.of(
                                new TaskDefinition(
                                        "t1", "Log Task", "LOG")
                        ));

        WorkflowExecution first =
                engine.execute(definition);

        WorkflowExecution second =
                engine.execute(definition);

        assertNotEquals(
                first.getExecutionId(),
                second.getExecutionId());

        assertNotEquals(
                first.getTaskExecutions().get(0).getExecutionId(),
                second.getTaskExecutions().get(0).getExecutionId());

        assertEquals(
                WorkflowStatus.COMPLETED,
                first.getStatus());

        assertEquals(
                WorkflowStatus.COMPLETED,
                second.getStatus());
    }
}
