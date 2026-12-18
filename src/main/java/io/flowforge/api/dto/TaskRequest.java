package io.flowforge.api.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public record TaskRequest(
        @NotBlank(message = "Task ID is required") @Size(max = 255) String id,
        @NotBlank(message = "Task name is required") @Size(max = 255) String name,
        @NotBlank(message = "Task type is required") @Size(max = 100) String type,
        List<@NotBlank(message = "Dependency ID cannot be blank")
                @Size(max = 255) String> dependencies,
        @Valid ResilienceDto resilience
) {
    public TaskRequest {
        dependencies = dependencies == null ? List.of()
                : Collections.unmodifiableList(new ArrayList<>(dependencies));
        if (resilience == null) resilience = ResilienceDto.disabled();
    }

    public TaskRequest(String id, String name, String type, List<String> dependencies) {
        this(id, name, type, dependencies, null);
    }

    public TaskRequest(String id, String name, String type) {
        this(id, name, type, List.of());
    }
}
