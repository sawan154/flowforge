package io.flowforge.core.engine;

import io.flowforge.core.graph.WorkflowValidator;
import io.flowforge.core.model.ExecutionMode;
import io.flowforge.core.model.TaskDefinition;
import io.flowforge.core.model.WorkflowDefinition;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ExecutionStrategySelectorTest {

    private final ExecutionStrategySelector selector =
            new ExecutionStrategySelector(
                    new WorkflowValidator()
            );

    private TaskDefinition task(
            String id,
            String... dependencies) {

        return new TaskDefinition(
                id,
                "Task " + id,
                "LOG",
                List.of(dependencies)
        );
    }

    private WorkflowDefinition workflow(
            TaskDefinition... tasks) {

        return new WorkflowDefinition(
                "test-workflow",
                "Test Workflow",
                List.of(tasks)
        );
    }

    @Test
    void shouldRespectExplicitSequentialMode() {

        var definition = workflow(
                task("A"),
                task("B"),
                task("C")
        );

        assertEquals(
                ExecutionMode.SEQUENTIAL,
                selector.select(
                        definition,
                        ExecutionMode.SEQUENTIAL
                )
        );
    }

    @Test
    void shouldRespectExplicitParallelMode() {

        var definition = workflow(
                task("A"),
                task("B", "A"),
                task("C", "B")
        );

        assertEquals(
                ExecutionMode.PARALLEL,
                selector.select(
                        definition,
                        ExecutionMode.PARALLEL
                )
        );
    }

    @Test
    void shouldSelectSequentialForSingleTask() {

        var definition = workflow(
                task("A")
        );

        assertEquals(
                ExecutionMode.SEQUENTIAL,
                selector.select(
                        definition,
                        ExecutionMode.AUTO
                )
        );
    }

    @Test
    void shouldSelectSequentialForLinearChain() {

        var definition = workflow(
                task("A"),
                task("B", "A"),
                task("C", "B"),
                task("D", "C")
        );

        assertEquals(
                ExecutionMode.SEQUENTIAL,
                selector.select(
                        definition,
                        ExecutionMode.AUTO
                )
        );
    }

    @Test
    void shouldSelectParallelForIndependentTasks() {

        var definition = workflow(
                task("A"),
                task("B"),
                task("C"),
                task("D")
        );

        assertEquals(
                ExecutionMode.PARALLEL,
                selector.select(
                        definition,
                        ExecutionMode.AUTO
                )
        );
    }

    @Test
    void shouldDetectDiamondDependencyGraph() {

        var definition = workflow(
                task("A"),
                task("B", "A"),
                task("C", "A"),
                task("D", "B", "C")
        );

        assertEquals(
                ExecutionMode.PARALLEL,
                selector.select(
                        definition,
                        ExecutionMode.AUTO
                )
        );
    }

    @Test
    void shouldDetectDeepParallelBranches() {

        var definition = workflow(
                task("A"),
                task("B", "A"),
                task("C", "B"),
                task("D", "C"),
                task("E", "C"),
                task("F", "D", "E")
        );

        assertEquals(
                ExecutionMode.PARALLEL,
                selector.select(
                        definition,
                        ExecutionMode.AUTO
                )
        );
    }

    @Test
    void shouldDetectMultipleRootTasks() {

        var definition = workflow(
                task("A"),
                task("B"),
                task("C", "A", "B")
        );

        assertEquals(
                ExecutionMode.PARALLEL,
                selector.select(
                        definition,
                        ExecutionMode.AUTO
                )
        );
    }

    @Test
    void shouldHandleReverseDeclarationOrder() {

        var definition = workflow(
                task("D", "C"),
                task("C", "B"),
                task("B", "A"),
                task("A")
        );

        assertEquals(
                ExecutionMode.SEQUENTIAL,
                selector.select(
                        definition,
                        ExecutionMode.AUTO
                )
        );
    }

    @Test
    void shouldSelectParallelForDocumentWorkflow() {

        var definition = workflow(
                task("A"),
                task("B", "A"),
                task("C", "A"),
                task("D", "A"),
                task("E", "B"),
                task("F", "B"),
                task("G", "C", "D", "E", "F"),
                task("H", "G")
        );

        assertEquals(
                ExecutionMode.PARALLEL,
                selector.select(
                        definition,
                        ExecutionMode.AUTO
                )
        );
    }

    @Test
    void shouldRejectUnknownDependency() {

        var definition = workflow(
                task("A"),
                task("B", "UNKNOWN")
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> selector.select(
                        definition,
                        ExecutionMode.AUTO
                )
        );
    }

    @Test
    void shouldRejectNullDefinition() {

        assertThrows(
                NullPointerException.class,
                () -> selector.select(
                        null,
                        ExecutionMode.AUTO
                )
        );
    }

    @Test
    void shouldRejectNullExecutionMode() {

        var definition = workflow(
                task("A")
        );

        assertThrows(
                NullPointerException.class,
                () -> selector.select(
                        definition,
                        null
                )
        );
    }

    @Test
    void shouldRejectNullValidator() {

        assertThrows(
                NullPointerException.class,
                () -> new ExecutionStrategySelector(null)
        );
    }

    @Test
    void shouldProduceConsistentResults() {

        var definition = workflow(
                task("A"),
                task("B", "A"),
                task("C", "A"),
                task("D", "B", "C")
        );

        for (int i = 0; i < 100; i++) {

            assertEquals(
                    ExecutionMode.PARALLEL,
                    selector.select(
                            definition,
                            ExecutionMode.AUTO
                    )
            );
        }
    }
}