
package io.flowforge.core.model;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WorkflowDefinitionTest {

    @Test
    void shouldCreateValidWorkflow() {

        TaskDefinition task = new TaskDefinition(
                "t1", "Process Payment", "PAYMENT");

        WorkflowDefinition workflow =
                new WorkflowDefinition(
                        "w1",
                        "Order Processing",
                        List.of(task));

        assertEquals("w1", workflow.id());
        assertEquals(1, workflow.tasks().size());
    }

    @Test
    void shouldRejectEmptyWorkflow() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new WorkflowDefinition(
                        "w1", "Empty Workflow", List.of())
        );
    }

    @Test
    void shouldRejectDuplicateTaskIds() {

        TaskDefinition task1 =
                new TaskDefinition("t1", "Payment", "PAYMENT");

        TaskDefinition task2 =
                new TaskDefinition("t1", "Email", "EMAIL");

        assertThrows(
                IllegalArgumentException.class,
                () -> new WorkflowDefinition(
                        "w1",
                        "Duplicate Tasks",
                        List.of(task1, task2))
        );
    }

    @Test
    void shouldRejectBlankTaskId() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new TaskDefinition(
                        "", "Payment", "PAYMENT")
        );
    }

    @Test
    void shouldProtectWorkflowFromExternalModification() {

        List<TaskDefinition> tasks = new ArrayList<>();

        tasks.add(new TaskDefinition(
                "t1", "Payment", "PAYMENT"));

        WorkflowDefinition workflow =
                new WorkflowDefinition(
                        "w1", "Order Processing", tasks);

        tasks.clear();

        assertEquals(1, workflow.tasks().size());

        assertThrows(
                UnsupportedOperationException.class,
                () -> workflow.tasks().clear()
        );
    }
}
