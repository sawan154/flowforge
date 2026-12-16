package io.flowforge.core.concurrency;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(30)
class VirtualThreadTaskRunnerTest {

    @Test
    void shouldExecuteCallable() throws Exception {

        try (var runner = new VirtualThreadTaskRunner()) {

            Future<Integer> future =
                    runner.submit(() -> 42);

            assertEquals(
                    42,
                    future.get(5, TimeUnit.SECONDS)
            );
        }
    }

    @Test
    void shouldExecuteRunnable() throws Exception {

        try (var runner = new VirtualThreadTaskRunner()) {

            AtomicBoolean executed =
                    new AtomicBoolean(false);

            Future<?> future = runner.submit(() -> {
                executed.set(true);
            });

            future.get(5, TimeUnit.SECONDS);

            assertTrue(executed.get());
        }
    }

    @Test
    void shouldUseVirtualThreads() throws Exception {

        try (var runner = new VirtualThreadTaskRunner()) {

            Future<Boolean> future = runner.submit(
                    () -> Thread.currentThread().isVirtual()
            );

            assertTrue(
                    future.get(5, TimeUnit.SECONDS)
            );
        }
    }

    @Test
    void shouldAssignWorkerNames() throws Exception {

        try (var runner = new VirtualThreadTaskRunner()) {

            Future<String> future = runner.submit(
                    () -> Thread.currentThread().getName()
            );

            assertTrue(
                    future.get(5, TimeUnit.SECONDS)
                            .startsWith("flowforge-worker-")
            );
        }
    }

    @Test
    void shouldExecuteTasksConcurrently() throws Exception {

        try (var runner = new VirtualThreadTaskRunner()) {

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
    void shouldExecuteAsyncTask() throws Exception {

        try (var runner = new VirtualThreadTaskRunner()) {

            CompletableFuture<String> future =
                    runner.submitAsync(() -> "Success");

            assertEquals(
                    "Success",
                    future.get(5, TimeUnit.SECONDS)
            );
        }
    }

    @Test
    void shouldSupportAsyncChaining() throws Exception {

        try (var runner = new VirtualThreadTaskRunner()) {

            CompletableFuture<Integer> future =
                    runner.submitAsync(() -> 10)
                            .thenApply(value -> value * 2)
                            .thenApply(value -> value + 5);

            assertEquals(
                    25,
                    future.get(5, TimeUnit.SECONDS)
            );
        }
    }

    @Test
    void shouldPropagateExecutionFailure() {

        try (var runner = new VirtualThreadTaskRunner()) {

            Future<String> future =
                    runner.submit((Callable<String>) () -> {

                        throw new IllegalStateException(
                                "Simulated failure"
                        );
                    });

            ExecutionException exception =
                    assertThrows(
                            ExecutionException.class,
                            () -> future.get(
                                    5,
                                    TimeUnit.SECONDS
                            )
                    );

            assertInstanceOf(
                    IllegalStateException.class,
                    exception.getCause()
            );
        }
    }

    @Test
    void shouldPropagateAsyncFailure() {

        try (var runner = new VirtualThreadTaskRunner()) {

            CompletableFuture<String> future =
                    runner.submitAsync(() -> {

                        throw new RuntimeException(
                                "Async failure"
                        );
                    });

            CompletionException exception =
                    assertThrows(
                            CompletionException.class,
                            future::join
                    );

            assertEquals(
                    "Async failure",
                    exception.getCause().getMessage()
            );
        }
    }

    @Test
    void shouldRejectTasksAfterShutdown() {

        try (var runner = new VirtualThreadTaskRunner()) {

            runner.shutdown();

            assertTrue(runner.isShutdown());

            assertThrows(
                    RejectedExecutionException.class,
                    () -> runner.submit(() -> 42)
            );
        }
    }

    @Test
    void shouldTerminateAfterClosing() {

        VirtualThreadTaskRunner runner =
                new VirtualThreadTaskRunner();

        runner.close();

        assertTrue(runner.isShutdown());
        assertTrue(runner.isTerminated());
    }

    @Test
    void shouldHandleOneThousandTasks()
            throws Exception {

        try (var runner = new VirtualThreadTaskRunner()) {

            AtomicInteger counter = new AtomicInteger();

            List<Future<?>> futures =
                    new ArrayList<>();

            for (int i = 0; i < 1000; i++) {

                futures.add(runner.submit(() -> {
                    counter.incrementAndGet();
                }));
            }

            for (Future<?> future : futures) {

                future.get(10, TimeUnit.SECONDS);
            }

            assertEquals(1000, counter.get());
        }
    }

    @Test
    void shouldSupportTaskCancellation()
            throws Exception {

        try (var runner = new VirtualThreadTaskRunner()) {

            CountDownLatch started =
                    new CountDownLatch(1);

            CountDownLatch interrupted =
                    new CountDownLatch(1);

            Future<?> future = runner.submit(() -> {

                started.countDown();

                try {

                    Thread.sleep(10_000);

                } catch (InterruptedException exception) {

                    interrupted.countDown();

                    Thread.currentThread().interrupt();
                }
            });

            assertTrue(
                    started.await(5, TimeUnit.SECONDS)
            );

            assertTrue(future.cancel(true));

            assertTrue(future.isCancelled());

            assertTrue(
                    interrupted.await(5, TimeUnit.SECONDS)
            );
        }
    }

    @Test
    void shouldRejectNullCallable() {

        try (var runner = new VirtualThreadTaskRunner()) {

            assertThrows(
                    NullPointerException.class,
                    () -> runner.submit(
                            (Callable<Object>) null
                    )
            );
        }
    }

    @Test
    void shouldAwaitTermination() throws Exception {

        try (var runner = new VirtualThreadTaskRunner()) {

            Future<Integer> future =
                    runner.submit(() -> 100);

            runner.shutdown();

            assertEquals(
                    100,
                    future.get(5, TimeUnit.SECONDS)
            );

            assertTrue(
                    runner.awaitTermination(
                            5,
                            TimeUnit.SECONDS
                    )
            );

            assertTrue(runner.isTerminated());
        }
    }
}