package io.flowforge.core.retry;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class AttemptRecorderTest {

    private final AttemptRecorder recorder =
            new AttemptRecorder();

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

    @Test
    void shouldStartEmpty() {

        assertTrue(recorder.isEmpty());

        assertEquals(0, recorder.size());

        assertEquals(0, recorder.retryCount());

        assertEquals(0, recorder.totalRetryDelayMs());
    }

    @Test
    void shouldRecordSuccessfulAttempt() {

        recorder.record(success(1));

        assertEquals(1, recorder.size());

        assertTrue(
                recorder.snapshot()
                        .getFirst()
                        .successful()
        );
    }

    @Test
    void shouldRecordMultipleAttempts() {

        recorder.record(failure(1, 1000));

        recorder.record(failure(2, 2000));

        recorder.record(success(3));

        assertEquals(3, recorder.size());

        assertEquals(2, recorder.retryCount());

        assertEquals(
                3000,
                recorder.totalRetryDelayMs()
        );
    }

    @Test
    void shouldRejectNullAttempt() {

        assertThrows(
                NullPointerException.class,
                () -> recorder.record(null)
        );
    }

    @Test
    void shouldRejectMissingAttemptNumber() {

        assertThrows(
                IllegalArgumentException.class,
                () -> recorder.record(success(2))
        );
    }

    @Test
    void shouldRejectDuplicateAttemptNumber() {

        recorder.record(failure(1, 1000));

        assertThrows(
                IllegalArgumentException.class,
                () -> recorder.record(failure(1, 1000))
        );
    }

    @Test
    void shouldRejectAttemptAfterSuccess() {

        recorder.record(success(1));

        assertThrows(
                IllegalStateException.class,
                () -> recorder.record(success(2))
        );
    }

    @Test
    void shouldRejectAttemptAfterPermanentFailure() {

        Instant now = Instant.now();

        recorder.record(
                new RetryAttempt(
                        1,
                        now,
                        now,
                        false,
                        FailureType.NON_RETRYABLE,
                        "Permanent failure",
                        0
                )
        );

        assertThrows(
                IllegalStateException.class,
                () -> recorder.record(success(2))
        );
    }

    @Test
    void shouldReturnImmutableSnapshot() {

        recorder.record(success(1));

        assertThrows(
                UnsupportedOperationException.class,
                () -> recorder.snapshot().clear()
        );
    }

    @Test
    void shouldPreservePreviousSnapshots() {

        recorder.record(failure(1, 1000));

        var previous = recorder.snapshot();

        recorder.record(success(2));

        assertEquals(1, previous.size());

        assertEquals(2, recorder.size());
    }
}