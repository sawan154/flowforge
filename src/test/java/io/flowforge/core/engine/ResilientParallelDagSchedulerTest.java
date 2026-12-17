package io.flowforge.core.engine;

import io.flowforge.core.exception.NonRetryableTaskException;
import io.flowforge.core.exception.RetryableTaskException;

import io.flowforge.core.executor.TaskExecutor;
import io.flowforge.core.executor.TaskExecutorRegistry;

import io.flowforge.core.model.*;

import io.flowforge.core.resilience.ResiliencePolicy;

import io.flowforge.core.retry.FailureType;
import io.flowforge.core.retry.JitterStrategy;
import io.flowforge.core.retry.RetryPolicy;

import io.flowforge.core.timeout.TimeoutPolicy;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ResilientParallelDagSchedulerTest {

    @FunctionalInterface
    private interface Operation {

        Object execute(TaskDefinition task)
                throws Exception;
    }

    private ParallelDagScheduler scheduler(
            Operation operation) {

        TaskExecutor executor = new TaskExecutor() {

            @Override
            public String getType() {

                return "TEST";
            }

            @Override
            public Object execute(TaskDefinition task)
                    throws Exception {

                return operation.execute(task);
            }
        };

        var registry = new TaskExecutorRegistry(
                List.of(executor)
        );

        return new ParallelDagScheduler(
                registry,
                4
        );
    }

    private ResiliencePolicy policy() {

        return new ResiliencePolicy(
                new RetryPolicy(
                        4,
                        10,
                        2.0,
                        100
                ),
                TimeoutPolicy.disabled(),
                JitterStrategy.NONE
        );
    }

    private TaskDefinition task(
            String id,
            String... dependencies) {

        return new TaskDefinition(
                id,
                "Task " + id,
                "TEST",
                List.of(dependencies),
                policy()
        );
    }

    private WorkflowDefinition workflow(
            TaskDefinition... tasks) {

        return new WorkflowDefinition(
                "parallel-resilience",
                "Parallel Resilience Test",
                List.of(tasks)
        );
    }

    @Test
    void shouldCompleteIndependentTasks()
            throws Exception {

        var scheduler = scheduler(
                task -> "SUCCESS"
        );

        var execution = scheduler.execute(
                workflow(
                        task("A"),
                        task("B"),
                        task("C"),
                        task("D")
                )
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                execution.getStatus()
        );

        for (var task : execution.getTaskExecutions()) {

            assertEquals(
                    TaskStatus.COMPLETED,
                    task.getStatus()
            );

            assertEquals(1, task.getAttemptCount());

            assertEquals(0, task.getRetryCount());
        }
    }

    @Test
    void shouldRecoverSingleFailingBranch()
            throws Exception {

        var counter = new AtomicInteger();

        var scheduler = scheduler(task -> {

            if (task.id().equals("B")
                    && counter.incrementAndGet() < 3) {

                throw new RetryableTaskException(
                        "Temporary failure"
                );
            }

            return "SUCCESS";
        });

        var execution = scheduler.execute(
                workflow(
                        task("A"),
                        task("B", "A"),
                        task("C", "A"),
                        task("D", "B", "C")
                )
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                execution.getStatus()
        );

        var tasks = execution.getTaskExecutions();

        assertEquals(1, tasks.get(0).getAttemptCount());

        assertEquals(3, tasks.get(1).getAttemptCount());

        assertEquals(1, tasks.get(2).getAttemptCount());

        assertEquals(1, tasks.get(3).getAttemptCount());

        assertEquals(
                30,
                tasks.get(1).getTotalRetryDelayMs()
        );
    }

    @Test
    void shouldExhaustRetriesAndSkipDependents()
            throws Exception {

        var scheduler = scheduler(task -> {

            if (task.id().equals("B")) {

                throw new RetryableTaskException(
                        "Unavailable"
                );
            }

            return "SUCCESS";
        });

        var execution = scheduler.execute(
                workflow(
                        task("A"),
                        task("B", "A"),
                        task("C", "A"),
                        task("D", "B")
                )
        );

        var tasks = execution.getTaskExecutions();

        assertEquals(
                WorkflowStatus.FAILED,
                execution.getStatus()
        );

        assertEquals(
                TaskStatus.FAILED,
                tasks.get(1).getStatus()
        );

        assertEquals(
                TaskStatus.COMPLETED,
                tasks.get(2).getStatus()
        );

        assertEquals(
                TaskStatus.SKIPPED,
                tasks.get(3).getStatus()
        );

        assertEquals(4, tasks.get(1).getAttemptCount());

        assertEquals(0, tasks.get(3).getAttemptCount());
    }

    @Test
    void shouldNotRetryPermanentFailure()
            throws Exception {

        var counter = new AtomicInteger();

        var scheduler = scheduler(task -> {

            counter.incrementAndGet();

            throw new NonRetryableTaskException(
                    "Invalid configuration"
            );
        });

        var execution = scheduler.execute(
                workflow(task("A"))
        );

        assertEquals(1, counter.get());

        assertEquals(
                WorkflowStatus.FAILED,
                execution.getStatus()
        );

        assertEquals(
                1,
                execution.getTaskExecutions()
                        .getFirst()
                        .getAttemptCount()
        );
    }

    @Test
    void shouldTrackConcurrentRetryHistories()
            throws Exception {

        var counters =
                new ConcurrentHashMap<String, AtomicInteger>();

        var scheduler = scheduler(task -> {

            int attempt = counters
                    .computeIfAbsent(
                            task.id(),
                            key -> new AtomicInteger()
                    )
                    .incrementAndGet();

            if (attempt < 3) {

                throw new RetryableTaskException(
                        "Temporary failure"
                );
            }

            return task.id();
        });

        var execution = scheduler.execute(
                workflow(
                        task("A"),
                        task("B"),
                        task("C"),
                        task("D")
                )
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                execution.getStatus()
        );

        for (var task : execution.getTaskExecutions()) {

            assertEquals(3, task.getAttemptCount());

            assertEquals(2, task.getRetryCount());

            assertEquals(
                    30,
                    task.getTotalRetryDelayMs()
            );

            assertEquals(
                    task.getDefinition().id(),
                    task.getResult()
            );
        }
    }

    @Test
    void shouldEnforceTimeoutOnParallelTask()
            throws Exception {

        var timeoutPolicy = new ResiliencePolicy(
                RetryPolicy.defaultPolicy(),
                TimeoutPolicy.ofMillis(300),
                JitterStrategy.NONE
        );

        var slowTask = new TaskDefinition(
                "A",
                "Slow Task",
                "TEST",
                List.of(),
                timeoutPolicy
        );

        var scheduler = scheduler(task -> {

            if (task.id().equals("A")) {

                Thread.sleep(10000);
            }

            return "SUCCESS";
        });

        var execution = scheduler.execute(
                workflow(
                        slowTask,
                        task("B"),
                        task("C", "A")
                )
        );

        var tasks = execution.getTaskExecutions();

        assertEquals(
                WorkflowStatus.FAILED,
                execution.getStatus()
        );

        assertEquals(
                TaskStatus.FAILED,
                tasks.get(0).getStatus()
        );

        assertEquals(
                TaskStatus.COMPLETED,
                tasks.get(1).getStatus()
        );

        assertEquals(
                TaskStatus.SKIPPED,
                tasks.get(2).getStatus()
        );

        assertEquals(1, tasks.get(0).getAttemptCount());

        assertEquals(
                FailureType.NON_RETRYABLE,
                tasks.get(0)
                        .getAttempts()
                        .getFirst()
                        .failureType()
        );
    }

    @Test
    void shouldPreserveTerminalFailureAfterRetries()
            throws Exception {

        var counter = new AtomicInteger();

        var scheduler = scheduler(task -> {

            if (counter.incrementAndGet() < 3) {

                throw new RetryableTaskException(
                        "Temporary outage"
                );
            }

            throw new NonRetryableTaskException(
                    "Permanent failure"
            );
        });

        var execution = scheduler.execute(
                workflow(task("A"))
        );

        var failed = execution.getTaskExecutions()
                .getFirst();

        assertEquals(3, failed.getAttemptCount());

        assertEquals(2, failed.getRetryCount());

        assertEquals(
                FailureType.NON_RETRYABLE,
                failed.getAttempts()
                        .getLast()
                        .failureType()
        );
    }

    @Test
    void shouldPreserveLegacyTaskBehaviour()
            throws Exception {

        var counter = new AtomicInteger();

        var scheduler = scheduler(task -> {

            counter.incrementAndGet();

            throw new RetryableTaskException(
                    "Temporary failure"
            );
        });

        var legacy = new TaskDefinition(
                "A",
                "Legacy Task",
                "TEST"
        );

        var execution = scheduler.execute(
                workflow(legacy)
        );

        assertEquals(1, counter.get());

        assertEquals(
                WorkflowStatus.FAILED,
                execution.getStatus()
        );
    }

    @Test
    void shouldWaitForDependencyRecovery()
            throws Exception {

        var attempts = new AtomicInteger();

        var recovered = new AtomicInteger();

        var scheduler = scheduler(task -> {

            if (task.id().equals("A")) {

                if (attempts.incrementAndGet() < 3) {

                    throw new RetryableTaskException(
                            "Temporary failure"
                    );
                }

                recovered.incrementAndGet();
            }

            if (task.id().equals("B")) {

                if (recovered.get() != 1) {

                    throw new IllegalStateException(
                            "Dependency did not recover"
                    );
                }
            }

            return "SUCCESS";
        });

        var execution = scheduler.execute(
                workflow(
                        task("A"),
                        task("B", "A")
                )
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                execution.getStatus()
        );

        assertEquals(3, attempts.get());

        assertEquals(1, recovered.get());
    }

    @Test
    void shouldExecuteIndependentBranchesConcurrently()
            throws Exception {

        var started = new CountDownLatch(4);

        var scheduler = scheduler(task -> {

            started.countDown();

            if (!started.await(5, TimeUnit.SECONDS)) {

                throw new IllegalStateException(
                        "Tasks did not execute concurrently"
                );
            }

            return "SUCCESS";
        });

        var execution = scheduler.execute(
                workflow(
                        task("A"),
                        task("B"),
                        task("C"),
                        task("D")
                )
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                execution.getStatus()
        );

        assertEquals(0, started.getCount());
    }

    @Test
    void shouldPreserveAttemptHistoryInSnapshot()
            throws Exception {

        var counter = new AtomicInteger();

        var scheduler = scheduler(task -> {

            if (counter.incrementAndGet() == 1) {

                throw new RetryableTaskException(
                        "Temporary failure"
                );
            }

            return "SUCCESS";
        });

        var execution = scheduler.execute(
                workflow(task("A"))
        );

        var snapshot = execution
                .getTaskExecutions()
                .getFirst()
                .snapshot();

        assertEquals(2, snapshot.attemptCount());

        assertEquals(1, snapshot.retryCount());

        assertEquals(10, snapshot.totalRetryDelayMs());

        assertTrue(
                snapshot.attempts()
                        .getLast()
                        .successful()
        );
    }

    @Test
    void shouldHandleNullResults()
            throws Exception {

        var scheduler = scheduler(task -> null);

        var execution = scheduler.execute(
                workflow(
                        task("A"),
                        task("B")
                )
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                execution.getStatus()
        );

        for (var task : execution.getTaskExecutions()) {

            assertNull(task.getResult());

            assertEquals(1, task.getAttemptCount());
        }
    }
}