
package io.flowforge.core.model;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TaskDependencyTest {

    @Test
    void shouldCreateTaskWithoutDependencies() {

        TaskDefinition task = new TaskDefinition(
                "validate",
                "Validate Order",
                "LOG"
        );

        assertTrue(task.dependencies().isEmpty());
        assertFalse(task.hasDependencies());
    }

    @Test
    void shouldCreateTaskWithSingleDependency() {

        TaskDefinition task = new TaskDefinition(
                "payment",
                "Process Payment",
                "LOG",
                List.of("validate")
        );

        assertEquals(
                List.of("validate"),
                task.dependencies()
        );

        assertTrue(task.hasDependencies());
    }

    @Test
    void shouldCreateTaskWithMultipleDependencies() {

        TaskDefinition task = new TaskDefinition(
                "shipment",
                "Create Shipment",
                "LOG",
                List.of("payment", "inventory")
        );

        assertEquals(2, task.dependencies().size());

        assertEquals(
                List.of("payment", "inventory"),
                task.dependencies()
        );
    }

    @Test
    void shouldRejectSelfDependency() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new TaskDefinition(
                        "payment",
                        "Process Payment",
                        "LOG",
                        List.of("payment")
                )
        );
    }

    @Test
    void shouldRejectDuplicateDependencies() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new TaskDefinition(
                        "payment",
                        "Process Payment",
                        "LOG",
                        List.of("validate", "validate")
                )
        );
    }

    @Test
    void shouldRejectBlankDependency() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new TaskDefinition(
                        "payment",
                        "Process Payment",
                        "LOG",
                        List.of(" ")
                )
        );
    }

    @Test
    void shouldRejectNullDependencyList() {

        assertThrows(
                NullPointerException.class,
                () -> new TaskDefinition(
                        "payment",
                        "Process Payment",
                        "LOG",
                        null
                )
        );
    }

    @Test
    void shouldRejectNullDependencyElement() {

        List<String> dependencies = new ArrayList<>();
        dependencies.add(null);

        assertThrows(
                IllegalArgumentException.class,
                () -> new TaskDefinition(
                        "payment",
                        "Process Payment",
                        "LOG",
                        dependencies
                )
        );
    }

    @Test
    void shouldProtectDependenciesFromExternalModification() {

        List<String> dependencies = new ArrayList<>();

        dependencies.add("validate");

        TaskDefinition task = new TaskDefinition(
                "payment",
                "Process Payment",
                "LOG",
                dependencies
        );

        dependencies.add("inventory");

        assertEquals(
                List.of("validate"),
                task.dependencies()
        );
    }

    @Test
    void shouldExposeImmutableDependencies() {

        TaskDefinition task = new TaskDefinition(
                "payment",
                "Process Payment",
                "LOG",
                List.of("validate")
        );

        assertThrows(
                UnsupportedOperationException.class,
                () -> task.dependencies().add("inventory")
        );
    }
}
