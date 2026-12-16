package io.flowforge.core.engine;

import io.flowforge.core.graph.TopologicalSorter;
import io.flowforge.core.graph.WorkflowGraph;
import io.flowforge.core.graph.WorkflowValidator;
import io.flowforge.core.model.ExecutionMode;
import io.flowforge.core.model.WorkflowDefinition;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

@Component
public class ExecutionStrategySelector {

    private final WorkflowValidator validator;

    private final TopologicalSorter sorter =
            new TopologicalSorter();

    public ExecutionStrategySelector(
            WorkflowValidator validator) {

        this.validator = Objects.requireNonNull(
                validator,
                "Workflow validator is required"
        );
    }

    public ExecutionMode select(
            WorkflowDefinition definition,
            ExecutionMode requestedMode) {

        Objects.requireNonNull(
                definition,
                "Workflow definition is required"
        );

        Objects.requireNonNull(
                requestedMode,
                "Execution mode is required"
        );

        WorkflowGraph graph =
                validator.validate(definition);

        return switch (requestedMode) {

            case SEQUENTIAL ->
                    ExecutionMode.SEQUENTIAL;

            case PARALLEL ->
                    ExecutionMode.PARALLEL;

            case AUTO ->
                    determineOptimalMode(graph);
        };
    }

    private ExecutionMode determineOptimalMode(
            WorkflowGraph graph) {

        // A single task cannot benefit from parallelism.

        if (graph.getVertexCount() <= 1) {

            return ExecutionMode.SEQUENTIAL;
        }

        // Multiple independent root tasks.

        if (graph.getRootTasks().size() > 1) {

            return ExecutionMode.PARALLEL;
        }

        // Detect parallelism deeper in the graph.

        List<List<String>> levels =
                sorter.sortByLevels(graph);

        boolean hasParallelTasks =
                levels.stream()
                        .anyMatch(level -> level.size() > 1);

        return hasParallelTasks
                ? ExecutionMode.PARALLEL
                : ExecutionMode.SEQUENTIAL;
    }
}