
package io.flowforge.core.model;

import java.util.Objects;

public record TaskDefinition(
        String id,
        String name,
        String type
) {

    public TaskDefinition {

        Objects.requireNonNull(id, "Task ID is required");
        Objects.requireNonNull(name, "Task name is required");
        Objects.requireNonNull(type, "Task type is required");

        if (id.isBlank()) {
            throw new IllegalArgumentException(
                    "Task ID cannot be blank");
        }

        if (name.isBlank()) {
            throw new IllegalArgumentException(
                    "Task name cannot be blank");
        }

        if (type.isBlank()) {
            throw new IllegalArgumentException(
                    "Task type cannot be blank");
        }
    }
}
