
package io.flowforge.api.dto;

import io.flowforge.core.model.TaskDefinition;

public record TaskResponse(
        String id,
        String name,
        String type
) {

    public static TaskResponse from(TaskDefinition task) {

        return new TaskResponse(
                task.id(),
                task.name(),
                task.type()
        );
    }
}
