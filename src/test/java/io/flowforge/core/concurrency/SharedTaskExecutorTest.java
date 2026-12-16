package io.flowforge.core.concurrency;

import io.flowforge.config.SchedulerProperties;
import io.flowforge.core.engine.ParallelDagScheduler;
import io.flowforge.core.executor.TaskExecutor;
import io.flowforge.core.executor.TaskExecutorRegistry;
import io.flowforge.core.graph.WorkflowValidator;
import io.flowforge.core.model.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(30)
class SharedTaskExecutorTest {

    private SchedulerProperties properties() {

        return new SchedulerProperties(
                4,
                2,
                Duration.ofSeconds(2),
                Duration.ofSeconds(2)
        );
    }

    @Test
    void shouldInitializeSharedExecutor() {

        try (var executor =
                     new SharedTaskExecutor(properties())) {

            assertEquals(4, executor.getMaxConcurrency());
            assertEquals(4, executor.getAvailablePermits());
            assertEquals(0, executor.getActiveTaskCount());
            assertFalse(executor.isShutdown());
        }
    }

    @Test
    void shouldRejectInvalidGlobalConcurrency() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new SchedulerProperties(
                        0,
                        1,
                        Duration.ofSeconds(5),
                        Duration.ofSeconds(2)
                )
        );
    }

    @Test
    void shouldRejectInvalidWorkflowConcurrency() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new SchedulerProperties(
                        2,
                        5,
                        Duration.ofSeconds(5),
                        Duration.ofSeconds(2)
                )
        );
    }

    @Test
    void shouldRejectInvalidShutdownTimeout() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new SchedulerProperties(
                        4,
                        2,
                        Duration.ZERO,
                        Duration.ofSeconds(2)
                )
        );
    }

    @Test
    void shouldExecuteSharedTask() throws Exception {

        try (var executor =
                     new SharedTaskExecutor(properties())) {

            Future<Integer> result =
                    executor.submit(() -> 42);

            assertEquals(
                    42,
                    result.get(5, TimeUnit.SECONDS)
            );
        }
    }

    @Test
    void shouldExecuteUsingVirtualThreads()
            throws Exception {

        try (var executor =
                     new SharedTaskExecutor(properties())) {

            Future<Boolean> result =
                    executor.submit(
                            () -> Thread.currentThread()
                                    .isVirtual()
                    );

            assertTrue(
                    result.get(5, TimeUnit.SECONDS)
            );
        }
    }

    @Test
    void shouldShutdownGracefully() {

        SharedTaskExecutor executor =
                new SharedTaskExecutor(properties());

        assertTrue(executor.shutdownGracefully());

        assertTrue(executor.isShutdown());
        assertTrue(executor.isTerminated());
    }

    @Test
    void shouldAllowRepeatedShutdown() {

        SharedTaskExecutor executor =
                new SharedTaskExecutor(properties());

        assertTrue(executor.shutdownGracefully());
        assertTrue(executor.shutdownGracefully());

        executor.close();

        assertTrue(executor.isTerminated());
    }

    @Test
    void shouldRejectNewTasksAfterShutdown() {

        SharedTaskExecutor executor =
                new SharedTaskExecutor(properties());

        executor.close();

        assertThrows(
                RejectedExecutionException.class,
                () -> executor.submit(() -> 42)
        );
    }

    @Test
    void shouldCompleteRunningTasksDuringShutdown()
            throws Exception {

        SharedTaskExecutor executor =
                new SharedTaskExecutor(properties());

        try {

            Future<Integer> future =
                    executor.submit(() -> {

                        Thread.sleep(100);

                        return 100;
                    });

            assertTrue(executor.shutdownGracefully());

            assertEquals(
                    100,
                    future.get(5, TimeUnit.SECONDS)
            );

        } finally {

            executor.close();
        }
    }

    @Test
    void shouldInterruptLongRunningTasks()
            throws Exception {

        SchedulerProperties properties =
                new SchedulerProperties(
                        4,
                        2,
                        Duration.ofMillis(100),
                        Duration.ofSeconds(3)
                );

        SharedTaskExecutor executor =
                new SharedTaskExecutor(properties);

        CountDownLatch started =
                new CountDownLatch(1);

        CountDownLatch interrupted =
                new CountDownLatch(1);

        try {

            executor.submit(() -> {

                started.countDown();

                try {

                    Thread.sleep(10_000);

                } catch (InterruptedException exception) {

                    interrupted.countDown();

                    Thread.currentThread().interrupt();
                }

                return null;
            });

            assertTrue(
                    started.await(5, TimeUnit.SECONDS)
            );

            assertTrue(executor.shutdownGracefully());

            assertTrue(
                    interrupted.await(5, TimeUnit.SECONDS)
            );

            assertTrue(executor.isTerminated());

        } finally {

            executor.close();
        }
    }

    @Test
    void shouldEnforceGlobalConcurrencyAcrossWorkflows()
            throws Exception {

        SchedulerProperties properties =
                properties();

        AtomicInteger active =
                new AtomicInteger();

        AtomicInteger peak =
                new AtomicInteger();

        AtomicInteger completed =
                new AtomicInteger();

        TaskExecutor taskExecutor = new TaskExecutor() {

            @Override
            public String getType() {
                return "TEST";
            }

            @Override
            public Object execute(TaskDefinition task)
                    throws Exception {

                int current =
                        active.incrementAndGet();

                peak.accumulateAndGet(
                        current,
                        Math::max
                );

                try {

                    Thread.sleep(20);

                    completed.incrementAndGet();

                    return "Success";

                } finally {

                    active.decrementAndGet();
                }
            }
        };

        try (var shared =
                     new SharedTaskExecutor(properties);

             var coordinators =
                     Executors.newVirtualThreadPerTaskExecutor()) {

            var scheduler = new ParallelDagScheduler(
                    new TaskExecutorRegistry(
                            List.of(taskExecutor)
                    ),
                    shared,
                    properties,
                    new WorkflowValidator()
            );

            List<Future<WorkflowExecution>> futures =
                    new ArrayList<>();

            for (int i = 0; i < 10; i++) {

                int workflowNumber = i;

                futures.add(coordinators.submit(() -> {

                    List<TaskDefinition> tasks =
                            new ArrayList<>();

                    for (int j = 0; j < 10; j++) {

                        tasks.add(new TaskDefinition(
                                "T" + j,
                                "Task " + j,
                                "TEST"
                        ));
                    }

                    WorkflowDefinition workflow =
                            new WorkflowDefinition(
                                    "W" + workflowNumber,
                                    "Concurrent Workflow",
                                    tasks
                            );

                    return scheduler.execute(workflow);
                }));
            }

            for (Future<WorkflowExecution> future :
                    futures) {

                WorkflowExecution execution =
                        future.get(
                                15,
                                TimeUnit.SECONDS
                        );

                assertEquals(
                        WorkflowStatus.COMPLETED,
                        execution.getStatus()
                );
            }

            assertEquals(100, completed.get());
            assertEquals(0, active.get());

            assertTrue(
                    peak.get()
                            <= properties.globalConcurrency()
            );

            assertTrue(
                    shared.getPeakConcurrency()
                            <= properties.globalConcurrency()
            );

            assertFalse(shared.isShutdown());
        }
    }
}