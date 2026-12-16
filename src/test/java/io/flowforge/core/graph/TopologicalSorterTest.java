package io.flowforge.core.graph;

import io.flowforge.core.exception.WorkflowCycleException;
import io.flowforge.core.model.TaskDefinition;
import io.flowforge.core.model.WorkflowDefinition;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TopologicalSorterTest {

    private final TopologicalSorter sorter =
            new TopologicalSorter();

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

    private WorkflowGraph graph(
            TaskDefinition... tasks) {

        return new WorkflowGraph(
                new WorkflowDefinition(
                        "test",
                        "Test Workflow",
                        List.of(tasks)
                )
        );
    }

    private WorkflowGraph diamondGraph() {

        return graph(
                task("A"),
                task("B", "A"),
                task("C", "A"),
                task("D", "B", "C")
        );
    }

    @Test
    void shouldSortSingleTask() {

        assertEquals(
                List.of("A"),
                sorter.sort(graph(task("A")))
        );
    }

    @Test
    void shouldSortLinearWorkflow() {

        WorkflowGraph graph = graph(
                task("A"),
                task("B", "A"),
                task("C", "B")
        );

        assertEquals(
                List.of("A", "B", "C"),
                sorter.sort(graph)
        );
    }

    @Test
    void shouldSortReverseDeclaredTasks() {

        WorkflowGraph graph = graph(
                task("C", "B"),
                task("B", "A"),
                task("A")
        );

        assertEquals(
                List.of("A", "B", "C"),
                sorter.sort(graph)
        );
    }

    @Test
    void shouldSortDiamondWorkflow() {

        assertEquals(
                List.of("A", "B", "C", "D"),
                sorter.sort(diamondGraph())
        );
    }

    @Test
    void shouldGroupDiamondWorkflowByLevels() {

        assertEquals(
                List.of(
                        List.of("A"),
                        List.of("B", "C"),
                        List.of("D")
                ),
                sorter.sortByLevels(diamondGraph())
        );
    }

    @Test
    void shouldSupportIndependentTasks() {

        WorkflowGraph graph = graph(
                task("A"),
                task("B"),
                task("C")
        );

        assertEquals(
                List.of(List.of("A", "B", "C")),
                sorter.sortByLevels(graph)
        );
    }

    @Test
    void shouldSupportMultipleRootTasks() {

        WorkflowGraph graph = graph(
                task("A"),
                task("B"),
                task("C", "A", "B")
        );

        assertEquals(
                List.of(
                        List.of("A", "B"),
                        List.of("C")
                ),
                sorter.sortByLevels(graph)
        );
    }

    @Test
    void shouldSupportMultipleLeafTasks() {

        WorkflowGraph graph = graph(
                task("A"),
                task("B", "A"),
                task("C", "A"),
                task("D", "A")
        );

        assertEquals(
                List.of(
                        List.of("A"),
                        List.of("B", "C", "D")
                ),
                sorter.sortByLevels(graph)
        );
    }

    @Test
    void shouldSupportDisconnectedComponents() {

        WorkflowGraph graph = graph(
                task("A"),
                task("B", "A"),
                task("C"),
                task("D", "C")
        );

        assertEquals(
                List.of(
                        List.of("A", "C"),
                        List.of("B", "D")
                ),
                sorter.sortByLevels(graph)
        );
    }

    @Test
    void shouldRejectCyclicGraph() {

        WorkflowGraph graph = graph(
                task("A", "C"),
                task("B", "A"),
                task("C", "B")
        );

        assertThrows(
                WorkflowCycleException.class,
                () -> sorter.sort(graph)
        );
    }

    @Test
    void shouldRejectPartiallyCyclicGraph() {

        WorkflowGraph graph = graph(
                task("A"),
                task("B", "A"),
                task("C", "D"),
                task("D", "C")
        );

        assertThrows(
                WorkflowCycleException.class,
                () -> sorter.sort(graph)
        );
    }

    @Test
    void shouldPreserveOriginalGraph() {

        WorkflowGraph graph = diamondGraph();

        Map<String, Integer> original =
                graph.copyInDegrees();

        sorter.sort(graph);
        sorter.sortByLevels(graph);

        assertEquals(
                original,
                graph.copyInDegrees()
        );
    }

    @Test
    void shouldProduceDeterministicOrder() {

        WorkflowGraph graph = diamondGraph();

        List<String> expected = sorter.sort(graph);

        for (int i = 0; i < 100; i++) {

            assertEquals(
                    expected,
                    sorter.sort(graph)
            );
        }
    }

    @Test
    void shouldReturnImmutableResults() {

        WorkflowGraph graph = diamondGraph();

        List<String> order = sorter.sort(graph);

        List<List<String>> levels =
                sorter.sortByLevels(graph);

        assertThrows(
                UnsupportedOperationException.class,
                () -> order.add("X")
        );

        assertThrows(
                UnsupportedOperationException.class,
                () -> levels.add(List.of("X"))
        );

        assertThrows(
                UnsupportedOperationException.class,
                () -> levels.get(0).add("X")
        );
    }

    @Test
    void shouldRespectEveryDependency() {

        WorkflowGraph graph = graph(
                task("F", "D", "E"),
                task("C", "A"),
                task("A"),
                task("E", "B", "C"),
                task("B", "A"),
                task("D", "B")
        );

        List<String> order = sorter.sort(graph);

        Map<String, Integer> positions =
                new HashMap<>();

        for (int i = 0; i < order.size(); i++) {
            positions.put(order.get(i), i);
        }

        assertEquals(
                graph.getVertexCount(),
                positions.size()
        );

        for (String taskId : graph.getTaskIds()) {

            for (String dependency :
                    graph.getDependencies(taskId)) {

                assertTrue(
                        positions.get(dependency)
                                < positions.get(taskId)
                );
            }
        }
    }

    @Test
    void shouldHandleLargeWorkflow() {

        List<TaskDefinition> tasks =
                new ArrayList<>();

        tasks.add(task("T0"));

        for (int i = 1; i < 10_000; i++) {

            tasks.add(
                    task(
                            "T" + i,
                            "T" + (i - 1)
                    )
            );
        }

        WorkflowGraph graph =
                new WorkflowGraph(
                        new WorkflowDefinition(
                                "large",
                                "Large Workflow",
                                tasks
                        )
                );

        List<String> order = sorter.sort(graph);

        assertEquals(10_000, order.size());
        assertEquals("T0", order.get(0));
        assertEquals("T9999", order.get(9999));
    }
}