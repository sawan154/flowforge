package io.flowforge.core.graph;

import io.flowforge.core.exception.WorkflowCycleException;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class WorkflowCycleDetector {

    private enum Color {
        WHITE,
        GRAY,
        BLACK
    }

    private record Frame(
            String taskId,
            Iterator<String> neighbors
    ) {}

    public Optional<List<String>> findCycle(
            WorkflowGraph graph) {

        Objects.requireNonNull(graph);

        Map<String, Color> colors = new HashMap<>();

        for (String taskId : graph.getTaskIds()) {
            colors.put(taskId, Color.WHITE);
        }

        Deque<Frame> stack = new ArrayDeque<>();

        List<String> path = new ArrayList<>();

        Map<String, Integer> pathPositions =
                new HashMap<>();

        for (String root : graph.getTaskIds()) {

            if (colors.get(root) != Color.WHITE) {
                continue;
            }

            colors.put(root, Color.GRAY);
            pathPositions.put(root, path.size());
            path.add(root);

            stack.push(new Frame(
                    root,
                    graph.getDependents(root).iterator()
            ));

            while (!stack.isEmpty()) {

                Frame current = stack.peek();

                if (current.neighbors().hasNext()) {

                    String neighbor =
                            current.neighbors().next();

                    Color color = colors.get(neighbor);

                    if (color == Color.GRAY) {

                        int start =
                                pathPositions.get(neighbor);

                        List<String> cycle =
                                new ArrayList<>(
                                        path.subList(
                                                start,
                                                path.size()
                                        )
                                );

                        cycle.add(neighbor);

                        return Optional.of(
                                List.copyOf(cycle)
                        );
                    }

                    if (color == Color.WHITE) {

                        colors.put(neighbor, Color.GRAY);

                        pathPositions.put(
                                neighbor,
                                path.size()
                        );

                        path.add(neighbor);

                        stack.push(new Frame(
                                neighbor,
                                graph.getDependents(neighbor)
                                        .iterator()
                        ));
                    }

                } else {

                    stack.pop();

                    colors.put(
                            current.taskId(),
                            Color.BLACK
                    );

                    pathPositions.remove(current.taskId());

                    path.remove(path.size() - 1);
                }
            }
        }

        return Optional.empty();
    }

    public boolean hasCycle(WorkflowGraph graph) {
        return findCycle(graph).isPresent();
    }

    public void validate(WorkflowGraph graph) {

        findCycle(graph).ifPresent(cycle -> {
            throw new WorkflowCycleException(cycle);
        });
    }
}