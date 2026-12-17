package io.flowforge.core.resilience;

import io.flowforge.core.exception.NonRetryableTaskException;
import io.flowforge.core.exception.RetryableTaskException;
import io.flowforge.core.exception.RetryExhaustedException;
import io.flowforge.core.exception.TaskTimeoutException;

import io.flowforge.core.retry.ExceptionClassifier;
import io.flowforge.core.retry.FailureType;
import io.flowforge.core.retry.JitterStrategy;
import io.flowforge.core.retry.RetryDelayCalculator;
import io.flowforge.core.retry.RetryExecutor;
import io.flowforge.core.retry.RetryPolicy;

import io.flowforge.core.timeout.TimeoutExecutor;
import io.flowforge.core.timeout.TimeoutPolicy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ResilientTaskExecutorTest {

    private ResilientTaskExecutor executor;

    private ResiliencePolicy policy;

    private List<Long> delays;

    @BeforeEach
    void setUp() {

        delays = new ArrayList<>();

        var retryExecutor = new RetryExecutor(
                new ExceptionClassifier(),
                new RetryDelayCalculator(),
                delay -> delays.add(delay)
        );

        var timeoutExecutor =
                new TimeoutExecutor(16);

        executor = new ResilientTaskExecutor(
                retryExecutor,
                timeoutExecutor
        );

        policy = new ResiliencePolicy(
                new RetryPolicy(
                        4,
                        1000,
                        2.0,
                        10000
                ),
                TimeoutPolicy.ofSeconds(5),
                JitterStrategy.NONE
        );
    }

    @Test
    void shouldExecuteSuccessfully()
            throws Exception {

        var result = executor.execute(
                () -> "SUCCESS",
                policy
        );

        assertEquals("SUCCESS", result.result());

        assertEquals(1, result.totalAttempts());

        assertFalse(result.wasRetried());

        assertTrue(delays.isEmpty());
    }

    @Test
    void shouldRecoverAfterTwoFailures()
            throws Exception {

        var counter = new AtomicInteger();

        var result = executor.execute(
                () -> {

                    if (counter.incrementAndGet() < 3) {

                        throw new RetryableTaskException(
                                "Temporary failure"
                        );
                    }

                    return "RECOVERED";
                },
                policy
        );

        assertEquals("RECOVERED", result.result());

        assertEquals(3, result.totalAttempts());

        assertEquals(2, result.retryCount());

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
    void shouldExhaustRetries() {

        var counter = new AtomicInteger();

        var failure = assertThrows(
                RetryExhaustedException.class,
                () -> executor.execute(
                        () -> {

                            counter.incrementAndGet();

                            throw new RetryableTaskException(
                                    "Unavailable"
                            );
                        },
                        policy
                )
        );

        assertEquals(4, counter.get());

        assertEquals(
                4,
                failure.getTotalAttempts()
        );

        assertEquals(
                List.of(1000L, 2000L, 4000L),
                delays
        );
    }

    @Test
    void shouldStopOnPermanentFailure() {

        var counter = new AtomicInteger();

        assertThrows(
                NonRetryableTaskException.class,
                () -> executor.execute(
                        () -> {

                            counter.incrementAndGet();

                            throw new NonRetryableTaskException(
                                    "Invalid input"
                            );
                        },
                        policy
                )
        );

        assertEquals(1, counter.get());

        assertTrue(delays.isEmpty());
    }

    @Test
    void shouldStopOnTimeoutWithoutRetrying() {

        var counter = new AtomicInteger();

        var timeoutPolicy = new ResiliencePolicy(
                RetryPolicy.defaultPolicy(),
                TimeoutPolicy.ofMillis(300),
                JitterStrategy.NONE
        );

        var failure = assertThrows(
                TaskTimeoutException.class,
                () -> executor.execute(
                        () -> {

                            counter.incrementAndGet();

                            Thread.sleep(10000);

                            return "LATE";
                        },
                        timeoutPolicy
                )
        );

        assertEquals(300, failure.getTimeoutMs());

        assertEquals(1, counter.get());

        assertTrue(delays.isEmpty());
    }

    @Test
    void shouldTimeoutAfterRetryableFailure() {

        var counter = new AtomicInteger();

        var timeoutPolicy = new ResiliencePolicy(
                RetryPolicy.defaultPolicy(),
                TimeoutPolicy.ofMillis(500),
                JitterStrategy.NONE
        );

        assertThrows(
                TaskTimeoutException.class,
                () -> executor.execute(
                        () -> {

                            if (counter.incrementAndGet() == 1) {

                                throw new RetryableTaskException(
                                        "Temporary failure"
                                );
                            }

                            Thread.sleep(10000);

                            return "LATE";
                        },
                        timeoutPolicy
                )
        );

        assertEquals(2, counter.get());

        assertEquals(
                List.of(1000L),
                delays
        );
    }

    @Test
    void shouldExecuteWithDisabledResilience()
            throws Exception {

        Thread caller = Thread.currentThread();

        var result = executor.execute(
                Thread::currentThread,
                ResiliencePolicy.disabled()
        );

        assertSame(caller, result.result());

        assertEquals(1, result.totalAttempts());

        assertTrue(delays.isEmpty());
    }

    @Test
    void shouldPreserveOriginalFailureWhenDisabled() {

        var original = new RetryableTaskException(
                "Failure"
        );

        var actual = assertThrows(
                RetryableTaskException.class,
                () -> executor.execute(
                        () -> {

                            throw original;
                        },
                        ResiliencePolicy.disabled()
                )
        );

        assertSame(original, actual);

        assertTrue(delays.isEmpty());
    }

    @Test
    void shouldSupportRetryWithoutTimeout()
            throws Exception {

        var retryOnly = new ResiliencePolicy(
                RetryPolicy.defaultPolicy(),
                TimeoutPolicy.disabled(),
                JitterStrategy.NONE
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
                retryOnly
        );

        assertEquals(2, result.totalAttempts());

        assertEquals("SUCCESS", result.result());

        assertEquals(
                List.of(1000L),
                delays
        );
    }

    @Test
    void shouldSupportTimeoutWithoutRetries() {

        var timeoutOnly = new ResiliencePolicy(
                RetryPolicy.noRetries(),
                TimeoutPolicy.ofMillis(300),
                JitterStrategy.NONE
        );

        assertThrows(
                TaskTimeoutException.class,
                () -> executor.execute(
                        () -> {

                            Thread.sleep(10000);

                            return "LATE";
                        },
                        timeoutOnly
                )
        );

        assertTrue(delays.isEmpty());
    }

    @Test
    void shouldRecordSuccessfulAttemptHistory()
            throws Exception {

        var counter = new AtomicInteger();

        var result = executor.execute(
                () -> {

                    if (counter.incrementAndGet() == 1) {

                        throw new RetryableTaskException(
                                "Temporary outage"
                        );
                    }

                    return "DONE";
                },
                policy
        );

        var first = result.attempts().getFirst();

        var last = result.attempts().getLast();

        assertFalse(first.successful());

        assertEquals(
                FailureType.RETRYABLE,
                first.failureType()
        );

        assertEquals(
                "Temporary outage",
                first.errorMessage()
        );

        assertTrue(last.successful());

        assertEquals(2, last.attemptNumber());

        assertEquals(0, last.retryDelayMs());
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
                        policy
                )
        );

        assertEquals(1, counter.get());

        assertTrue(delays.isEmpty());
    }

    @Test
    void shouldPreserveInterruptedStatus() {

        try {

            assertThrows(
                    InterruptedException.class,
                    () -> executor.execute(
                            () -> {

                                throw new InterruptedException();
                            },
                            policy
                    )
            );

            assertTrue(
                    Thread.currentThread().isInterrupted()
            );

        } finally {

            Thread.interrupted();
        }
    }

    @Test
    void shouldRejectPreInterruptedCaller() {

        var counter = new AtomicInteger();

        Thread.currentThread().interrupt();

        try {

            assertThrows(
                    InterruptedException.class,
                    () -> executor.execute(
                            counter::incrementAndGet,
                            policy
                    )
            );

            assertEquals(0, counter.get());

        } finally {

            Thread.interrupted();
        }
    }

    @Test
    void shouldSupportNullResult()
            throws Exception {

        var result = executor.execute(
                () -> null,
                policy
        );

        assertNull(result.result());

        assertEquals(1, result.totalAttempts());
    }

    @Test
    void shouldSupportFullJitter()
            throws Exception {

        var jitterPolicy = new ResiliencePolicy(
                RetryPolicy.defaultPolicy(),
                TimeoutPolicy.ofSeconds(5),
                JitterStrategy.FULL
        );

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
                jitterPolicy
        );

        long delay = result.attempts()
                .getFirst()
                .retryDelayMs();

        assertTrue(delay >= 0);

        assertTrue(delay <= 1000);

        assertEquals(2, result.totalAttempts());
    }

    @Test
    void shouldSupportEqualJitter()
            throws Exception {

        var jitterPolicy = new ResiliencePolicy(
                RetryPolicy.defaultPolicy(),
                TimeoutPolicy.ofSeconds(5),
                JitterStrategy.EQUAL
        );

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
                jitterPolicy
        );

        long delay = result.attempts()
                .getFirst()
                .retryDelayMs();

        assertTrue(delay >= 500);

        assertTrue(delay <= 1000);
    }

    @Test
    void shouldRejectNullOperation() {

        assertThrows(
                NullPointerException.class,
                () -> executor.execute(null, policy)
        );
    }

    @Test
    void shouldRejectNullPolicy() {

        assertThrows(
                NullPointerException.class,
                () -> executor.execute(
                        () -> "SUCCESS",
                        null
                )
        );
    }

    @Test
    void shouldRejectNullRetryExecutor() {

        assertThrows(
                NullPointerException.class,
                () -> new ResilientTaskExecutor(
                        null,
                        new TimeoutExecutor(4)
                )
        );
    }

    @Test
    void shouldRejectNullTimeoutExecutor() {

        assertThrows(
                NullPointerException.class,
                () -> new ResilientTaskExecutor(
                        new RetryExecutor(),
                        null
                )
        );
    }
}