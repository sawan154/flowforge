package io.flowforge.api.dto;

import io.flowforge.core.model.TaskDefinition;

import java.util.List;

public record TaskResponse(

        String id,
        String name,
        String type,
        List<String> dependencies

) {

    public TaskResponse {
        dependencies = List.copyOf(dependencies);
    }

    public static TaskResponse from(
            TaskDefinition task) {

        return new TaskResponse(
                task.id(),
                task.name(),
                task.type(),
                task.dependencies()
        );
    }
}