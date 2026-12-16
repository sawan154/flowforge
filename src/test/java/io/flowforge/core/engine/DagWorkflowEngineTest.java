package io.flowforge.core.engine;

import io.flowforge.core.exception.WorkflowCycleException;
import io.flowforge.core.executor.TaskExecutor;
import io.flowforge.core.executor.TaskExecutorRegistry;
import io.flowforge.core.model.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DagWorkflowEngineTest {

    private WorkflowEngine engine;

    private List<String> executedTasks;

    private Set<String> failingTasks;

    @BeforeEach
    void setUp() {

        executedTasks = new ArrayList<>();

        failingTasks = new HashSet<>();

        TaskExecutor executor = new TaskExecutor() {

            @Override
            public String getType() {
                return "TEST";
            }

            @Override
            public Object execute(TaskDefinition task) {

                executedTasks.add(task.id());

                if (failingTasks.contains(task.id())) {

                    throw new RuntimeException(
                            "Simulated failure: " + task.id()
                    );
                }

                return "Success: " + task.id();
            }
        };

        engine = new WorkflowEngine(
                new TaskExecutorRegistry(
                        List.of(executor)
                )
        );
    }

    private TaskDefinition task(
            String id,
            String... dependencies) {

        return new TaskDefinition(
                id,
                "Task " + id,
                "TEST",
                List.of(dependencies)
        );
    }

    private WorkflowDefinition workflow(
            TaskDefinition... tasks) {

        return new WorkflowDefinition(
                "dag-workflow",
                "DAG Test Workflow",
                List.of(tasks)
        );
    }

    private TaskExecution findTask(
            WorkflowExecution execution,
            String taskId) {

        return execution.getTaskExecutions()
                .stream()
                .filter(task ->
                        task.getDefinition()
                                .id()
                                .equals(taskId))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void shouldExecuteTasksInDependencyOrder() {

        WorkflowExecution execution = engine.execute(
                workflow(
                        task("C", "B"),
                        task("B", "A"),
                        task("A")
                )
        );

        assertEquals(
                List.of("A", "B", "C"),
                executedTasks
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                execution.getStatus()
        );
    }

    @Test
    void shouldExecuteDiamondWorkflow() {

        WorkflowExecution execution = engine.execute(
                workflow(
                        task("A"),
                        task("B", "A"),
                        task("C", "A"),
                        task("D", "B", "C")
                )
        );

        assertEquals(
                List.of("A", "B", "C", "D"),
                executedTasks
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                execution.getStatus()
        );
    }

    @Test
    void shouldSupportMultipleRoots() {

        WorkflowExecution execution = engine.execute(
                workflow(
                        task("A"),
                        task("B"),
                        task("C", "A", "B")
                )
        );

        assertEquals(
                List.of("A", "B", "C"),
                executedTasks
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                execution.getStatus()
        );
    }

    @Test
    void shouldRejectCyclesBeforeExecution() {

        assertThrows(
                WorkflowCycleException.class,
                () -> engine.execute(
                        workflow(
                                task("A", "B"),
                                task("B", "A")
                        )
                )
        );

        assertTrue(executedTasks.isEmpty());
    }

    @Test
    void shouldRejectUnknownDependenciesBeforeExecution() {

        assertThrows(
                IllegalArgumentException.class,
                () -> engine.execute(
                        workflow(
                                task("A"),
                                task("B", "UNKNOWN")
                        )
                )
        );

        assertTrue(executedTasks.isEmpty());
    }

    @Test
    void shouldSkipDirectDependentsOfFailedTask() {

        failingTasks.add("A");

        WorkflowExecution execution = engine.execute(
                workflow(
                        task("A"),
                        task("B", "A"),
                        task("C", "A")
                )
        );

        assertEquals(
                TaskStatus.FAILED,
                findTask(execution, "A").getStatus()
        );

        assertEquals(
                TaskStatus.SKIPPED,
                findTask(execution, "B").getStatus()
        );

        assertEquals(
                TaskStatus.SKIPPED,
                findTask(execution, "C").getStatus()
        );

        assertEquals(List.of("A"), executedTasks);
    }

    @Test
    void shouldPropagateFailureTransitively() {

        failingTasks.add("A");

        WorkflowExecution execution = engine.execute(
                workflow(
                        task("A"),
                        task("B", "A"),
                        task("C", "B"),
                        task("D", "C")
                )
        );

        assertEquals(
                WorkflowStatus.FAILED,
                execution.getStatus()
        );

        assertEquals(
                TaskStatus.SKIPPED,
                findTask(execution, "D").getStatus()
        );

        assertEquals(List.of("A"), executedTasks);
    }

    @Test
    void shouldContinueIndependentBranches() {

        failingTasks.add("B");

        WorkflowExecution execution = engine.execute(
                workflow(
                        task("A"),
                        task("B", "A"),
                        task("C", "A"),
                        task("D", "B"),
                        task("E", "C")
                )
        );

        assertEquals(
                WorkflowStatus.FAILED,
                execution.getStatus()
        );

        assertEquals(
                TaskStatus.FAILED,
                findTask(execution, "B").getStatus()
        );

        assertEquals(
                TaskStatus.SKIPPED,
                findTask(execution, "D").getStatus()
        );

        assertEquals(
                TaskStatus.COMPLETED,
                findTask(execution, "E").getStatus()
        );

        assertEquals(
                List.of("A", "B", "C", "E"),
                executedTasks
        );
    }

    @Test
    void shouldSkipTaskWhenOneDependencyFails() {

        failingTasks.add("B");

        WorkflowExecution execution = engine.execute(
                workflow(
                        task("A"),
                        task("B", "A"),
                        task("C", "A"),
                        task("D", "B", "C")
                )
        );

        assertEquals(
                TaskStatus.COMPLETED,
                findTask(execution, "C").getStatus()
        );

        assertEquals(
                TaskStatus.SKIPPED,
                findTask(execution, "D").getStatus()
        );

        assertFalse(executedTasks.contains("D"));
    }

    @Test
    void shouldCollectMultipleFailures() {

        failingTasks.add("B");
        failingTasks.add("C");

        WorkflowExecution execution = engine.execute(
                workflow(
                        task("A"),
                        task("B", "A"),
                        task("C", "A"),
                        task("D", "B", "C")
                )
        );

        assertEquals(
                WorkflowStatus.FAILED,
                execution.getStatus()
        );

        assertTrue(
                execution.getErrorMessage()
                        .contains("B, C")
        );

        assertEquals(
                TaskStatus.SKIPPED,
                findTask(execution, "D").getStatus()
        );
    }

    @Test
    void shouldExecuteDisconnectedComponents() {

        failingTasks.add("A");

        WorkflowExecution execution = engine.execute(
                workflow(
                        task("A"),
                        task("B", "A"),
                        task("C"),
                        task("D", "C")
                )
        );

        assertEquals(
                TaskStatus.SKIPPED,
                findTask(execution, "B").getStatus()
        );

        assertEquals(
                TaskStatus.COMPLETED,
                findTask(execution, "C").getStatus()
        );

        assertEquals(
                TaskStatus.COMPLETED,
                findTask(execution, "D").getStatus()
        );
    }

    @Test
    void shouldExecuteEachTaskExactlyOnceWithinRun() {

        engine.execute(
                workflow(
                        task("A"),
                        task("B", "A"),
                        task("C", "A"),
                        task("D", "B", "C"),
                        task("E", "B", "C"),
                        task("F", "D", "E")
                )
        );

        assertEquals(6, executedTasks.size());

        assertEquals(
                6,
                new HashSet<>(executedTasks).size()
        );
    }

    @Test
    void shouldPreserveTaskResults() {

        WorkflowExecution execution = engine.execute(
                workflow(
                        task("A"),
                        task("B", "A")
                )
        );

        assertEquals(
                "Success: A",
                findTask(execution, "A").getResult()
        );

        assertEquals(
                "Success: B",
                findTask(execution, "B").getResult()
        );
    }

    @Test
    void shouldPreserveLegacyFailFastBehaviour() {

        failingTasks.add("A");

        WorkflowExecution execution = engine.execute(
                workflow(
                        task("A"),
                        task("B"),
                        task("C")
                )
        );

        assertEquals(
                WorkflowStatus.FAILED,
                execution.getStatus()
        );

        assertEquals(
                List.of("A"),
                executedTasks
        );

        assertEquals(
                TaskStatus.SKIPPED,
                findTask(execution, "B").getStatus()
        );
    }

    @Test
    void shouldSupportRepeatedDagExecutions() {

        WorkflowDefinition definition = workflow(
                task("A"),
                task("B", "A")
        );

        WorkflowExecution first =
                engine.execute(definition);

        WorkflowExecution second =
                engine.execute(definition);

        assertNotEquals(
                first.getExecutionId(),
                second.getExecutionId()
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                first.getStatus()
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                second.getStatus()
        );

        assertEquals(
                List.of("A", "B", "A", "B"),
                executedTasks
        );
    }

    @Test
    void shouldLeaveNoUnfinishedTasksAfterFailure() {

        failingTasks.add("B");

        WorkflowExecution execution = engine.execute(
                workflow(
                        task("A"),
                        task("B", "A"),
                        task("C", "A"),
                        task("D", "B"),
                        task("E", "C")
                )
        );

        assertTrue(
                execution.getTaskExecutions()
                        .stream()
                        .noneMatch(task ->
                                task.getStatus()
                                        == TaskStatus.PENDING
                                || task.getStatus()
                                        == TaskStatus.RUNNING)
        );
    }
}