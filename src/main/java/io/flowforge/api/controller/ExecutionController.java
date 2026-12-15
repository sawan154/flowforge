
package io.flowforge.api.controller;

import io.flowforge.api.dto.WorkflowExecutionResponse;
import io.flowforge.service.WorkflowService;

import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/executions")
public final class ExecutionController {

    private final WorkflowService workflowService;

    public ExecutionController(
            WorkflowService workflowService) {

        this.workflowService = workflowService;
    }

    @GetMapping("/{id}")
    public WorkflowExecutionResponse getExecution(
            @PathVariable UUID id) {

        return WorkflowExecutionResponse.from(
                workflowService.getExecution(id));
    }

    @GetMapping
    public List<WorkflowExecutionResponse> getAllExecutions() {

        return workflowService.getAllExecutions()
                .stream()
                .map(WorkflowExecutionResponse::from)
                .toList();
    }
}
