package io.flowforge.api.dto;

import io.flowforge.core.model.TaskDefinition;
import io.flowforge.core.model.TaskExecution;
import io.flowforge.core.model.TaskStatus;
import io.flowforge.core.resilience.ResiliencePolicy;
import io.flowforge.core.retry.FailureType;
import io.flowforge.core.retry.RetryAttempt;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TaskAttemptResponseTest {
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private final TaskDefinition definition = new TaskDefinition(
            "B", "Check payment", "LOG", List.of("A"), ResiliencePolicy.defaultPolicy());

    private RetryAttempt attempt(int number, int offset, FailureType failure, long delay) {
        return new RetryAttempt(number, START.plusMillis(offset), START.plusMillis(offset + 10),
                failure == null, failure, failure == null ? null : "internal detail", delay);
    }

    private TaskExecutionResponse recovered() {
        TaskExecution task = TaskExecution.restore(UUID.randomUUID(), definition, START,
                TaskStatus.COMPLETED, START, START.plusMillis(3030), "ok", null, List.of(
                        attempt(1, 0, FailureType.RETRYABLE, 1000),
                        attempt(2, 1010, FailureType.RETRYABLE, 2000),
                        attempt(3, 3020, null, 0)));
        return TaskExecutionResponse.from(task);
    }

    @Test
    void countsRecordedAttemptsAndScheduledDelays() {
        var response = recovered();
        assertEquals(3, response.attemptCount());
        assertEquals(2, response.retryCount());
        assertEquals(3000L, response.totalRetryDelayMs());
        assertEquals(3030L, response.durationMs());
        assertEquals("ok", response.result());
        assertEquals(List.of("A"), response.dependencies());
    }

    @Test
    void preservesAttemptOrderAndClassification() {
        var rows = recovered().attempts();
        assertEquals(List.of(1, 2, 3), rows.stream().map(RetryAttemptResponse::attemptNumber).toList());
        assertEquals(FailureType.RETRYABLE, rows.getFirst().failureType());
        assertFalse(rows.getFirst().successful());
        assertEquals(2000L, rows.get(1).retryDelayMs());
        assertEquals(START.plusMillis(1010), rows.get(1).startedAt());
        assertEquals(START.plusMillis(1020), rows.get(1).completedAt());
        assertTrue(rows.getLast().successful());
        assertNull(rows.getLast().failureType());
        assertEquals(0L, rows.getLast().retryDelayMs());
    }

    @Test
    void legacyCompletionDoesNotInventAttempts() {
        var task = new TaskExecution(definition);
        task.start();
        task.complete("legacy");
        var response = TaskExecutionResponse.from(task);
        assertEquals(0, response.attemptCount());
        assertEquals(0, response.retryCount());
        assertEquals(0L, response.totalRetryDelayMs());
        assertTrue(response.attempts().isEmpty());
    }

    @Test
    void skippedTaskHasNoDurationOrAttempts() {
        var task = new TaskExecution(definition);
        task.skip();
        var response = TaskExecutionResponse.from(task);
        assertEquals(TaskStatus.SKIPPED, response.status());
        assertEquals(0L, response.durationMs());
        assertTrue(response.attempts().isEmpty());
    }

    @Test
    void terminalFailureKeepsTaskErrorAndClassification() {
        var task = TaskExecution.restore(UUID.randomUUID(), definition, START,
                TaskStatus.FAILED, START, START.plusMillis(10), null, "Rejected",
                List.of(attempt(1, 0, FailureType.NON_RETRYABLE, 0)));
        var response = TaskExecutionResponse.from(task);
        assertEquals("Rejected", response.errorMessage());
        assertEquals(1, response.attemptCount());
        assertEquals(0, response.retryCount());
        assertEquals(FailureType.NON_RETRYABLE, response.attempts().getFirst().failureType());
    }

    @Test
    void historyIsImmutable() {
        var response = recovered();
        assertThrows(UnsupportedOperationException.class, () -> response.attempts().clear());
    }

    @Test
    void pendingSnapshotIsIndependentOfLaterTransitions() {
        var task = new TaskExecution(definition);
        var pending = TaskExecutionResponse.from(task);
        task.start();
        task.complete("done");
        assertEquals(TaskStatus.PENDING, pending.status());
        assertNull(pending.result());
        assertEquals(0L, pending.durationMs());
        assertEquals(TaskStatus.COMPLETED, TaskExecutionResponse.from(task).status());
    }
}
