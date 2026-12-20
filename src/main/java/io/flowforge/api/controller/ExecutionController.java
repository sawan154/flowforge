package io.flowforge.api.controller;

import io.flowforge.api.dto.WorkflowExecutionResponse;
import io.flowforge.service.WorkflowService;
import io.flowforge.core.async.WorkflowQueue;
import io.flowforge.core.model.WorkflowExecutionSnapshot;
import io.flowforge.api.dto.TaskExecutionResponse;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;

import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/executions")
public final class ExecutionController {
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private io.flowforge.security.account.WorkflowOwnership ownership;


    private final WorkflowService workflowService;

    public ExecutionController(
            WorkflowService workflowService) {

        this.workflowService = workflowService;
    }

    private WorkflowQueue queue;

    @Autowired(required = false)
    void setQueue(WorkflowQueue queue) {
        this.queue = queue;
    }

    static WorkflowExecutionResponse live(WorkflowExecutionSnapshot state) {
        long elapsed = state.startedAt() == null ? 0L : Duration.between(
                state.startedAt(), state.completedAt() == null ? Instant.now() : state.completedAt()
        ).toMillis();
        return new WorkflowExecutionResponse(state.executionId(), state.definition().id(),
                state.definition().name(), state.status(), state.createdAt(), state.startedAt(),
                state.completedAt(), elapsed, state.errorMessage(),
                state.tasks().stream().map(TaskExecutionResponse::fromSnapshot).toList());
    }

    @GetMapping("/{id}")
    public WorkflowExecutionResponse getExecution(
            @PathVariable UUID id) {
        if (ownership != null) ownership.checkExecution(id);

        if (queue != null) {
            var active = queue.activeSnapshot(id);
            if (active.isPresent()) return live(active.get());
        }
        return WorkflowExecutionResponse.from(workflowService.getExecution(id));
    }

    @GetMapping
    public List<WorkflowExecutionResponse> getAllExecutions() {

        return workflowService.getAllExecutions()
                .stream()
                .map(run -> queue == null ? WorkflowExecutionResponse.from(run)
                        : queue.activeSnapshot(run.getExecutionId())
                                .map(ExecutionController::live)
                                .orElseGet(() -> WorkflowExecutionResponse.from(run)))
                .toList();
    }
}