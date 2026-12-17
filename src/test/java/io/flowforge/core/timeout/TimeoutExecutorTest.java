package io.flowforge.core.timeout;

import io.flowforge.core.exception.TaskTimeoutException;
import io.flowforge.core.exception.RetryableTaskException;

import io.flowforge.core.retry.ExceptionClassifier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class TimeoutExecutorTest {

    private TimeoutExecutor executor;

    @BeforeEach
    void setUp() {

        executor = new TimeoutExecutor(4);
    }

    @Test
    void shouldExecuteSuccessfulTask()
            throws Exception {

        String result = executor.execute(
                () -> "SUCCESS",
                TimeoutPolicy.ofSeconds(5)
        );

        assertEquals("SUCCESS", result);
    }

    @Test
    void shouldExecuteUsingVirtualThread()
            throws Exception {

        boolean virtual = executor.execute(
                () -> Thread.currentThread().isVirtual(),
                TimeoutPolicy.ofSeconds(5)
        );

        assertTrue(virtual);
    }

    @Test
    void shouldExecuteDirectlyWhenDisabled()
            throws Exception {

        Thread caller = Thread.currentThread();

        Thread actual = executor.execute(
                Thread::currentThread,
                TimeoutPolicy.disabled()
        );

        assertSame(caller, actual);
    }

    @Test
    void shouldTimeoutLongRunningTask() {

        var exception = assertThrows(
                TaskTimeoutException.class,
                () -> executor.execute(
                        () -> {

                            Thread.sleep(10000);

                            return "TOO LATE";
                        },
                        TimeoutPolicy.ofMillis(200)
                )
        );

        assertEquals(200, exception.getTimeoutMs());

        assertNotNull(exception.getCause());
    }

    @Test
    void shouldInterruptTimedOutTask()
            throws Exception {

        var interrupted = new CountDownLatch(1);

        assertThrows(
                TaskTimeoutException.class,
                () -> executor.execute(
                        () -> {

                            try {

                                Thread.sleep(10000);

                            } catch (InterruptedException failure) {

                                interrupted.countDown();

                                throw failure;
                            }

                            return "DONE";
                        },
                        TimeoutPolicy.ofMillis(500)
                )
        );

        assertTrue(
                interrupted.await(
                        3,
                        TimeUnit.SECONDS
                )
        );
    }

    @Test
    void shouldPropagateOriginalException() {

        var original = new IllegalStateException(
                "Task failed"
        );

        var actual = assertThrows(
                IllegalStateException.class,
                () -> executor.execute(
                        () -> {

                            throw original;
                        },
                        TimeoutPolicy.ofSeconds(5)
                )
        );

        assertSame(original, actual);
    }

    @Test
    void shouldPreserveRetryableException() {

        var original = new RetryableTaskException(
                "Temporary failure"
        );

        var actual = assertThrows(
                RetryableTaskException.class,
                () -> executor.execute(
                        () -> {

                            throw original;
                        },
                        TimeoutPolicy.ofSeconds(5)
                )
        );

        assertSame(original, actual);
    }

    @Test
    void shouldNotAutomaticallyRetryTimeout() {

        var classifier = new ExceptionClassifier();

        var failure = new TaskTimeoutException(
                1000,
                new java.util.concurrent.TimeoutException()
        );

        assertFalse(
                classifier.isRetryable(failure)
        );
    }

    @Test
    void shouldSupportNullResults()
            throws Exception {

        Object result = executor.execute(
                () -> null,
                TimeoutPolicy.ofSeconds(5)
        );

        assertNull(result);
    }

    @Test
    void shouldRejectNullOperation() {

        assertThrows(
                NullPointerException.class,
                () -> executor.execute(
                        null,
                        TimeoutPolicy.ofSeconds(5)
                )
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
    void shouldRejectInvalidConcurrency() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new TimeoutExecutor(0)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> new TimeoutExecutor(-1)
        );
    }

    @Test
    void shouldExposeInitialCapacity() {

        assertEquals(
                4,
                executor.getMaxConcurrency()
        );

        assertEquals(
                4,
                executor.availablePermits()
        );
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
                            TimeoutPolicy.ofSeconds(5)
                    )
            );

            assertEquals(0, counter.get());

            assertTrue(
                    Thread.currentThread().isInterrupted()
            );

        } finally {

            Thread.interrupted();
        }
    }

    @Test
    void shouldRejectExecutionWhenCapacityExhausted()
            throws Exception {

        var limited = new TimeoutExecutor(1);

        var started = new CountDownLatch(1);

        var release = new CountDownLatch(1);

        var completed = new AtomicBoolean(false);

        Thread worker = Thread.startVirtualThread(
                () -> {

                    try {

                        limited.execute(
                                () -> {

                                    started.countDown();

                                    release.await();

                                    return "DONE";
                                },
                                TimeoutPolicy.ofSeconds(10)
                        );

                        completed.set(true);

                    } catch (Exception exception) {

                        throw new RuntimeException(exception);
                    }
                }
        );

        try {

            assertTrue(
                    started.await(3, TimeUnit.SECONDS)
            );

            assertEquals(0, limited.availablePermits());

            assertThrows(
                    RejectedExecutionException.class,
                    () -> limited.execute(
                            () -> "SECOND",
                            TimeoutPolicy.ofSeconds(5)
                    )
            );

        } finally {

            release.countDown();

            worker.join(5000);
        }

        assertFalse(worker.isAlive());

        assertTrue(completed.get());
    }

    @Test
    void shouldPropagateErrors() {

        assertThrows(
                AssertionError.class,
                () -> executor.execute(
                        () -> {

                            throw new AssertionError(
                                    "Unexpected error"
                            );
                        },
                        TimeoutPolicy.ofSeconds(5)
                )
        );
    }
}