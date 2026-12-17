package io.flowforge.core.resilience;

import io.flowforge.core.exception.*;
import io.flowforge.core.retry.*;
import io.flowforge.core.timeout.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class TerminalFailureHistoryTest {

    private ResilientTaskExecutor executor;

    private AttemptRecorder recorder;

    private ResiliencePolicy policy;

    @BeforeEach
    void setUp() {

        recorder = new AttemptRecorder();

        var retryExecutor = new RetryExecutor(
                new ExceptionClassifier(),
                new RetryDelayCalculator(),
                delay -> {}
        );

        executor = new ResilientTaskExecutor(
                retryExecutor,
                new TimeoutExecutor(16)
        );

        policy = new ResiliencePolicy(
                new RetryPolicy(
                        4,
                        1000,
                        2.0,
                        10000
                ),
                TimeoutPolicy.disabled(),
                JitterStrategy.NONE
        );
    }

    @Test
    void shouldPreservePermanentFailureHistory() {

        var counter = new AtomicInteger();

        assertThrows(
                NonRetryableTaskException.class,
                () -> executor.execute(
                        () -> {

                            if (counter.incrementAndGet() < 3) {

                                throw new RetryableTaskException(
                                        "Temporary failure"
                                );
                            }

                            throw new NonRetryableTaskException(
                                    "Permanent failure"
                            );
                        },
                        policy,
                        recorder
                )
        );

        assertEquals(3, recorder.size());

        assertEquals(2, recorder.retryCount());

        assertEquals(
                3000,
                recorder.totalRetryDelayMs()
        );

        assertEquals(
                FailureType.NON_RETRYABLE,
                recorder.snapshot()
                        .getLast()
                        .failureType()
        );

        assertEquals(
                0,
                recorder.snapshot()
                        .getLast()
                        .retryDelayMs()
        );
    }

    @Test
    void shouldPreserveTimeoutHistory() {

        var counter = new AtomicInteger();

        var timeoutPolicy = new ResiliencePolicy(
                policy.retryPolicy(),
                TimeoutPolicy.ofMillis(500),
                JitterStrategy.NONE
        );

        assertThrows(
                TaskTimeoutException.class,
                () -> executor.execute(
                        () -> {

                            if (counter.incrementAndGet() < 3) {

                                throw new RetryableTaskException(
                                        "Temporary failure"
                                );
                            }

                            Thread.sleep(10000);

                            return "LATE";
                        },
                        timeoutPolicy,
                        recorder
                )
        );

        assertEquals(3, recorder.size());

        assertEquals(
                FailureType.NON_RETRYABLE,
                recorder.snapshot()
                        .getLast()
                        .failureType()
        );

        assertEquals(
                3000,
                recorder.totalRetryDelayMs()
        );
    }

    @Test
    void shouldPreserveExhaustedRetryHistory() {

        var exception = assertThrows(
                RetryExhaustedException.class,
                () -> executor.execute(
                        () -> {

                            throw new RetryableTaskException(
                                    "Always failing"
                            );
                        },
                        policy,
                        recorder
                )
        );

        assertEquals(4, recorder.size());

        assertEquals(
                exception.getAttempts(),
                recorder.snapshot()
        );

        assertEquals(
                7000,
                recorder.totalRetryDelayMs()
        );
    }

    @Test
    void shouldPreserveCancellationHistory() {

        var counter = new AtomicInteger();

        assertThrows(
                CancellationException.class,
                () -> executor.execute(
                        () -> {

                            if (counter.incrementAndGet() == 1) {

                                throw new RetryableTaskException(
                                        "Temporary failure"
                                );
                            }

                            throw new CancellationException();
                        },
                        policy,
                        recorder
                )
        );

        assertEquals(2, recorder.size());

        assertEquals(
                FailureType.CANCELLED,
                recorder.snapshot()
                        .getLast()
                        .failureType()
        );
    }

    @Test
    void shouldPreserveInterruptedAttemptHistory() {

        try {

            assertThrows(
                    InterruptedException.class,
                    () -> executor.execute(
                            () -> {

                                throw new InterruptedException();
                            },
                            policy,
                            recorder
                    )
            );

            assertTrue(
                    Thread.currentThread().isInterrupted()
            );

            assertEquals(1, recorder.size());

            assertEquals(
                    FailureType.INTERRUPTED,
                    recorder.snapshot()
                            .getLast()
                            .failureType()
            );

        } finally {

            Thread.interrupted();
        }
    }

    @Test
    void shouldPreserveSuccessfulRecoveryHistory()
            throws Exception {

        var counter = new AtomicInteger();

        var result = executor.execute(
                () -> {

                    if (counter.incrementAndGet() == 1) {

                        throw new RetryableTaskException(
                                "Temporary failure"
                        );
                    }

                    return "RECOVERED";
                },
                policy,
                recorder
        );

        assertEquals("RECOVERED", result.result());

        assertEquals(2, recorder.size());

        assertEquals(
                result.attempts(),
                recorder.snapshot()
        );
    }

    @Test
    void shouldRecordFailureWithDisabledResilience() {

        var original = new IllegalStateException(
                "Unexpected failure"
        );

        var actual = assertThrows(
                IllegalStateException.class,
                () -> executor.execute(
                        () -> {

                            throw original;
                        },
                        ResiliencePolicy.disabled(),
                        recorder
                )
        );

        assertSame(original, actual);

        assertEquals(1, recorder.size());

        assertEquals(
                FailureType.NON_RETRYABLE,
                recorder.snapshot()
                        .getFirst()
                        .failureType()
        );
    }

    @Test
    void shouldRecordSuccessWithDisabledResilience()
            throws Exception {

        var result = executor.execute(
                () -> "SUCCESS",
                ResiliencePolicy.disabled(),
                recorder
        );

        assertEquals(1, recorder.size());

        assertEquals(
                result.attempts(),
                recorder.snapshot()
        );
    }

    @Test
    void shouldPreserveOriginalExceptionIdentity() {

        var original =
                new NonRetryableTaskException(
                        "Invalid configuration"
                );

        var actual = assertThrows(
                NonRetryableTaskException.class,
                () -> executor.execute(
                        () -> {

                            throw original;
                        },
                        policy,
                        recorder
                )
        );

        assertSame(original, actual);

        assertEquals(1, recorder.size());
    }

    @Test
    void shouldRejectNullRecorder() {

        assertThrows(
                NullPointerException.class,
                () -> executor.execute(
                        () -> "SUCCESS",
                        policy,
                        null
                )
        );
    }

    @Test
    void shouldRejectReusedRecorder()
            throws Exception {

        executor.execute(
                () -> "FIRST",
                policy,
                recorder
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> executor.execute(
                        () -> "SECOND",
                        policy,
                        recorder
                )
        );

        assertEquals(1, recorder.size());
    }

    @Test
    void shouldKeepSeparateExecutionHistories()
            throws Exception {

        var firstRecorder = new AttemptRecorder();

        var secondRecorder = new AttemptRecorder();

        executor.execute(
                () -> "FIRST",
                policy,
                firstRecorder
        );

        assertThrows(
                NonRetryableTaskException.class,
                () -> executor.execute(
                        () -> {

                            throw new NonRetryableTaskException(
                                    "Failure"
                            );
                        },
                        policy,
                        secondRecorder
                )
        );

        assertTrue(
                firstRecorder.snapshot()
                        .getFirst()
                        .successful()
        );

        assertFalse(
                secondRecorder.snapshot()
                        .getFirst()
                        .successful()
        );
    }
}