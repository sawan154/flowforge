
package io.flowforge.core.graph;

import io.flowforge.core.model.TaskDefinition;
import io.flowforge.core.model.WorkflowDefinition;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class WorkflowGraphTest {

    private WorkflowGraph createDiamondGraph() {

        WorkflowDefinition workflow =
                new WorkflowDefinition(
                        "diamond",
                        "Diamond Workflow",
                        List.of(
                                new TaskDefinition(
                                        "A", "Validate", "LOG"
                                ),
                                new TaskDefinition(
                                        "B", "Payment", "LOG",
                                        List.of("A")
                                ),
                                new TaskDefinition(
                                        "C", "Inventory", "LOG",
                                        List.of("A")
                                ),
                                new TaskDefinition(
                                        "D", "Shipment", "LOG",
                                        List.of("B", "C")
                                )
                        )
                );

        return new WorkflowGraph(workflow);
    }

    @Test
    void shouldCountVertices() {

        WorkflowGraph graph = createDiamondGraph();

        assertEquals(4, graph.getVertexCount());
    }

    @Test
    void shouldCountEdges() {

        WorkflowGraph graph = createDiamondGraph();

        assertEquals(4, graph.getEdgeCount());
    }

    @Test
    void shouldBuildAdjacencyList() {

        WorkflowGraph graph = createDiamondGraph();

        assertEquals(
                List.of("B", "C"),
                graph.getDependents("A")
        );

        assertEquals(
                List.of("D"),
                graph.getDependents("B")
        );

        assertEquals(
                List.of("D"),
                graph.getDependents("C")
        );

        assertTrue(
                graph.getDependents("D").isEmpty()
        );
    }

    @Test
    void shouldCalculateInDegrees() {

        WorkflowGraph graph = createDiamondGraph();

        assertEquals(0, graph.getInDegree("A"));
        assertEquals(1, graph.getInDegree("B"));
        assertEquals(1, graph.getInDegree("C"));
        assertEquals(2, graph.getInDegree("D"));
    }

    @Test
    void shouldCalculateOutDegrees() {

        WorkflowGraph graph = createDiamondGraph();

        assertEquals(2, graph.getOutDegree("A"));
        assertEquals(1, graph.getOutDegree("B"));
        assertEquals(1, graph.getOutDegree("C"));
        assertEquals(0, graph.getOutDegree("D"));
    }

    @Test
    void shouldIdentifyRootTasks() {

        WorkflowGraph graph = createDiamondGraph();

        assertEquals(
                List.of("A"),
                graph.getRootTasks()
        );
    }

    @Test
    void shouldIdentifyLeafTasks() {

        WorkflowGraph graph = createDiamondGraph();

        assertEquals(
                List.of("D"),
                graph.getLeafTasks()
        );
    }

    @Test
    void shouldRetrieveTaskDefinition() {

        WorkflowGraph graph = createDiamondGraph();

        assertTrue(graph.containsTask("B"));

        assertEquals(
                "Payment",
                graph.getTask("B").name()
        );

        assertEquals(
                List.of("A"),
                graph.getDependencies("B")
        );

        assertFalse(graph.containsTask("UNKNOWN"));
    }

    @Test
    void shouldRejectUnknownDependency() {

        WorkflowDefinition workflow =
                new WorkflowDefinition(
                        "invalid",
                        "Invalid Workflow",
                        List.of(
                                new TaskDefinition(
                                        "A",
                                        "Task A",
                                        "LOG",
                                        List.of("UNKNOWN")
                                )
                        )
                );

        assertThrows(
                IllegalArgumentException.class,
                () -> new WorkflowGraph(workflow)
        );
    }

    @Test
    void shouldRejectUnknownTaskLookup() {

        WorkflowGraph graph = createDiamondGraph();

        assertThrows(
                IllegalArgumentException.class,
                () -> graph.getTask("UNKNOWN")
        );
    }

    @Test
    void shouldSupportForwardReferences() {

        WorkflowDefinition workflow =
                new WorkflowDefinition(
                        "forward",
                        "Forward Reference",
                        List.of(
                                new TaskDefinition(
                                        "B", "Task B", "LOG",
                                        List.of("A")
                                ),
                                new TaskDefinition(
                                        "A", "Task A", "LOG"
                                )
                        )
                );

        WorkflowGraph graph =
                new WorkflowGraph(workflow);

        assertEquals(
                List.of("A"),
                graph.getRootTasks()
        );

        assertEquals(
                List.of("B"),
                graph.getDependents("A")
        );
    }

    @Test
    void shouldSupportIndependentTasks() {

        WorkflowDefinition workflow =
                new WorkflowDefinition(
                        "independent",
                        "Independent Tasks",
                        List.of(
                                new TaskDefinition(
                                        "A", "Task A", "LOG"
                                ),
                                new TaskDefinition(
                                        "B", "Task B", "LOG"
                                ),
                                new TaskDefinition(
                                        "C", "Task C", "LOG"
                                )
                        )
                );

        WorkflowGraph graph =
                new WorkflowGraph(workflow);

        assertEquals(3, graph.getVertexCount());
        assertEquals(0, graph.getEdgeCount());

        assertEquals(
                List.of("A", "B", "C"),
                graph.getRootTasks()
        );

        assertEquals(
                List.of("A", "B", "C"),
                graph.getLeafTasks()
        );
    }

    @Test
    void shouldProtectAdjacencyList() {

        WorkflowGraph graph = createDiamondGraph();

        assertThrows(
                UnsupportedOperationException.class,
                () -> graph.getAdjacencyList()
                        .put("X", List.of())
        );

        assertThrows(
                UnsupportedOperationException.class,
                () -> graph.getDependents("A")
                        .add("X")
        );
    }

    @Test
    void shouldProvideIndependentInDegreeCopy() {

        WorkflowGraph graph = createDiamondGraph();

        Map<String, Integer> copy =
                graph.copyInDegrees();

        copy.put("D", 0);

        assertEquals(2, graph.getInDegree("D"));
        assertEquals(0, copy.get("D"));
    }

    @Test
    void shouldPreserveTaskOrder() {

        WorkflowGraph graph = createDiamondGraph();

        assertEquals(
                List.of("A", "B", "C", "D"),
                graph.getTaskIds()
        );
    }
}
