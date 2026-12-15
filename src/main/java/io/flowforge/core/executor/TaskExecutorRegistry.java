
package io.flowforge.core.executor;

import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Component
public final class TaskExecutorRegistry {

    private final Map<String, TaskExecutor> executors;

    public TaskExecutorRegistry(List<TaskExecutor> executors) {

        Map<String, TaskExecutor> registry = new HashMap<>();

        for (TaskExecutor executor : executors) {

            String type = Objects.requireNonNull(
                    executor.getType());

            if (type.isBlank()) {
                throw new IllegalArgumentException(
                        "Executor type cannot be blank");
            }

            TaskExecutor existing =
                    registry.putIfAbsent(type, executor);

            if (existing != null) {
                throw new IllegalArgumentException(
                        "Duplicate executor type: " + type);
            }
        }

        this.executors = Map.copyOf(registry);
    }

    public TaskExecutor getExecutor(String type) {

        TaskExecutor executor = executors.get(type);

        if (executor == null) {
            throw new IllegalArgumentException(
                    "No executor registered for type: " + type);
        }

        return executor;
    }

    public boolean supports(String type) {
        return executors.containsKey(type);
    }
}
