package io.flowforge.core.engine;

import io.flowforge.core.graph.WorkflowGraph;
import io.flowforge.core.graph.WorkflowValidator;
import io.flowforge.core.model.TaskStatus;
import io.flowforge.core.model.WorkflowExecution;
import io.flowforge.core.model.WorkflowStatus;
import java.util.Objects;

/** Shared in-process guard. Separate objects loaded from a database require a durable claim. */
final class PendingWorkflowClaim {
    private PendingWorkflowClaim() {}

    static WorkflowGraph validateAndStart(WorkflowExecution workflow, WorkflowValidator validator) {
        Objects.requireNonNull(workflow, "Workflow execution is required");
        WorkflowGraph graph = validator.validate(workflow.getDefinition());
        if (workflow.getStatus() != WorkflowStatus.PENDING
                || workflow.getStartedAt() != null || workflow.getCompletedAt() != null
                || workflow.getErrorMessage() != null) {
            throw new IllegalStateException("Expected a fresh pending workflow: " + workflow.getExecutionId());
        }
        for (var task : workflow.getTaskExecutions()) {
            var state = task.snapshot();
            if (state.status() != TaskStatus.PENDING || state.startedAt() != null
                    || state.completedAt() != null || state.result() != null
                    || state.errorMessage() != null || state.hasAttemptHistory()) {
                throw new IllegalStateException("Expected a fresh pending task: " + state.executionId());
            }
        }
        // Validation alone cannot exclude a second coordinator racing to start the same object.
        if (!workflow.tryStart()) {
            throw new IllegalStateException("Workflow already claimed: " + workflow.getExecutionId());
        }
        return graph;
    }
}
