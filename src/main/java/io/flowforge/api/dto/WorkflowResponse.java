
package io.flowforge.api.dto;

import io.flowforge.core.model.WorkflowDefinition;

import java.util.List;

public record WorkflowResponse(
        String id,
        String name,
        List<TaskResponse> tasks
) {

    public static WorkflowResponse from(
            WorkflowDefinition workflow) {

        return new WorkflowResponse(
                workflow.id(),
                workflow.name(),
                workflow.tasks()
                        .stream()
                        .map(TaskResponse::from)
                        .toList()
        );
    }
}
