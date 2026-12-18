package io.flowforge.api.controller;

import io.flowforge.api.dto.*;
import io.flowforge.core.model.TaskDefinition;
import io.flowforge.core.model.WorkflowDefinition;
import io.flowforge.service.WorkflowService;
import io.flowforge.core.model.ExecutionMode;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

@RestController
@RequestMapping("/api/v1/workflows")
public final class WorkflowController {

    private final WorkflowService workflowService;

    public WorkflowController(
            WorkflowService workflowService) {

        this.workflowService = workflowService;
    }

    @PostMapping
    public ResponseEntity<WorkflowResponse> createWorkflow(
            @Valid @RequestBody CreateWorkflowRequest request,
            UriComponentsBuilder uriBuilder) {

        var tasks = request.tasks()
                .stream()
                .map(task -> new TaskDefinition(
                        task.id(),
                        task.name(),
                        task.type(),
                        task.dependencies(),
                        task.resilience().toPolicy()
                ))
                .toList();

        var definition = new WorkflowDefinition(
                request.id(),
                request.name(),
                tasks);

        var workflow
                = workflowService.createWorkflow(definition);

        var location = uriBuilder
                .path("/api/v1/workflows/{id}")
                .buildAndExpand(workflow.id())
                .encode()
                .toUri();

        return ResponseEntity
                .created(location)
                .body(WorkflowResponse.from(workflow));
    }

    @GetMapping
    public List<WorkflowResponse> getAllWorkflows() {

        return workflowService.getAllWorkflows()
                .stream()
                .map(WorkflowResponse::from)
                .toList();
    }

    @GetMapping("/{id}")
    public WorkflowResponse getWorkflow(
            @PathVariable String id) {

        return WorkflowResponse.from(
                workflowService.getWorkflow(id));
    }

    @PostMapping("/{id}/execute")
    public ResponseEntity<WorkflowExecutionResponse> executeWorkflow(
            @PathVariable String id,
            @RequestParam(
                    name = "mode",
                    defaultValue = "SEQUENTIAL"
            ) ExecutionMode mode,
            UriComponentsBuilder uriBuilder) {

        var execution
                = workflowService.executeWorkflow(id, mode);

        var location = uriBuilder
                .replaceQuery(null)
                .path("/api/v1/executions/{id}")
                .buildAndExpand(execution.getExecutionId())
                .toUri();

        return ResponseEntity
                .created(location)
                .body(WorkflowExecutionResponse.from(execution));
    }

    @GetMapping("/{id}/executions")
    public List<WorkflowExecutionResponse> getWorkflowExecutions(
            @PathVariable String id) {

        return workflowService.getWorkflowExecutions(id)
                .stream()
                .map(WorkflowExecutionResponse::from)
                .toList();
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteWorkflow(
            @PathVariable String id) {

        workflowService.deleteWorkflow(id);

        return ResponseEntity.noContent().build();
    }
}
