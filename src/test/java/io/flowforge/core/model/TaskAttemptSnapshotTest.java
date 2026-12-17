package io.flowforge.core.model;

import io.flowforge.core.resilience.ResiliencePolicy;
import io.flowforge.core.retry.FailureType;
import io.flowforge.core.retry.JitterStrategy;
import io.flowforge.core.retry.RetryAttempt;
import io.flowforge.core.retry.RetryPolicy;
import io.flowforge.core.timeout.TimeoutPolicy;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TaskAttemptSnapshotTest {

    private TaskDefinition definition() {

        return new TaskDefinition(
                "A",
                "Inventory",
                "LOG",
                List.of(),
                new ResiliencePolicy(
                        new RetryPolicy(
                                4,
                                1000,
                                2.0,
                                10000
                        ),
                        TimeoutPolicy.ofSeconds(5),
                        JitterStrategy.NONE
                )
        );
    }

    private TaskExecution runningTask() {

        var execution =
                new TaskExecution(definition());

        execution.start();

        return execution;
    }

    private RetryAttempt success(int number) {

        Instant now = Instant.now();

        return new RetryAttempt(
                number,
                now,
                now,
                true,
                null,
                null,
                0
        );
    }

    private RetryAttempt failure(
            int number,
            long delay) {

        Instant now = Instant.now();

        return new RetryAttempt(
                number,
                now,
                now,
                false,
                FailureType.RETRYABLE,
                "Temporary failure",
                delay
        );
    }

    @Test
    void shouldSnapshotPendingTask() {

        var task = new TaskExecution(definition());

        var snapshot = task.snapshot();

        assertEquals(
                TaskStatus.PENDING,
                snapshot.status()
        );

        assertFalse(snapshot.hasAttemptHistory());

        assertEquals(0, snapshot.attemptCount());

        assertEquals(0, snapshot.retryCount());

        assertEquals(0, snapshot.totalRetryDelayMs());
    }

    @Test
    void shouldSnapshotRunningTask() {

        var task = runningTask();

        var snapshot = task.snapshot();

        assertEquals(
                TaskStatus.RUNNING,
                snapshot.status()
        );

        assertFalse(snapshot.hasAttemptHistory());

        assertNotNull(snapshot.startedAt());

        assertNull(snapshot.completedAt());
    }

    @Test
    void shouldSnapshotSuccessfulFirstAttempt() {

        var task = runningTask();

        task.complete(
                "SUCCESS",
                List.of(success(1))
        );

        var snapshot = task.snapshot();

        assertEquals(
                TaskStatus.COMPLETED,
                snapshot.status()
        );

        assertEquals("SUCCESS", snapshot.result());

        assertEquals(1, snapshot.attemptCount());

        assertEquals(0, snapshot.retryCount());

        assertFalse(snapshot.wasRetried());
    }

    @Test
    void shouldSnapshotSuccessfulRecovery() {

        var task = runningTask();

        task.complete(
                "RECOVERED",
                List.of(
                        failure(1, 1000),
                        failure(2, 2000),
                        success(3)
                )
        );

        var snapshot = task.snapshot();

        assertEquals(3, snapshot.attemptCount());

        assertEquals(2, snapshot.retryCount());

        assertTrue(snapshot.wasRetried());

        assertTrue(snapshot.hasAttemptHistory());

        assertEquals(
                3000,
                snapshot.totalRetryDelayMs()
        );

        assertEquals(
                task.getAttempts(),
                snapshot.attempts()
        );
    }

    @Test
    void shouldSnapshotExhaustedRetries() {

        var task = runningTask();

        task.fail(
                "Retries exhausted",
                List.of(
                        failure(1, 1000),
                        failure(2, 2000),
                        failure(3, 4000),
                        failure(4, 0)
                )
        );

        var snapshot = task.snapshot();

        assertEquals(
                TaskStatus.FAILED,
                snapshot.status()
        );

        assertEquals(
                "Retries exhausted",
                snapshot.errorMessage()
        );

        assertEquals(4, snapshot.attemptCount());

        assertEquals(3, snapshot.retryCount());

        assertEquals(
                7000,
                snapshot.totalRetryDelayMs()
        );
    }

    @Test
    void shouldExposeImmutableAttemptHistory() {

        var task = runningTask();

        task.complete(
                "SUCCESS",
                List.of(success(1))
        );

        var snapshot = task.snapshot();

        assertThrows(
                UnsupportedOperationException.class,
                () -> snapshot.attempts().clear()
        );
    }

    @Test
    void shouldDefensivelyCopyAttemptHistory() {

        var history = new ArrayList<RetryAttempt>();

        history.add(failure(1, 1000));

        history.add(success(2));

        Instant now = Instant.now();

        var snapshot = new TaskExecutionSnapshot(
                UUID.randomUUID(),
                definition(),
                TaskStatus.COMPLETED,
                now,
                now,
                now,
                "SUCCESS",
                null,
                history
        );

        history.clear();

        assertEquals(2, snapshot.attemptCount());

        assertEquals(1, snapshot.retryCount());
    }

    @Test
    void shouldPreserveSnapshotAfterTaskChanges() {

        var task = runningTask();

        var before = task.snapshot();

        task.complete(
                "SUCCESS",
                List.of(
                        failure(1, 1000),
                        success(2)
                )
        );

        var after = task.snapshot();

        assertEquals(
                TaskStatus.RUNNING,
                before.status()
        );

        assertTrue(before.attempts().isEmpty());

        assertNull(before.result());

        assertEquals(
                TaskStatus.COMPLETED,
                after.status()
        );

        assertEquals(2, after.attemptCount());

        assertEquals("SUCCESS", after.result());
    }

    @Test
    void shouldPreserveLegacyConstructor() {

        var snapshot = new TaskExecutionSnapshot(
                UUID.randomUUID(),
                definition(),
                TaskStatus.PENDING,
                Instant.now(),
                null,
                null,
                null,
                null
        );

        assertTrue(snapshot.attempts().isEmpty());

        assertEquals(0, snapshot.attemptCount());

        assertFalse(snapshot.wasRetried());
    }

    @Test
    void shouldRejectNullAttemptHistory() {

        assertThrows(
                NullPointerException.class,
                () -> new TaskExecutionSnapshot(
                        UUID.randomUUID(),
                        definition(),
                        TaskStatus.PENDING,
                        Instant.now(),
                        null,
                        null,
                        null,
                        null,
                        null
                )
        );
    }

    @Test
    void shouldPreserveExecutionIdentity() {

        var task = runningTask();

        task.complete(
                "SUCCESS",
                List.of(success(1))
        );

        var snapshot = task.snapshot();

        assertEquals(
                task.getExecutionId(),
                snapshot.executionId()
        );

        assertEquals(
                task.getDefinition(),
                snapshot.definition()
        );

        assertEquals(
                task.getCreatedAt(),
                snapshot.createdAt()
        );

        assertEquals(
                task.getStartedAt(),
                snapshot.startedAt()
        );

        assertEquals(
                task.getCompletedAt(),
                snapshot.completedAt()
        );
    }

    @Test
    void shouldRestoreTaskFromSnapshot() {

        var task = runningTask();

        task.complete(
                "RECOVERED",
                List.of(
                        failure(1, 1000),
                        failure(2, 2000),
                        success(3)
                )
        );

        var snapshot = task.snapshot();

        var restored = TaskExecution.restore(
                snapshot.executionId(),
                snapshot.definition(),
                snapshot.createdAt(),
                snapshot.status(),
                snapshot.startedAt(),
                snapshot.completedAt(),
                snapshot.result(),
                snapshot.errorMessage(),
                snapshot.attempts()
        );

        assertEquals(
                snapshot,
                restored.snapshot()
        );

        assertEquals(3, restored.getAttemptCount());

        assertEquals(2, restored.getRetryCount());

        assertEquals(
                3000,
                restored.getTotalRetryDelayMs()
        );
    }

    @Test
    void shouldPreserveSkippedTaskSnapshot() {

        var task = new TaskExecution(definition());

        task.skip();

        var snapshot = task.snapshot();

        assertEquals(
                TaskStatus.SKIPPED,
                snapshot.status()
        );

        assertFalse(snapshot.hasAttemptHistory());

        assertEquals(0, snapshot.attemptCount());
    }

    @Test
    void shouldProduceEqualSnapshotsForUnchangedTask() {

        var task = runningTask();

        task.complete(
                "SUCCESS",
                List.of(success(1))
        );

        var first = task.snapshot();

        var second = task.snapshot();

        assertEquals(first, second);

        assertEquals(
                first.hashCode(),
                second.hashCode()
        );
    }

    @Test
    void shouldPreserveHistoryInsideWorkflowSnapshot() {

        var task = runningTask();

        task.complete(
                "SUCCESS",
                List.of(
                        failure(1, 1000),
                        success(2)
                )
        );

        var workflow = new WorkflowDefinition(
                "workflow-1",
                "Snapshot Test",
                List.of(task.getDefinition())
        );

        var snapshot = new WorkflowExecutionSnapshot(
                UUID.randomUUID(),
                workflow,
                WorkflowStatus.COMPLETED,
                task.getCreatedAt(),
                task.getStartedAt(),
                task.getCompletedAt(),
                null,
                List.of(task.snapshot())
        );

        var taskSnapshot =
                snapshot.tasks().getFirst();

        assertEquals(
                2,
                taskSnapshot.attemptCount()
        );

        assertEquals(
                1,
                taskSnapshot.retryCount()
        );

        assertEquals(
                1000,
                taskSnapshot.totalRetryDelayMs()
        );

        assertThrows(
                UnsupportedOperationException.class,
                () -> taskSnapshot.attempts().clear()
        );
    }
}