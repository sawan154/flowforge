package io.flowforge.core.concurrency;

import io.flowforge.core.exception
        .ConcurrencyLimitExceededException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(30)
class BoundedTaskRunnerTest {

    @Test
    void shouldRejectZeroConcurrency() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new BoundedTaskRunner(0)
        );
    }

    @Test
    void shouldRejectNegativeConcurrency() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new BoundedTaskRunner(-1)
        );
    }

    @Test
    void shouldInitializeCorrectly() {

        try (var runner = new BoundedTaskRunner(5)) {

            assertEquals(5, runner.getMaxConcurrency());
            assertEquals(5, runner.getAvailablePermits());
            assertEquals(0, runner.getActiveTaskCount());
            assertEquals(0, runner.getPeakConcurrency());
        }
    }

    @Test
    void shouldExecuteTaskSuccessfully()
            throws Exception {

        try (var runner = new BoundedTaskRunner(3)) {

            Future<Integer> result =
                    runner.submit(() -> 42);

            assertEquals(
                    42,
                    result.get(5, TimeUnit.SECONDS)
            );
        }
    }

    @Test
    void shouldUseVirtualThreads()
            throws Exception {

        try (var runner = new BoundedTaskRunner(2)) {

            Future<Boolean> result =
                    runner.submit(
                            () -> Thread.currentThread()
                                    .isVirtual()
                    );

            assertTrue(
                    result.get(5, TimeUnit.SECONDS)
            );
        }
    }

    @Test
    void shouldRespectConcurrencyLimit()
            throws Exception {

        try (var runner = new BoundedTaskRunner(3)) {

            CountDownLatch started =
                    new CountDownLatch(3);

            CountDownLatch release =
                    new CountDownLatch(1);

            List<Future<Boolean>> futures =
                    new ArrayList<>();

            try {

                for (int i = 0; i < 3; i++) {

                    futures.add(runner.submit(() -> {

                        started.countDown();

                        return release.await(
                                10,
                                TimeUnit.SECONDS
                        );
                    }));
                }

                assertTrue(
                        started.await(
                                5,
                                TimeUnit.SECONDS
                        )
                );

                assertEquals(
                        3,
                        runner.getActiveTaskCount()
                );

                assertEquals(
                        0,
                        runner.getAvailablePermits()
                );

                assertEquals(
                        3,
                        runner.getPeakConcurrency()
                );

            } finally {

                release.countDown();
            }

            for (Future<Boolean> future : futures) {

                assertTrue(
                        future.get(5, TimeUnit.SECONDS)
                );
            }
        }
    }

    @Test
    void shouldRejectSubmissionWhenCapacityIsFull()
            throws Exception {

        try (var runner = new BoundedTaskRunner(1)) {

            CountDownLatch started =
                    new CountDownLatch(1);

            CountDownLatch release =
                    new CountDownLatch(1);

            try {

                runner.submit(() -> {

                    started.countDown();

                    release.await(
                            10,
                            TimeUnit.SECONDS
                    );

                    return 1;
                });

                assertTrue(
                        started.await(
                                5,
                                TimeUnit.SECONDS
                        )
                );

                assertThrows(
                        ConcurrencyLimitExceededException.class,
                        () -> runner.submit(
                                () -> 2,
                                Duration.ofMillis(100)
                        )
                );

            } finally {

                release.countDown();
            }
        }
    }

    @Test
    void shouldSupportImmediateRejection()
            throws Exception {

        try (var runner = new BoundedTaskRunner(1)) {

            CountDownLatch release =
                    new CountDownLatch(1);

            try {

                runner.submit(() -> {

                    release.await(
                            10,
                            TimeUnit.SECONDS
                    );

                    return 1;
                });

                assertThrows(
                        ConcurrencyLimitExceededException.class,
                        () -> runner.submit(
                                () -> 2,
                                Duration.ZERO
                        )
                );

            } finally {

                release.countDown();
            }
        }
    }

    @Test
    void shouldReleasePermitAfterSuccess()
            throws Exception {

        try (var runner = new BoundedTaskRunner(1)) {

            Future<Integer> first =
                    runner.submit(() -> 10);

            assertEquals(
                    10,
                    first.get(5, TimeUnit.SECONDS)
            );

            Future<Integer> second =
                    runner.submit(
                            () -> 20,
                            Duration.ofSeconds(5)
                    );

            assertEquals(
                    20,
                    second.get(5, TimeUnit.SECONDS)
            );
        }
    }

    @Test
    void shouldReleasePermitAfterFailure()
            throws Exception {

        try (var runner = new BoundedTaskRunner(1)) {

            Future<Integer> failure =
                    runner.submit(() -> {

                        throw new RuntimeException(
                                "Simulated failure"
                        );
                    });

            assertThrows(
                    ExecutionException.class,
                    () -> failure.get(
                            5,
                            TimeUnit.SECONDS
                    )
            );

            Future<Integer> success =
                    runner.submit(
                            () -> 42,
                            Duration.ofSeconds(5)
                    );

            assertEquals(
                    42,
                    success.get(5, TimeUnit.SECONDS)
            );
        }
    }

    @Test
    void shouldReleasePermitAfterCancellation()
            throws Exception {

        try (var runner = new BoundedTaskRunner(1)) {

            CountDownLatch started =
                    new CountDownLatch(1);

            Future<Integer> task = runner.submit(() -> {

                started.countDown();

                Thread.sleep(10_000);

                return 10;
            });

            assertTrue(
                    started.await(5, TimeUnit.SECONDS)
            );

            assertTrue(task.cancel(true));

            Future<Integer> next =
                    runner.submit(
                            () -> 100,
                            Duration.ofSeconds(5)
                    );

            assertEquals(
                    100,
                    next.get(5, TimeUnit.SECONDS)
            );
        }
    }

    @Test
    void shouldRejectNegativeTimeout() {

        try (var runner = new BoundedTaskRunner(2)) {

            assertThrows(
                    IllegalArgumentException.class,
                    () -> runner.submit(
                            () -> 1,
                            Duration.ofSeconds(-1)
                    )
            );
        }
    }

    @Test
    void shouldRejectNullTask() {

        try (var runner = new BoundedTaskRunner(2)) {

            assertThrows(
                    NullPointerException.class,
                    () -> runner.submit(null)
            );
        }
    }

    @Test
    void shouldRejectSubmissionAfterShutdown() {

        BoundedTaskRunner runner =
                new BoundedTaskRunner(2);

        runner.close();

        assertTrue(runner.isShutdown());

        assertThrows(
                RejectedExecutionException.class,
                () -> runner.submit(() -> 1)
        );
    }

    @Test
    void shouldProcessOneThousandTasksWithinLimit()
            throws Exception {

        int concurrencyLimit = 10;

        AtomicInteger completed =
                new AtomicInteger();

        AtomicInteger active =
                new AtomicInteger();

        AtomicInteger observedPeak =
                new AtomicInteger();

        try (var runner =
                     new BoundedTaskRunner(concurrencyLimit)) {

            List<Future<Integer>> futures =
                    new ArrayList<>();

            for (int i = 0; i < 1000; i++) {

                futures.add(runner.submit(() -> {

                    int current =
                            active.incrementAndGet();

                    observedPeak.accumulateAndGet(
                            current,
                            Math::max
                    );

                    try {

                        Thread.sleep(2);

                        return completed.incrementAndGet();

                    } finally {

                        active.decrementAndGet();
                    }
                }));
            }

            for (Future<Integer> future : futures) {

                future.get(10, TimeUnit.SECONDS);
            }

            assertEquals(1000, completed.get());

            assertEquals(0, active.get());

            assertTrue(
                    observedPeak.get() <= concurrencyLimit
            );

            assertTrue(
                    runner.getPeakConcurrency()
                            <= concurrencyLimit
            );

            assertEquals(
                    0,
                    runner.getActiveTaskCount()
            );
        }
    }
}