
package io.flowforge.core.graph;

import io.flowforge.core.model.TaskDefinition;
import io.flowforge.core.model.WorkflowDefinition;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class WorkflowGraph {

    private final WorkflowDefinition definition;

    private final Map<String, TaskDefinition> tasks;

    private final Map<String, List<String>> adjacencyList;

    private final Map<String, Integer> inDegrees;

    private final int edgeCount;

    public WorkflowGraph(WorkflowDefinition definition) {

        this.definition = Objects.requireNonNull(
                definition,
                "Workflow definition is required"
        );

        Map<String, TaskDefinition> taskMap =
                new LinkedHashMap<>();

        Map<String, List<String>> adjacency =
                new LinkedHashMap<>();

        Map<String, Integer> degrees =
                new LinkedHashMap<>();

        int edges = 0;

        // Step 1: Register all vertices.

        for (TaskDefinition task : definition.tasks()) {

            taskMap.put(task.id(), task);

            adjacency.put(
                    task.id(),
                    new ArrayList<>()
            );

            degrees.put(task.id(), 0);
        }

        // Step 2: Register directed edges.

        for (TaskDefinition task : definition.tasks()) {

            for (String dependency : task.dependencies()) {

                if (!taskMap.containsKey(dependency)) {

                    throw new IllegalArgumentException(
                            "Task " + task.id()
                                    + " depends on unknown task: "
                                    + dependency
                    );
                }

                adjacency.get(dependency)
                        .add(task.id());

                degrees.merge(
                        task.id(),
                        1,
                        Integer::sum
                );

                edges++;
            }
        }

        // Step 3: Protect the graph from modification.

        adjacency.replaceAll(
                (id, dependents) ->
                        List.copyOf(dependents)
        );

        this.tasks =
                Collections.unmodifiableMap(taskMap);

        this.adjacencyList =
                Collections.unmodifiableMap(adjacency);

        this.inDegrees =
                Collections.unmodifiableMap(degrees);

        this.edgeCount = edges;
    }

    public WorkflowDefinition getDefinition() {
        return definition;
    }

    public TaskDefinition getTask(String taskId) {

        requireTask(taskId);

        return tasks.get(taskId);
    }

    public boolean containsTask(String taskId) {
        return tasks.containsKey(taskId);
    }

    public List<String> getDependencies(String taskId) {

        return getTask(taskId).dependencies();
    }

    public List<String> getDependents(String taskId) {

        requireTask(taskId);

        return adjacencyList.get(taskId);
    }

    public int getInDegree(String taskId) {

        requireTask(taskId);

        return inDegrees.get(taskId);
    }

    public int getOutDegree(String taskId) {

        return getDependents(taskId).size();
    }

    public List<String> getRootTasks() {

        return inDegrees.entrySet()
                .stream()
                .filter(entry -> entry.getValue() == 0)
                .map(Map.Entry::getKey)
                .toList();
    }

    public List<String> getLeafTasks() {

        return adjacencyList.entrySet()
                .stream()
                .filter(entry -> entry.getValue().isEmpty())
                .map(Map.Entry::getKey)
                .toList();
    }

    public List<String> getTaskIds() {

        return List.copyOf(tasks.keySet());
    }

    public Map<String, Integer> copyInDegrees() {

        return new LinkedHashMap<>(inDegrees);
    }

    public Map<String, List<String>> getAdjacencyList() {

        return adjacencyList;
    }

    public int getVertexCount() {

        return tasks.size();
    }

    public int getEdgeCount() {

        return edgeCount;
    }

    private void requireTask(String taskId) {

        if (!tasks.containsKey(taskId)) {

            throw new IllegalArgumentException(
                    "Unknown task: " + taskId
            );
        }
    }
}
