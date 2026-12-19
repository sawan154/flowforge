package io.flowforge.service;

import io.flowforge.core.async.WorkflowQueue;
import io.flowforge.core.engine.ExecutionStrategySelector;
import io.flowforge.core.model.ExecutionMode;
import io.flowforge.core.model.WorkflowExecution;
import io.flowforge.repository.ExecutionRepository;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class AsyncWorkflowService {
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private io.flowforge.service.DurableDispatch durable;

    private final WorkflowService workflows;
    private final ExecutionStrategySelector selector;
    private final WorkflowQueue queue;
    private final ExecutionRepository executions;

    public AsyncWorkflowService(WorkflowService workflows, ExecutionStrategySelector selector,
                                WorkflowQueue queue, ExecutionRepository executions) {
        this.workflows = workflows;
        this.selector = selector;
        this.queue = queue;
        this.executions = executions;
    }

    public record Submission(UUID executionId, ExecutionMode mode, WorkflowQueue.Admission admission) {}

    // The JDBC save must commit before queue publication. Reject a surrounding transaction.
    // The default in-memory profile has no transaction manager, so check directly.
    public Submission submit(String workflowId, ExecutionMode requestedMode) {
        if (org.springframework.transaction.support.TransactionSynchronizationManager
                .isActualTransactionActive()) {
            throw new IllegalStateException("Submission requires an independent repository commit");
        }
        var definition = workflows.getWorkflow(workflowId);
        var resolved = selector.select(definition, requestedMode);
        var execution = new WorkflowExecution(definition);
        var admission = queue.offerAfterSave(execution, resolved, () -> {
            if (durable == null) executions.save(execution);
            else durable.submit(execution, resolved);
        });
        return new Submission(execution.getExecutionId(), resolved, admission);
    }
}
