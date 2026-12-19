package io.flowforge.core.engine;

import io.flowforge.core.model.ExecutionMode;
import io.flowforge.core.model.WorkflowExecution;

public interface ExecutionObserver {
    void finished(WorkflowExecution workflow, ExecutionMode mode);
    void timedOut();
}
