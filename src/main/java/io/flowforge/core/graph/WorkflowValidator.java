package io.flowforge.core.graph;

import io.flowforge.core.model.WorkflowDefinition;
import org.springframework.stereotype.Component;

import java.util.Objects;

@Component
public class WorkflowValidator {

    private final WorkflowCycleDetector cycleDetector =
            new WorkflowCycleDetector();

    public WorkflowGraph validate(
            WorkflowDefinition definition) {

        Objects.requireNonNull(
                definition,
                "Workflow definition is required"
        );

        WorkflowGraph graph =
                new WorkflowGraph(definition);

        cycleDetector.validate(graph);

        return graph;
    }
}