
package io.flowforge.core.model;

import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.Objects;

public record WorkflowDefinition(
        String id,
        String name,
        List<TaskDefinition> tasks
) {

    public WorkflowDefinition {

        Objects.requireNonNull(id, "Workflow ID is required");
        Objects.requireNonNull(name, "Workflow name is required");
        Objects.requireNonNull(tasks, "Tasks are required");

        if (id.isBlank() || name.isBlank()) {
            throw new IllegalArgumentException(
                    "Workflow ID and name cannot be blank");
        }

        tasks = List.copyOf(tasks);

        if (tasks.isEmpty()) {
            throw new IllegalArgumentException(
                    "Workflow must contain at least one task");
        }

        Set<String> taskIds = new HashSet<>();

        for (TaskDefinition task : tasks) {

            if (!taskIds.add(task.id())) {
                throw new IllegalArgumentException(
                        "Duplicate task ID: " + task.id());
            }
        }
    }
}
