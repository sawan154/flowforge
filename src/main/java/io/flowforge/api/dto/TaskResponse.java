package io.flowforge.api.dto;

import io.flowforge.core.model.TaskDefinition;
import java.util.List;

public record TaskResponse(
        String id, String name, String type,
        List<String> dependencies, ResilienceDto resilience
) {
    public TaskResponse {
        dependencies = List.copyOf(dependencies);
        if (resilience == null) resilience = ResilienceDto.disabled();
    }

    public TaskResponse(String id, String name, String type, List<String> dependencies) {
        this(id, name, type, dependencies, ResilienceDto.disabled());
    }

    public static TaskResponse from(TaskDefinition task) {
        return new TaskResponse(task.id(), task.name(), task.type(), task.dependencies(),
                ResilienceDto.from(task.resiliencePolicy()));
    }
}
