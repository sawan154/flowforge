package io.flowforge.core.graph;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class TopologicalSorter {

    private final WorkflowCycleDetector cycleDetector =
            new WorkflowCycleDetector();

    public List<String> sort(WorkflowGraph graph) {

        return sortByLevels(graph)
                .stream()
                .flatMap(List::stream)
                .toList();
    }

    public List<List<String>> sortByLevels(
            WorkflowGraph graph) {

        Objects.requireNonNull(
                graph,
                "Workflow graph is required"
        );

        Map<String, Integer> inDegrees =
                graph.copyInDegrees();

        Deque<String> readyQueue =
                new ArrayDeque<>();

        List<List<String>> levels =
                new ArrayList<>();

        int processedCount = 0;

        // Register all initially available tasks.

        for (String taskId : graph.getTaskIds()) {

            if (inDegrees.get(taskId) == 0) {
                readyQueue.addLast(taskId);
            }
        }

        // Process tasks level by level.

        while (!readyQueue.isEmpty()) {

            int currentLevelSize = readyQueue.size();

            List<String> currentLevel =
                    new ArrayList<>(currentLevelSize);

            for (int i = 0; i < currentLevelSize; i++) {

                String currentTask =
                        readyQueue.removeFirst();

                currentLevel.add(currentTask);

                processedCount++;

                for (String dependent :
                        graph.getDependents(currentTask)) {

                    int remainingDependencies =
                            inDegrees.get(dependent) - 1;

                    inDegrees.put(
                            dependent,
                            remainingDependencies
                    );

                    if (remainingDependencies == 0) {

                        readyQueue.addLast(dependent);
                    }
                }
            }

            levels.add(List.copyOf(currentLevel));
        }

        // Detect cyclic dependencies.

        if (processedCount != graph.getVertexCount()) {

            cycleDetector.validate(graph);

            throw new IllegalStateException(
                    "Unable to resolve workflow dependencies"
            );
        }

        return List.copyOf(levels);
    }
}