package io.flowforge.core.exception;

import java.util.List;

public final class WorkflowCycleException
        extends IllegalArgumentException {

    private final List<String> cyclePath;

    public WorkflowCycleException(List<String> cyclePath) {

        super("Circular dependency detected: "
                + String.join(" -> ", cyclePath));

        this.cyclePath = List.copyOf(cyclePath);
    }

    public List<String> getCyclePath() {
        return cyclePath;
    }
}