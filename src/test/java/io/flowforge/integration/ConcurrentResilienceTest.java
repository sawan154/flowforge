package io.flowforge.integration;

import io.flowforge.config.SchedulerProperties;

import io.flowforge.core.concurrency.SharedTaskExecutor;

import io.flowforge.core.engine.ParallelDagScheduler;

import io.flowforge.core.exception.NonRetryableTaskException;
import io.flowforge.core.exception.RetryableTaskException;
import io.flowforge.core.exception.TaskTimeoutException;

import io.flowforge.core.executor.TaskExecutor;
import io.flowforge.core.executor.TaskExecutorRegistry;

import io.flowforge.core.graph.WorkflowValidator;

import io.flowforge.core.model.*;

import io.flowforge.core.resilience.ResiliencePolicy;
import io.flowforge.core.resilience.ResilientTaskExecutor;

import io.flowforge.core.retry.*;

import io.flowforge.core.timeout.TimeoutExecutor;
import io.flowforge.core.timeout.TimeoutPolicy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(30)
class ConcurrentResilienceTest {

    @FunctionalInterface
    private interface Operation {

        Object execute(TaskDefinition task)
                throws Exception;
    }

    private SchedulerProperties properties() {

        return new SchedulerProperties(
                4,
                2,
                Duration.ofSeconds(5),
                Duration.ofSeconds(2)
        );
    }

    private ResiliencePolicy policy() {

        return new ResiliencePolicy(
                new RetryPolicy(
                        3,
                        10,
                        2.0,
                        100
                ),
                TimeoutPolicy.disabled(),
                JitterStrategy.NONE
        );
    }

    private TaskDefinition task(String id) {

        return new TaskDefinition(
                id,
                "Task " + id,
                "TEST",
                List.of(),
                policy()
        );
    }

    private WorkflowDefinition workflow(
            String id,
            TaskDefinition... tasks) {

        return new WorkflowDefinition(
                id,
                "Concurrent Workflow " + id,
                List.of(tasks)
        );
    }

    private ParallelDagScheduler scheduler(
            SharedTaskExecutor shared,
            TimeoutExecutor timeoutExecutor,
            Operation operation,
            RetrySleeper sleeper) {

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

        var retryExecutor = new RetryExecutor(
                new ExceptionClassifier(),
                new RetryDelayCalculator(),
                sleeper
        );

        var resilientExecutor =
                new ResilientTaskExecutor(
                        retryExecutor,
                        timeoutExecutor
                );

        return new ParallelDagScheduler(
                registry,
                shared,
                properties(),
                new WorkflowValidator(),
                resilientExecutor
        );
    }

    private void awaitCondition(
            BooleanSupplier condition)
            throws InterruptedException {

        long deadline = System.nanoTime()
                + TimeUnit.SECONDS.toNanos(3);

        while (!condition.getAsBoolean()) {

            if (System.nanoTime() >= deadline) {

                fail("Condition was not satisfied in time");
            }

            Thread.sleep(5);
        }
    }

    @Test
    void shouldExecuteMultipleWorkflowsConcurrently()
            throws Exception {

        try (var shared =
                     new SharedTaskExecutor(properties());

             var pool =
                     Executors.newVirtualThreadPerTaskExecutor()) {

            var timeout = new TimeoutExecutor(4);

            var scheduler = scheduler(
                    shared,
                    timeout,
                    task -> "SUCCESS",
                    delay -> {}
            );

            List<Future<WorkflowExecution>> futures =
                    new ArrayList<>();

            for (int i = 0; i < 10; i++) {

                int number = i;

                futures.add(pool.submit(() ->
                        scheduler.execute(
                                workflow(
                                        "W" + number,
                                        task("A"),
                                        task("B"),
                                        task("C")
                                )
                        )
                ));
            }

            var executionIds = new HashSet<UUID>();

            for (var future : futures) {

                var execution = future.get(
                        10,
                        TimeUnit.SECONDS
                );

                assertEquals(
                        WorkflowStatus.COMPLETED,
                        execution.getStatus()
                );

                executionIds.add(
                        execution.getExecutionId()
                );

                for (var task :
                        execution.getTaskExecutions()) {

                    assertEquals(
                            1,
                            task.getAttemptCount()
                    );
                }
            }

            assertEquals(10, executionIds.size());

            assertTrue(
                    shared.getPeakConcurrency() <= 4
            );

            awaitCondition(
                    () -> shared.getAvailablePermits() == 4
            );
        }
    }

    @Test
    void shouldIsolateConcurrentRetryHistories()
            throws Exception {

        var counters =
                new ConcurrentHashMap<String, AtomicInteger>();

        try (var shared =
                     new SharedTaskExecutor(properties());

             var pool =
                     Executors.newVirtualThreadPerTaskExecutor()) {

            var scheduler = scheduler(
                    shared,
                    new TimeoutExecutor(4),
                    task -> {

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
                    },
                    delay -> {}
            );

            List<Future<WorkflowExecution>> futures =
                    new ArrayList<>();

            for (int i = 0; i < 8; i++) {

                int number = i;

                futures.add(pool.submit(() ->
                        scheduler.execute(
                                workflow(
                                        "W" + number,
                                        task("T" + number)
                                )
                        )
                ));
            }

            for (var future : futures) {

                var execution = future.get(
                        10,
                        TimeUnit.SECONDS
                );

                assertEquals(
                        WorkflowStatus.COMPLETED,
                        execution.getStatus()
                );

                var task = execution
                        .getTaskExecutions()
                        .getFirst();

                assertEquals(
                        3,
                        task.getAttemptCount()
                );

                assertEquals(
                        2,
                        task.getRetryCount()
                );

                assertEquals(
                        30,
                        task.getTotalRetryDelayMs()
                );

                assertEquals(
                        task.getDefinition().id(),
                        task.getResult()
                );
            }

            assertEquals(8, counters.size());

            for (var counter : counters.values()) {

                assertEquals(3, counter.get());
            }
        }
    }

    @Test
    void shouldRecoverPermitsAfterRetryExhaustion()
            throws Exception {

        try (var shared =
                     new SharedTaskExecutor(properties())) {

            var scheduler = scheduler(
                    shared,
                    new TimeoutExecutor(4),
                    task -> {

                        throw new RetryableTaskException(
                                "Unavailable"
                        );
                    },
                    delay -> {}
            );

            var execution = scheduler.execute(
                    workflow(
                            "W1",
                            task("A"),
                            task("B"),
                            task("C"),
                            task("D")
                    )
            );

            assertEquals(
                    WorkflowStatus.FAILED,
                    execution.getStatus()
            );

            for (var task :
                    execution.getTaskExecutions()) {

                assertEquals(
                        3,
                        task.getAttemptCount()
                );

                assertEquals(
                        TaskStatus.FAILED,
                        task.getStatus()
                );
            }

            awaitCondition(
                    () -> shared.getAvailablePermits() == 4
            );

            assertEquals(
                    0,
                    shared.getActiveTaskCount()
            );
        }
    }

    @Test
    void shouldRecoverPermitsAfterPermanentFailures()
            throws Exception {

        try (var shared =
                     new SharedTaskExecutor(properties())) {

            var scheduler = scheduler(
                    shared,
                    new TimeoutExecutor(4),
                    task -> {

                        throw new NonRetryableTaskException(
                                "Invalid configuration"
                        );
                    },
                    delay -> {}
            );

            var execution = scheduler.execute(
                    workflow(
                            "W1",
                            task("A"),
                            task("B"),
                            task("C")
                    )
            );

            assertEquals(
                    WorkflowStatus.FAILED,
                    execution.getStatus()
            );

            for (var task :
                    execution.getTaskExecutions()) {

                assertEquals(
                        1,
                        task.getAttemptCount()
                );
            }

            awaitCondition(
                    () -> shared.getAvailablePermits() == 4
            );
        }
    }

    @Test
    void shouldEnforceGlobalLimitDuringRetries()
            throws Exception {

        var active = new AtomicInteger();

        var peak = new AtomicInteger();

        var started = new CountDownLatch(4);

        var release = new CountDownLatch(1);

        try (var shared =
                     new SharedTaskExecutor(properties());

             var pool =
                     Executors.newVirtualThreadPerTaskExecutor()) {

            var scheduler = scheduler(
                    shared,
                    new TimeoutExecutor(4),
                    task -> {

                        int running = active.incrementAndGet();

                        peak.accumulateAndGet(
                                running,
                                Math::max
                        );

                        try {

                            started.countDown();

                            if (!release.await(
                                    8,
                                    TimeUnit.SECONDS)) {

                                throw new IllegalStateException(
                                        "Release timed out"
                                );
                            }

                            throw new RetryableTaskException(
                                    "Temporary failure"
                            );

                        } finally {

                            active.decrementAndGet();
                        }
                    },
                    delay -> {}
            );

            List<Future<WorkflowExecution>> futures =
                    new ArrayList<>();

            for (int i = 0; i < 8; i++) {

                int number = i;

                futures.add(pool.submit(() ->
                        scheduler.execute(
                                workflow(
                                        "W" + number,
                                        task("T" + number)
                                )
                        )
                ));
            }

            try {

                assertTrue(
                        started.await(
                                5,
                                TimeUnit.SECONDS
                        )
                );

                assertEquals(4, active.get());

                assertEquals(
                        0,
                        shared.getAvailablePermits()
                );

            } finally {

                release.countDown();
            }

            for (var future : futures) {

                var execution = future.get(
                        10,
                        TimeUnit.SECONDS
                );

                assertEquals(
                        WorkflowStatus.FAILED,
                        execution.getStatus()
                );

                assertEquals(
                        3,
                        execution.getTaskExecutions()
                                .getFirst()
                                .getAttemptCount()
                );
            }

            assertEquals(4, peak.get());

            assertEquals(0, active.get());

            awaitCondition(
                    () -> shared.getAvailablePermits() == 4
            );
        }
    }

    @Test
    void shouldIsolateSuccessfulAndFailedWorkflows()
            throws Exception {

        try (var shared =
                     new SharedTaskExecutor(properties());

             var pool =
                     Executors.newVirtualThreadPerTaskExecutor()) {

            var scheduler = scheduler(
                    shared,
                    new TimeoutExecutor(4),
                    task -> {

                        if (task.id().startsWith("FAIL")) {

                            throw new RetryableTaskException(
                                    "Unavailable"
                            );
                        }

                        return "SUCCESS";
                    },
                    delay -> {}
            );

            List<Future<WorkflowExecution>> futures =
                    new ArrayList<>();

            for (int i = 0; i < 10; i++) {

                int number = i;

                String taskId = i % 2 == 0
                        ? "FAIL-" + i
                        : "PASS-" + i;

                futures.add(pool.submit(() ->
                        scheduler.execute(
                                workflow(
                                        "W" + number,
                                        task(taskId)
                                )
                        )
                ));
            }

            int completed = 0;

            int failed = 0;

            for (var future : futures) {

                var execution = future.get(
                        10,
                        TimeUnit.SECONDS
                );

                var task = execution
                        .getTaskExecutions()
                        .getFirst();

                if (task.getDefinition()
                        .id().startsWith("FAIL")) {

                    assertEquals(
                            WorkflowStatus.FAILED,
                            execution.getStatus()
                    );

                    assertEquals(
                            3,
                            task.getAttemptCount()
                    );

                    failed++;

                } else {

                    assertEquals(
                            WorkflowStatus.COMPLETED,
                            execution.getStatus()
                    );

                    assertEquals(
                            1,
                            task.getAttemptCount()
                    );

                    completed++;
                }
            }

            assertEquals(5, completed);

            assertEquals(5, failed);

            awaitCondition(
                    () -> shared.getAvailablePermits() == 4
            );
        }
    }

    @Test
    void shouldRetainSchedulerPermitDuringBackoff()
            throws Exception {

        var waiting = new CountDownLatch(1);

        var release = new CountDownLatch(1);

        var counter = new AtomicInteger();

        try (var shared =
                     new SharedTaskExecutor(properties());

             var pool =
                     Executors.newVirtualThreadPerTaskExecutor()) {

            var scheduler = scheduler(
                    shared,
                    new TimeoutExecutor(4),
                    task -> {

                        if (counter.incrementAndGet() == 1) {

                            throw new RetryableTaskException(
                                    "Temporary failure"
                            );
                        }

                        return "SUCCESS";
                    },
                    delay -> {

                        waiting.countDown();

                        if (!release.await(
                                8,
                                TimeUnit.SECONDS)) {

                            throw new IllegalStateException(
                                    "Backoff release timed out"
                            );
                        }
                    }
            );

            var future = pool.submit(() ->
                    scheduler.execute(
                            workflow("W1", task("A"))
                    )
            );

            try {

                assertTrue(
                        waiting.await(
                                5,
                                TimeUnit.SECONDS
                        )
                );

                assertEquals(
                        3,
                        shared.getAvailablePermits()
                );

                assertEquals(
                        1,
                        shared.getActiveTaskCount()
                );

            } finally {

                release.countDown();
            }

            var execution = future.get(
                    10,
                    TimeUnit.SECONDS
            );

            assertEquals(
                    WorkflowStatus.COMPLETED,
                    execution.getStatus()
            );

            assertEquals(2, counter.get());

            awaitCondition(
                    () -> shared.getAvailablePermits() == 4
            );
        }
    }

    @Test
    void shouldRecoverTimeoutPermitsAfterCancellation()
            throws Exception {

        var timeout = new TimeoutExecutor(4);

        var policy = new ResiliencePolicy(
                RetryPolicy.defaultPolicy(),
                TimeoutPolicy.ofMillis(500),
                JitterStrategy.NONE
        );

        var slow = new TaskDefinition(
                "A",
                "Slow Task",
                "TEST",
                List.of(),
                policy
        );

        try (var shared =
                     new SharedTaskExecutor(properties())) {

            var scheduler = scheduler(
                    shared,
                    timeout,
                    task -> {

                        Thread.sleep(10000);

                        return "LATE";
                    },
                    delay -> {}
            );

            var execution = scheduler.execute(
                    workflow("W1", slow)
            );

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

            awaitCondition(
                    () -> timeout.availablePermits() == 4
            );

            awaitCondition(
                    () -> shared.getAvailablePermits() == 4
            );
        }
    }

    @Test
    void shouldRetainPermitForUncooperativeWorker()
            throws Exception {

        var timeout = new TimeoutExecutor(1);

        var started = new CountDownLatch(1);

        var release = new CountDownLatch(1);

        var interrupted = new CountDownLatch(1);

        var finished = new CountDownLatch(1);

        try (var pool =
                     Executors.newVirtualThreadPerTaskExecutor()) {

            var future = pool.submit(() ->
                    timeout.execute(
                            () -> {

                                started.countDown();

                                try {

                                    try {

                                        Thread.sleep(10000);

                                    } catch (InterruptedException ignored) {

                                        interrupted.countDown();

                                        release.await(
                                                8,
                                                TimeUnit.SECONDS
                                        );
                                    }

                                    return "FINISHED";

                                } finally {

                                    finished.countDown();
                                }
                            },
                            TimeoutPolicy.ofMillis(1000)
                    )
            );

            try {

                assertTrue(
                        started.await(
                                3,
                                TimeUnit.SECONDS
                        )
                );

                var failure = assertThrows(
                        ExecutionException.class,
                        () -> future.get(
                                5,
                                TimeUnit.SECONDS
                        )
                );

                assertInstanceOf(
                        TaskTimeoutException.class,
                        failure.getCause()
                );

                assertTrue(
                        interrupted.await(
                                3,
                                TimeUnit.SECONDS
                        )
                );

                assertEquals(
                        0,
                        timeout.availablePermits()
                );

                assertThrows(
                        RejectedExecutionException.class,
                        () -> timeout.execute(
                                () -> "SECOND",
                                TimeoutPolicy.ofSeconds(2)
                        )
                );

            } finally {

                release.countDown();
            }

            assertTrue(
                    finished.await(
                            3,
                            TimeUnit.SECONDS
                    )
            );

            awaitCondition(
                    () -> timeout.availablePermits() == 1
            );

            assertEquals(
                    "RECOVERED",
                    timeout.execute(
                            () -> "RECOVERED",
                            TimeoutPolicy.ofSeconds(2)
                    )
            );
        }
    }

    @Test
    void shouldRecoverAfterRepeatedWorkflowFailures()
            throws Exception {

        try (var shared =
                     new SharedTaskExecutor(properties())) {

            var scheduler = scheduler(
                    shared,
                    new TimeoutExecutor(4),
                    task -> {

                        if (task.id().startsWith("FAIL")) {

                            throw new NonRetryableTaskException(
                                    "Permanent failure"
                            );
                        }

                        return "RECOVERED";
                    },
                    delay -> {}
            );

            for (int i = 0; i < 10; i++) {

                var failed = scheduler.execute(
                        workflow(
                                "FAIL-W" + i,
                                task("FAIL-" + i)
                        )
                );

                assertEquals(
                        WorkflowStatus.FAILED,
                        failed.getStatus()
                );
            }

            var successful = scheduler.execute(
                    workflow(
                            "SUCCESS-W",
                            task("SUCCESS")
                    )
            );

            assertEquals(
                    WorkflowStatus.COMPLETED,
                    successful.getStatus()
            );

            awaitCondition(
                    () -> shared.getAvailablePermits() == 4
            );

            assertEquals(
                    0,
                    shared.getActiveTaskCount()
            );
        }
    }

    @Test
    void shouldPreserveHistoryDuringInterruptedBackoff()
            throws Exception {

        try (var shared =
                     new SharedTaskExecutor(properties())) {

            var scheduler = scheduler(
                    shared,
                    new TimeoutExecutor(4),
                    task -> {

                        throw new RetryableTaskException(
                                "Temporary failure"
                        );
                    },
                    delay -> {

                        throw new InterruptedException(
                                "Backoff interrupted"
                        );
                    }
            );

            var execution = scheduler.execute(
                    workflow("W1", task("A"))
            );

            var task = execution.getTaskExecutions()
                    .getFirst();

            assertEquals(
                    WorkflowStatus.FAILED,
                    execution.getStatus()
            );

            assertEquals(1, task.getAttemptCount());

            assertEquals(
                    0,
                    task.getAttempts()
                            .getLast()
                            .retryDelayMs()
            );

            awaitCondition(
                    () -> shared.getAvailablePermits() == 4
            );
        }
    }

    @Test
    void shouldRespectPerWorkflowConcurrencyLimit()
            throws Exception {

        var active = new AtomicInteger();

        var peak = new AtomicInteger();

        var started = new CountDownLatch(2);

        var release = new CountDownLatch(1);

        try (var shared =
                     new SharedTaskExecutor(properties());

             var pool =
                     Executors.newVirtualThreadPerTaskExecutor()) {

            var scheduler = scheduler(
                    shared,
                    new TimeoutExecutor(4),
                    task -> {

                        int current =
                                active.incrementAndGet();

                        peak.accumulateAndGet(
                                current,
                                Math::max
                        );

                        try {

                            started.countDown();

                            if (!release.await(
                                    8,
                                    TimeUnit.SECONDS)) {

                                throw new IllegalStateException(
                                        "Release timed out"
                                );
                            }

                            return "SUCCESS";

                        } finally {

                            active.decrementAndGet();
                        }
                    },
                    delay -> {}
            );

            var future = pool.submit(() ->
                    scheduler.execute(
                            workflow(
                                    "W1",
                                    task("A"),
                                    task("B"),
                                    task("C"),
                                    task("D"),
                                    task("E")
                            )
                    )
            );

            try {

                assertTrue(
                        started.await(
                                5,
                                TimeUnit.SECONDS
                        )
                );

                assertEquals(2, active.get());

            } finally {

                release.countDown();
            }

            var execution = future.get(
                    10,
                    TimeUnit.SECONDS
            );

            assertEquals(
                    WorkflowStatus.COMPLETED,
                    execution.getStatus()
            );

            assertEquals(2, peak.get());

            awaitCondition(
                    () -> shared.getAvailablePermits() == 4
            );
        }
    }
}