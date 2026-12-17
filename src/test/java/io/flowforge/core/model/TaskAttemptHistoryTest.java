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

import static org.junit.jupiter.api.Assertions.*;

class TaskAttemptHistoryTest {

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

        var execution = new TaskExecution(
                definition()
        );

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

    private RetryAttempt permanentFailure(int number) {

        Instant now = Instant.now();

        return new RetryAttempt(
                number,
                now,
                now,
                false,
                FailureType.NON_RETRYABLE,
                "Permanent failure",
                0
        );
    }

    @Test
    void shouldStartWithEmptyHistory() {

        var task = new TaskExecution(definition());

        assertTrue(task.getAttempts().isEmpty());

        assertEquals(0, task.getAttemptCount());

        assertEquals(0, task.getRetryCount());

        assertFalse(task.wasRetried());

        assertFalse(task.hasAttemptHistory());

        assertEquals(0, task.getTotalRetryDelayMs());
    }

    @Test
    void shouldRecordFirstAttemptSuccess() {

        var task = runningTask();

        task.complete(
                "SUCCESS",
                List.of(success(1))
        );

        assertEquals(
                TaskStatus.COMPLETED,
                task.getStatus()
        );

        assertEquals(1, task.getAttemptCount());

        assertEquals(0, task.getRetryCount());

        assertFalse(task.wasRetried());

        assertTrue(task.hasAttemptHistory());
    }

    @Test
    void shouldRecordSuccessfulRecovery() {

        var task = runningTask();

        task.complete(
                "RECOVERED",
                List.of(
                        failure(1, 1000),
                        failure(2, 2000),
                        success(3)
                )
        );

        assertEquals("RECOVERED", task.getResult());

        assertEquals(3, task.getAttemptCount());

        assertEquals(2, task.getRetryCount());

        assertTrue(task.wasRetried());

        assertEquals(
                3000,
                task.getTotalRetryDelayMs()
        );
    }

    @Test
    void shouldRecordExhaustedRetries() {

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

        assertEquals(
                TaskStatus.FAILED,
                task.getStatus()
        );

        assertEquals(4, task.getAttemptCount());

        assertEquals(3, task.getRetryCount());

        assertEquals(
                7000,
                task.getTotalRetryDelayMs()
        );
    }

    @Test
    void shouldRecordPermanentFailureAfterRetry() {

        var task = runningTask();

        task.fail(
                "Permanent failure",
                List.of(
                        failure(1, 1000),
                        permanentFailure(2)
                )
        );

        assertEquals(2, task.getAttemptCount());

        assertEquals(1, task.getRetryCount());

        assertEquals(
                FailureType.NON_RETRYABLE,
                task.getAttempts()
                        .getLast()
                        .failureType()
        );
    }

    @Test
    void shouldProtectHistoryFromExternalModification() {

        var task = runningTask();

        var history = new ArrayList<RetryAttempt>();

        history.add(failure(1, 1000));

        history.add(success(2));

        task.complete("SUCCESS", history);

        history.clear();

        assertEquals(2, task.getAttemptCount());
    }

    @Test
    void shouldExposeImmutableHistory() {

        var task = runningTask();

        task.complete(
                "SUCCESS",
                List.of(success(1))
        );

        assertThrows(
                UnsupportedOperationException.class,
                () -> task.getAttempts().clear()
        );
    }

    @Test
    void shouldRejectNullHistory() {

        var task = runningTask();

        assertThrows(
                NullPointerException.class,
                () -> task.complete("SUCCESS", null)
        );

        assertEquals(
                TaskStatus.RUNNING,
                task.getStatus()
        );
    }

    @Test
    void shouldRejectEmptyHistory() {

        var task = runningTask();

        assertThrows(
                IllegalArgumentException.class,
                () -> task.complete(
                        "SUCCESS",
                        List.of()
                )
        );
    }

    @Test
    void shouldRejectMissingAttemptNumber() {

        var task = runningTask();

        assertThrows(
                IllegalArgumentException.class,
                () -> task.complete(
                        "SUCCESS",
                        List.of(
                                failure(1, 1000),
                                success(3)
                        )
                )
        );
    }

    @Test
    void shouldRejectDuplicateAttemptNumbers() {

        var task = runningTask();

        assertThrows(
                IllegalArgumentException.class,
                () -> task.complete(
                        "SUCCESS",
                        List.of(
                                failure(1, 1000),
                                success(1)
                        )
                )
        );
    }

    @Test
    void shouldRejectSuccessBeforeFinalAttempt() {

        var task = runningTask();

        assertThrows(
                IllegalArgumentException.class,
                () -> task.complete(
                        "SUCCESS",
                        List.of(
                                success(1),
                                success(2)
                        )
                )
        );
    }

    @Test
    void shouldRejectFailedFinalAttemptForCompletion() {

        var task = runningTask();

        assertThrows(
                IllegalArgumentException.class,
                () -> task.complete(
                        "SUCCESS",
                        List.of(failure(1, 0))
                )
        );
    }

    @Test
    void shouldRejectSuccessfulFinalAttemptForFailure() {

        var task = runningTask();

        assertThrows(
                IllegalArgumentException.class,
                () -> task.fail(
                        "FAILED",
                        List.of(success(1))
                )
        );
    }

    @Test
    void shouldRejectRetryAfterPermanentFailure() {

        var task = runningTask();

        assertThrows(
                IllegalArgumentException.class,
                () -> task.complete(
                        "SUCCESS",
                        List.of(
                                permanentFailure(1),
                                success(2)
                        )
                )
        );
    }

    @Test
    void shouldRejectExcessiveAttempts() {

        var task = runningTask();

        assertThrows(
                IllegalArgumentException.class,
                () -> task.complete(
                        "SUCCESS",
                        List.of(
                                failure(1, 1000),
                                failure(2, 2000),
                                failure(3, 4000),
                                failure(4, 8000),
                                success(5)
                        )
                )
        );
    }

    @Test
    void shouldRejectExcessiveRetryDelay() {

        var task = runningTask();

        assertThrows(
                IllegalArgumentException.class,
                () -> task.complete(
                        "SUCCESS",
                        List.of(
                                failure(1, 10001),
                                success(2)
                        )
                )
        );
    }

    @Test
    void shouldRejectDelayAfterFinalFailure() {

        var task = runningTask();

        assertThrows(
                IllegalArgumentException.class,
                () -> task.fail(
                        "FAILED",
                        List.of(failure(1, 1000))
                )
        );
    }

    @Test
    void shouldPreserveLegacyCompletion() {

        var task = runningTask();

        task.complete("SUCCESS");

        assertEquals(
                TaskStatus.COMPLETED,
                task.getStatus()
        );

        assertFalse(task.hasAttemptHistory());

        assertEquals(0, task.getAttemptCount());
    }

    @Test
    void shouldPreserveLegacyFailure() {

        var task = runningTask();

        task.fail("FAILED");

        assertEquals(
                TaskStatus.FAILED,
                task.getStatus()
        );

        assertFalse(task.hasAttemptHistory());
    }

    @Test
    void shouldRejectHistoryForPendingTask() {

        var task = new TaskExecution(definition());

        assertThrows(
                IllegalStateException.class,
                () -> task.complete(
                        "SUCCESS",
                        List.of(success(1))
                )
        );
    }

    @Test
    void shouldRejectSecondCompletion() {

        var task = runningTask();

        task.complete(
                "SUCCESS",
                List.of(success(1))
        );

        assertThrows(
                IllegalStateException.class,
                () -> task.complete(
                        "SECOND",
                        List.of(success(1))
                )
        );

        assertEquals("SUCCESS", task.getResult());
    }

    @Test
    void shouldRestoreAttemptHistory() {

        var task = runningTask();

        task.complete(
                "SUCCESS",
                List.of(
                        failure(1, 1000),
                        success(2)
                )
        );

        var restored = TaskExecution.restore(
                task.getExecutionId(),
                task.getDefinition(),
                task.getCreatedAt(),
                task.getStatus(),
                task.getStartedAt(),
                task.getCompletedAt(),
                task.getResult(),
                task.getErrorMessage(),
                task.getAttempts()
        );

        assertEquals(
                task.getExecutionId(),
                restored.getExecutionId()
        );

        assertEquals(
                task.getAttempts(),
                restored.getAttempts()
        );

        assertEquals(2, restored.getAttemptCount());

        assertEquals(1, restored.getRetryCount());

        assertEquals(
                1000,
                restored.getTotalRetryDelayMs()
        );
    }

    @Test
    void shouldNotMutateStateAfterInvalidHistory() {

        var task = runningTask();

        assertThrows(
                IllegalArgumentException.class,
                () -> task.complete(
                        "INVALID",
                        List.of(success(5))
                )
        );

        assertEquals(
                TaskStatus.RUNNING,
                task.getStatus()
        );

        assertNull(task.getResult());

        assertNull(task.getCompletedAt());

        assertTrue(task.getAttempts().isEmpty());

        task.complete(
                "VALID",
                List.of(success(1))
        );

        assertEquals(
                TaskStatus.COMPLETED,
                task.getStatus()
        );
    }
}