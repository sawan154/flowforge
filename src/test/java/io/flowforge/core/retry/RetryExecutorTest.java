package io.flowforge.core.retry;

import io.flowforge.core.exception.NonRetryableTaskException;
import io.flowforge.core.exception.RetryableTaskException;
import io.flowforge.core.exception.RetryExhaustedException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class RetryExecutorTest {

    private RetryExecutor executor;

    private List<Long> delays;

    private RetryPolicy policy;

    @BeforeEach
    void setUp() {

        delays = new ArrayList<>();

        policy = new RetryPolicy(
                4,
                1000,
                2.0,
                10000
        );

        executor = new RetryExecutor(
                new ExceptionClassifier(),
                new RetryDelayCalculator(),
                delay -> delays.add(delay)
        );
    }

    @Test
    void shouldExecuteSuccessfullyOnFirstAttempt()
            throws Exception {

        var result = executor.execute(
                () -> "SUCCESS",
                policy,
                JitterStrategy.NONE
        );

        assertEquals("SUCCESS", result.result());
        assertEquals(1, result.totalAttempts());
        assertEquals(0, result.retryCount());
        assertFalse(result.wasRetried());
        assertTrue(delays.isEmpty());
    }

    @Test
    void shouldSucceedAfterTwoFailures()
            throws Exception {

        var counter = new AtomicInteger();

        var result = executor.execute(
                () -> {

                    if (counter.incrementAndGet() < 3) {

                        throw new RetryableTaskException(
                                "Temporary outage"
                        );
                    }

                    return "RECOVERED";
                },
                policy,
                JitterStrategy.NONE
        );

        assertEquals("RECOVERED", result.result());

        assertEquals(3, result.totalAttempts());

        assertEquals(2, result.retryCount());

        assertTrue(result.wasRetried());

        assertEquals(
                List.of(1000L, 2000L),
                delays
        );

        assertEquals(
                3000,
                result.totalRetryDelayMs()
        );
    }

    @Test
    void shouldExhaustAllAttempts() {

        var counter = new AtomicInteger();

        var failure = assertThrows(
                RetryExhaustedException.class,
                () -> executor.execute(
                        () -> {

                            counter.incrementAndGet();

                            throw new RetryableTaskException(
                                    "Always failing"
                            );
                        },
                        policy,
                        JitterStrategy.NONE
                )
        );

        assertEquals(4, counter.get());

        assertEquals(4, failure.getTotalAttempts());

        assertEquals(
                List.of(1000L, 2000L, 4000L),
                delays
        );

        assertInstanceOf(
                RetryableTaskException.class,
                failure.getCause()
        );
    }

    @Test
    void shouldNotRetryPermanentFailure() {

        var counter = new AtomicInteger();

        assertThrows(
                NonRetryableTaskException.class,
                () -> executor.execute(
                        () -> {

                            counter.incrementAndGet();

                            throw new NonRetryableTaskException(
                                    "Invalid configuration"
                            );
                        },
                        policy,
                        JitterStrategy.NONE
                )
        );

        assertEquals(1, counter.get());

        assertTrue(delays.isEmpty());
    }

    @Test
    void shouldNotRetryUnknownException() {

        var counter = new AtomicInteger();

        assertThrows(
                IllegalStateException.class,
                () -> executor.execute(
                        () -> {

                            counter.incrementAndGet();

                            throw new IllegalStateException(
                                    "Unexpected failure"
                            );
                        },
                        policy,
                        JitterStrategy.NONE
                )
        );

        assertEquals(1, counter.get());

        assertTrue(delays.isEmpty());
    }

    @Test
    void shouldRespectDisabledRetries() {

        var counter = new AtomicInteger();

        var failure = assertThrows(
                RetryExhaustedException.class,
                () -> executor.execute(
                        () -> {

                            counter.incrementAndGet();

                            throw new RetryableTaskException(
                                    "Failure"
                            );
                        },
                        RetryPolicy.noRetries(),
                        JitterStrategy.NONE
                )
        );

        assertEquals(1, counter.get());

        assertEquals(1, failure.getTotalAttempts());

        assertTrue(delays.isEmpty());
    }

    @Test
    void shouldSucceedOnFinalAttempt()
            throws Exception {

        var counter = new AtomicInteger();

        var result = executor.execute(
                () -> {

                    if (counter.incrementAndGet() < 4) {

                        throw new RetryableTaskException(
                                "Temporary failure"
                        );
                    }

                    return 42;
                },
                policy,
                JitterStrategy.NONE
        );

        assertEquals(42, result.result().intValue());

        assertEquals(4, result.totalAttempts());

        assertEquals(3, result.retryCount());

        assertEquals(7000, result.totalRetryDelayMs());
    }

    @Test
    void shouldRecordAttemptHistory()
            throws Exception {

        var counter = new AtomicInteger();

        var result = executor.execute(
                () -> {

                    if (counter.incrementAndGet() == 1) {

                        throw new RetryableTaskException(
                                "Temporary failure"
                        );
                    }

                    return "DONE";
                },
                policy,
                JitterStrategy.NONE
        );

        var first = result.attempts().get(0);

        var second = result.attempts().get(1);

        assertFalse(first.successful());

        assertEquals(
                FailureType.RETRYABLE,
                first.failureType()
        );

        assertEquals(1, first.attemptNumber());

        assertEquals(1000, first.retryDelayMs());

        assertEquals(
                "Temporary failure",
                first.errorMessage()
        );

        assertTrue(second.successful());

        assertEquals(2, second.attemptNumber());

        assertNull(second.failureType());

        assertEquals(0, second.retryDelayMs());
    }

    @Test
    void shouldProtectAttemptHistory()
            throws Exception {

        var result = executor.execute(
                () -> "SUCCESS",
                policy,
                JitterStrategy.NONE
        );

        assertThrows(
                UnsupportedOperationException.class,
                () -> result.attempts().clear()
        );
    }

    @Test
    void shouldProtectExhaustedAttemptHistory() {

        var failure = assertThrows(
                RetryExhaustedException.class,
                () -> executor.execute(
                        () -> {

                            throw new RetryableTaskException(
                                    "Failure"
                            );
                        },
                        policy,
                        JitterStrategy.NONE
                )
        );

        assertThrows(
                UnsupportedOperationException.class,
                () -> failure.getAttempts().clear()
        );

        assertEquals(
                0,
                failure.getAttempts()
                        .getLast()
                        .retryDelayMs()
        );
    }

    @Test
    void shouldStopOnCancellation() {

        var counter = new AtomicInteger();

        assertThrows(
                CancellationException.class,
                () -> executor.execute(
                        () -> {

                            counter.incrementAndGet();

                            throw new CancellationException();
                        },
                        policy,
                        JitterStrategy.NONE
                )
        );

        assertEquals(1, counter.get());

        assertTrue(delays.isEmpty());
    }

    @Test
    void shouldPreserveOperationInterruption() {

        try {

            assertThrows(
                    InterruptedException.class,
                    () -> executor.execute(
                            () -> {

                                throw new InterruptedException();
                            },
                            policy,
                            JitterStrategy.NONE
                    )
            );

            assertTrue(
                    Thread.currentThread().isInterrupted()
            );

            assertTrue(delays.isEmpty());

        } finally {

            Thread.interrupted();
        }
    }

    @Test
    void shouldPreserveSleepInterruption() {

        var interruptedExecutor = new RetryExecutor(
                new ExceptionClassifier(),
                new RetryDelayCalculator(),
                delay -> {

                    throw new InterruptedException();
                }
        );

        var counter = new AtomicInteger();

        try {

            assertThrows(
                    InterruptedException.class,
                    () -> interruptedExecutor.execute(
                            () -> {

                                counter.incrementAndGet();

                                throw new RetryableTaskException(
                                        "Failure"
                                );
                            },
                            policy,
                            JitterStrategy.NONE
                    )
            );

            assertTrue(
                    Thread.currentThread().isInterrupted()
            );

            assertEquals(1, counter.get());

        } finally {

            Thread.interrupted();
        }
    }

    @Test
    void shouldRejectPreInterruptedExecution() {

        var counter = new AtomicInteger();

        Thread.currentThread().interrupt();

        try {

            assertThrows(
                    InterruptedException.class,
                    () -> executor.execute(
                            counter::incrementAndGet,
                            policy,
                            JitterStrategy.NONE
                    )
            );

            assertEquals(0, counter.get());

        } finally {

            Thread.interrupted();
        }
    }

    @Test
    void shouldHandleWrappedRetryableFailure()
            throws Exception {

        var counter = new AtomicInteger();

        var result = executor.execute(
                () -> {

                    if (counter.incrementAndGet() == 1) {

                        throw new CompletionException(
                                new RetryableTaskException(
                                        "Temporary outage"
                                )
                        );
                    }

                    return "SUCCESS";
                },
                policy,
                JitterStrategy.NONE
        );

        assertEquals(2, result.totalAttempts());

        assertEquals("SUCCESS", result.result());
    }

    @Test
    void shouldSupportZeroDelay()
            throws Exception {

        var zeroDelayPolicy = new RetryPolicy(
                3, 0, 2.0, 1000
        );

        var counter = new AtomicInteger();

        var result = executor.execute(
                () -> {

                    if (counter.incrementAndGet() == 1) {

                        throw new RetryableTaskException(
                                "Temporary failure"
                        );
                    }

                    return "SUCCESS";
                },
                zeroDelayPolicy,
                JitterStrategy.NONE
        );

        assertEquals(2, result.totalAttempts());

        assertEquals(0, result.totalRetryDelayMs());

        assertTrue(delays.isEmpty());
    }

    @Test
    void shouldRespectMaximumBackoffDelay() {

        var cappedPolicy = new RetryPolicy(
                5, 1000, 2.0, 2000
        );

        assertThrows(
                RetryExhaustedException.class,
                () -> executor.execute(
                        () -> {

                            throw new RetryableTaskException(
                                    "Failure"
                            );
                        },
                        cappedPolicy,
                        JitterStrategy.NONE
                )
        );

        assertEquals(
                List.of(1000L, 2000L, 2000L, 2000L),
                delays
        );
    }

    @Test
    void shouldSupportNullOperationResult()
            throws Exception {

        var result = executor.execute(
                () -> null,
                policy,
                JitterStrategy.NONE
        );

        assertNull(result.result());

        assertEquals(1, result.totalAttempts());
    }

    @Test
    void shouldRejectNullOperation() {

        assertThrows(
                NullPointerException.class,
                () -> executor.execute(
                        null,
                        policy,
                        JitterStrategy.NONE
                )
        );
    }

    @Test
    void shouldRejectNullPolicy() {

        assertThrows(
                NullPointerException.class,
                () -> executor.execute(
                        () -> "SUCCESS",
                        null,
                        JitterStrategy.NONE
                )
        );
    }

    @Test
    void shouldRejectNullJitterStrategy() {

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
    void shouldPropagateErrorsWithoutRetry() {

        var counter = new AtomicInteger();

        assertThrows(
                AssertionError.class,
                () -> executor.execute(
                        () -> {

                            counter.incrementAndGet();

                            throw new AssertionError(
                                    "Error"
                            );
                        },
                        policy,
                        JitterStrategy.NONE
                )
        );

        assertEquals(1, counter.get());

        assertTrue(delays.isEmpty());
    }
}