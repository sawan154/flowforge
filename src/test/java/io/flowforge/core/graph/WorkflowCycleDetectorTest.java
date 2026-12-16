package io.flowforge.core.graph;

import io.flowforge.core.exception.WorkflowCycleException;
import io.flowforge.core.model.TaskDefinition;
import io.flowforge.core.model.WorkflowDefinition;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WorkflowCycleDetectorTest {

    private final WorkflowCycleDetector detector =
            new WorkflowCycleDetector();

    private final WorkflowValidator validator =
            new WorkflowValidator();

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

    @Test
    void shouldAcceptSingleTask() {

        assertFalse(
                detector.hasCycle(graph(task("A")))
        );
    }

    @Test
    void shouldAcceptLinearWorkflow() {

        WorkflowGraph graph = graph(
                task("A"),
                task("B", "A"),
                task("C", "B")
        );

        assertFalse(detector.hasCycle(graph));
    }

    @Test
    void shouldAcceptDiamondWorkflow() {

        WorkflowGraph graph = graph(
                task("A"),
                task("B", "A"),
                task("C", "A"),
                task("D", "B", "C")
        );

        assertDoesNotThrow(
                () -> detector.validate(graph)
        );
    }

    @Test
    void shouldDetectTwoTaskCycle() {

        WorkflowGraph graph = graph(
                task("A", "B"),
                task("B", "A")
        );

        assertTrue(detector.hasCycle(graph));
    }

    @Test
    void shouldDetectThreeTaskCycle() {

        WorkflowGraph graph = graph(
                task("A", "C"),
                task("B", "A"),
                task("C", "B")
        );

        assertTrue(detector.hasCycle(graph));
    }

    @Test
    void shouldReturnExactCyclePath() {

        WorkflowGraph graph = graph(
                task("A", "C"),
                task("B", "A"),
                task("C", "B")
        );

        List<String> cycle =
                detector.findCycle(graph).orElseThrow();

        assertEquals(
                List.of("A", "B", "C", "A"),
                cycle
        );
    }

    @Test
    void shouldDetectDisconnectedCycle() {

        WorkflowGraph graph = graph(
                task("A"),
                task("B", "A"),
                task("C", "D"),
                task("D", "C")
        );

        assertTrue(detector.hasCycle(graph));
    }

    @Test
    void shouldDetectCycleAfterValidPrefix() {

        WorkflowGraph graph = graph(
                task("A"),
                task("B", "A", "D"),
                task("C", "B"),
                task("D", "C")
        );

        assertEquals(
                List.of("B", "C", "D", "B"),
                detector.findCycle(graph).orElseThrow()
        );
    }

    @Test
    void shouldThrowCustomException() {

        WorkflowGraph graph = graph(
                task("A", "B"),
                task("B", "A")
        );

        WorkflowCycleException exception =
                assertThrows(
                        WorkflowCycleException.class,
                        () -> detector.validate(graph)
                );

        assertEquals(
                List.of("A", "B", "A"),
                exception.getCyclePath()
        );
    }

    @Test
    void shouldAcceptIndependentComponents() {

        WorkflowGraph graph = graph(
                task("A"),
                task("B", "A"),
                task("C"),
                task("D", "C")
        );

        assertFalse(detector.hasCycle(graph));
    }

    @Test
    void shouldRejectUnknownDependency() {

        WorkflowDefinition definition =
                new WorkflowDefinition(
                        "invalid",
                        "Invalid Workflow",
                        List.of(task("A", "UNKNOWN"))
                );

        assertThrows(
                IllegalArgumentException.class,
                () -> validator.validate(definition)
        );
    }

    @Test
    void shouldValidateCorrectWorkflow() {

        WorkflowDefinition definition =
                new WorkflowDefinition(
                        "valid",
                        "Valid Workflow",
                        List.of(
                                task("A"),
                                task("B", "A")
                        )
                );

        WorkflowGraph result =
                validator.validate(definition);

        assertEquals(2, result.getVertexCount());
        assertEquals(1, result.getEdgeCount());
    }

    @Test
    void shouldRejectCyclicWorkflowThroughValidator() {

        WorkflowDefinition definition =
                new WorkflowDefinition(
                        "invalid",
                        "Cyclic Workflow",
                        List.of(
                                task("A", "B"),
                                task("B", "A")
                        )
                );

        assertThrows(
                WorkflowCycleException.class,
                () -> validator.validate(definition)
        );
    }

    @Test
    void shouldNotModifyOriginalGraph() {

        WorkflowGraph graph = graph(
                task("A"),
                task("B", "A"),
                task("C", "B")
        );

        detector.validate(graph);
        detector.validate(graph);

        assertEquals(0, graph.getInDegree("A"));
        assertEquals(1, graph.getInDegree("B"));
        assertEquals(1, graph.getInDegree("C"));
    }

    @Test
    void shouldHandleLargeDependencyChain() {

        List<TaskDefinition> tasks = new ArrayList<>();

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

        assertFalse(detector.hasCycle(graph));
        assertEquals(10_000, graph.getVertexCount());
        assertEquals(9_999, graph.getEdgeCount());
    }
}