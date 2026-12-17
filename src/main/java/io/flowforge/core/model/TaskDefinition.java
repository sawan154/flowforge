package io.flowforge.core.model;

import io.flowforge.core.resilience.ResiliencePolicy;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record TaskDefinition(

        String id,

        String name,

        String type,

        List<String> dependencies,

        ResiliencePolicy resiliencePolicy

) {

    public TaskDefinition {

        Objects.requireNonNull(
                id,
                "Task ID is required"
        );

        Objects.requireNonNull(
                name,
                "Task name is required"
        );

        Objects.requireNonNull(
                type,
                "Task type is required"
        );

        Objects.requireNonNull(
                dependencies,
                "Dependencies cannot be null"
        );

        Objects.requireNonNull(
                resiliencePolicy,
                "Resilience policy is required"
        );

        if (id.isBlank()) {

            throw new IllegalArgumentException(
                    "Task ID cannot be blank"
            );
        }

        if (name.isBlank()) {

            throw new IllegalArgumentException(
                    "Task name cannot be blank"
            );
        }

        if (type.isBlank()) {

            throw new IllegalArgumentException(
                    "Task type cannot be blank"
            );
        }

        Set<String> uniqueDependencies =
                new HashSet<>();

        for (String dependency : dependencies) {

            if (dependency == null ||
                    dependency.isBlank()) {

                throw new IllegalArgumentException(
                        "Dependency ID cannot be null or blank"
                );
            }

            if (id.equals(dependency)) {

                throw new IllegalArgumentException(
                        "Task cannot depend on itself: "
                                + id
                );
            }

            if (!uniqueDependencies.add(dependency)) {

                throw new IllegalArgumentException(
                        "Duplicate dependency: "
                                + dependency
                );
            }
        }

        dependencies = List.copyOf(dependencies);
    }

    public TaskDefinition(
            String id,
            String name,
            String type) {

        this(
                id,
                name,
                type,
                List.of(),
                ResiliencePolicy.disabled()
        );
    }

    public TaskDefinition(
            String id,
            String name,
            String type,
            List<String> dependencies) {

        this(
                id,
                name,
                type,
                dependencies,
                ResiliencePolicy.disabled()
        );
    }

    public boolean hasDependencies() {

        return !dependencies.isEmpty();
    }

    public boolean retriesEnabled() {

        return resiliencePolicy.retriesEnabled();
    }

    public boolean timeoutEnabled() {

        return resiliencePolicy.timeoutEnabled();
    }

    public boolean resilienceEnabled() {

        return resiliencePolicy.resilienceEnabled();
    }
}