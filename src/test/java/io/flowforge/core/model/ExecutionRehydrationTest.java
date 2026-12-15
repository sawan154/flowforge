
package io.flowforge.core.model;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ExecutionRehydrationTest {

    private final TaskDefinition task =
            new TaskDefinition(
                    "task-1",
                    "Process Order",
                    "LOG"
            );

    private final WorkflowDefinition workflow =
            new WorkflowDefinition(
                    "workflow-1",
                    "Order Processing",
                    List.of(task)
            );

    private final Instant createdAt =
            Instant.parse("2026-01-01T10:00:00Z");

    private final Instant startedAt =
            createdAt.plusSeconds(1);

    private final Instant completedAt =
            startedAt.plusSeconds(5);

    @Test
    void shouldRestoreOriginalTaskExecutionId() {

        UUID id = UUID.randomUUID();

        TaskExecution restored = TaskExecution.restore(
                id,
                task,
                createdAt,
                TaskStatus.COMPLETED,
                startedAt,
                completedAt,
                "Success",
                null
        );

        assertEquals(id, restored.getExecutionId());
        assertEquals(task, restored.getDefinition());
    }

    @Test
    void shouldRestoreTaskTimestampsAndDuration() {

        TaskExecution restored = TaskExecution.restore(
                UUID.randomUUID(),
                task,
                createdAt,
                TaskStatus.COMPLETED,
                startedAt,
                completedAt,
                "Success",
                null
        );

        assertEquals(createdAt, restored.getCreatedAt());
        assertEquals(startedAt, restored.getStartedAt());
        assertEquals(completedAt, restored.getCompletedAt());
        assertEquals(
                Duration.ofSeconds(5),
                restored.getDuration()
        );
    }

    @Test
    void shouldRestoreTaskResult() {

        TaskExecution restored = TaskExecution.restore(
                UUID.randomUUID(),
                task,
                createdAt,
                TaskStatus.COMPLETED,
                startedAt,
                completedAt,
                "Order processed",
                null
        );

        assertEquals(
                TaskStatus.COMPLETED,
                restored.getStatus()
        );

        assertEquals(
                "Order processed",
                restored.getResult()
        );
    }

    @Test
    void shouldRestoreFailedTask() {

        TaskExecution restored = TaskExecution.restore(
                UUID.randomUUID(),
                task,
                createdAt,
                TaskStatus.FAILED,
                startedAt,
                completedAt,
                null,
                "Payment failed"
        );

        assertEquals(TaskStatus.FAILED, restored.getStatus());
        assertEquals("Payment failed", restored.getErrorMessage());
    }

    @Test
    void shouldRestoreCompleteWorkflowExecution() {

        UUID workflowId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();

        TaskExecution restoredTask = TaskExecution.restore(
                taskId,
                task,
                createdAt,
                TaskStatus.COMPLETED,
                startedAt,
                completedAt,
                "Success",
                null
        );

        WorkflowExecution restored =
                WorkflowExecution.restore(
                        workflowId,
                        workflow,
                        List.of(restoredTask),
                        createdAt,
                        WorkflowStatus.COMPLETED,
                        startedAt,
                        completedAt,
                        null
                );

        assertEquals(workflowId, restored.getExecutionId());
        assertEquals(workflow, restored.getDefinition());
        assertEquals(WorkflowStatus.COMPLETED, restored.getStatus());
        assertEquals(createdAt, restored.getCreatedAt());
        assertEquals(startedAt, restored.getStartedAt());
        assertEquals(completedAt, restored.getCompletedAt());
        assertEquals(Duration.ofSeconds(5), restored.getDuration());

        assertEquals(
                taskId,
                restored.getTaskExecutions()
                        .get(0)
                        .getExecutionId()
        );
    }

    @Test
    void shouldRejectMissingTaskExecutions() {

        assertThrows(
                IllegalArgumentException.class,
                () -> WorkflowExecution.restore(
                        UUID.randomUUID(),
                        workflow,
                        List.of(),
                        createdAt,
                        WorkflowStatus.COMPLETED,
                        startedAt,
                        completedAt,
                        null
                )
        );
    }

    @Test
    void shouldRejectMismatchedTaskDefinition() {

        TaskExecution incorrectTask =
                new TaskExecution(
                        new TaskDefinition(
                                "different-task",
                                "Different Task",
                                "LOG"
                        )
                );

        assertThrows(
                IllegalArgumentException.class,
                () -> WorkflowExecution.restore(
                        UUID.randomUUID(),
                        workflow,
                        List.of(incorrectTask),
                        createdAt,
                        WorkflowStatus.PENDING,
                        null,
                        null,
                        null
                )
        );
    }

    @Test
    void shouldPreventRestartingCompletedTask() {

        TaskExecution restored = TaskExecution.restore(
                UUID.randomUUID(),
                task,
                createdAt,
                TaskStatus.COMPLETED,
                startedAt,
                completedAt,
                "Success",
                null
        );

        assertThrows(
                IllegalStateException.class,
                restored::start
        );
    }
}
