package io.flowforge.api.controller;

import io.flowforge.core.async.WorkflowQueue;
import io.flowforge.core.model.WorkflowStatus;
import io.flowforge.repository.ExecutionRepository;
import io.flowforge.service.WorkflowService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/executions")
public final class WorkflowCancellationController {
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private io.flowforge.security.account.WorkflowOwnership ownership;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private io.flowforge.service.DurableDispatch durable;

    public record Receipt(UUID executionId, String outcome) {}

    private final WorkflowQueue queue;
    private final ExecutionRepository executions;
    private final WorkflowService workflows;

    public WorkflowCancellationController(WorkflowQueue queue, ExecutionRepository executions,
                                          WorkflowService workflows) {
        this.queue = queue;
        this.executions = executions;
        this.workflows = workflows;
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<Receipt> cancel(@PathVariable("id") UUID id) {
        if (ownership != null) ownership.checkExecution(id);
        return switch (queue.cancel(id, run -> {
            if (durable == null) executions.save(run);
            else durable.cancelWaiting(run);
        })) {
            case SAVED -> ResponseEntity.ok(new Receipt(id, "CANCELLED"));
            case REQUESTED -> ResponseEntity.accepted().body(new Receipt(id, "CANCELLATION_REQUESTED"));
            case INACTIVE -> {
                var status = queue.activeSnapshot(id).map(s -> s.status())
                        .orElseGet(() -> workflows.getExecution(id).getStatus());
                if (status == WorkflowStatus.CANCELLED) {
                    yield ResponseEntity.ok(new Receipt(id, "CANCELLED"));
                }
                yield ResponseEntity.status(409).body(new Receipt(id, "NOT_CANCELLABLE"));
            }
        };
    }
}
