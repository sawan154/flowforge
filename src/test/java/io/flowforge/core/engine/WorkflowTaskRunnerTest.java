package io.flowforge.core.engine;

import io.flowforge.core.exception.NonRetryableTaskException;
import io.flowforge.core.exception.RetryableTaskException;

import io.flowforge.core.executor.TaskExecutor;
import io.flowforge.core.executor.TaskExecutorRegistry;

import io.flowforge.core.model.TaskDefinition;
import io.flowforge.core.model.TaskExecution;
import io.flowforge.core.model.TaskStatus;

import io.flowforge.core.resilience.ResiliencePolicy;
import io.flowforge.core.resilience.ResilientTaskExecutor;

import io.flowforge.core.retry.*;
import io.flowforge.core.timeout.TimeoutExecutor;
import io.flowforge.core.timeout.TimeoutPolicy;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class WorkflowTaskRunnerTest {

    @FunctionalInterface
    private interface Operation {

        Object execute(TaskDefinition task)
                throws Exception;
    }

    private WorkflowTaskRunner runner(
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

        var retryExecutor = new RetryExecutor(
                new ExceptionClassifier(),
                new RetryDelayCalculator(),
                delay -> {}
        );

        var resilientExecutor =
                new ResilientTaskExecutor(
                        retryExecutor,
                        new TimeoutExecutor(16)
                );

        return new WorkflowTaskRunner(
                registry,
                resilientExecutor
        );
    }

    private TaskExecution task() {

        var policy = new ResiliencePolicy(
                new RetryPolicy(
                        4,
                        1000,
                        2.0,
                        10000
                ),
                TimeoutPolicy.disabled(),
                JitterStrategy.NONE
        );

        return new TaskExecution(
                new TaskDefinition(
                        "A",
                        "Test Task",
                        "TEST",
                        List.of(),
                        policy
                )
        );
    }

    @Test
    void shouldExecuteSuccessfully() {

        var runner = runner(task -> "SUCCESS");

        var execution = task();

        assertTrue(runner.execute(execution));

        assertEquals(
                TaskStatus.COMPLETED,
                execution.getStatus()
        );

        assertEquals(
                "SUCCESS",
                execution.getResult()
        );

        assertEquals(1, execution.getAttemptCount());
    }

    @Test
    void shouldRecoverAfterTemporaryFailure() {

        var counter = new AtomicInteger();

        var runner = runner(task -> {

            if (counter.incrementAndGet() < 3) {

                throw new RetryableTaskException(
                        "Temporary failure"
                );
            }

            return "RECOVERED";
        });

        var execution = task();

        assertTrue(runner.execute(execution));

        assertEquals(3, execution.getAttemptCount());

        assertEquals(2, execution.getRetryCount());

        assertEquals(
                3000,
                execution.getTotalRetryDelayMs()
        );

        assertEquals(
                "RECOVERED",
                execution.getResult()
        );
    }

    @Test
    void shouldFailAfterExhaustion() {

        var runner = runner(task -> {

            throw new RetryableTaskException(
                    "Unavailable"
            );
        });

        var execution = task();

        assertFalse(runner.execute(execution));

        assertEquals(
                TaskStatus.FAILED,
                execution.getStatus()
        );

        assertEquals(4, execution.getAttemptCount());

        assertEquals(3, execution.getRetryCount());
    }

    @Test
    void shouldFailImmediatelyForPermanentFailure() {

        var runner = runner(task -> {

            throw new NonRetryableTaskException(
                    "Invalid configuration"
            );
        });

        var execution = task();

        assertFalse(runner.execute(execution));

        assertEquals(1, execution.getAttemptCount());

        assertEquals(
                "Invalid configuration",
                execution.getErrorMessage()
        );
    }

    @Test
    void shouldRejectDuplicateExecution() {

        var runner = runner(task -> "SUCCESS");

        var execution = task();

        runner.execute(execution);

        assertThrows(
                IllegalStateException.class,
                () -> runner.execute(execution)
        );

        assertEquals(1, execution.getAttemptCount());
    }

    @Test
    void shouldRejectAlreadyRunningTask() {

        var runner = runner(task -> "SUCCESS");

        var execution = task();

        execution.start();

        assertThrows(
                IllegalStateException.class,
                () -> runner.execute(execution)
        );
    }

    @Test
    void shouldRejectSkippedTask() {

        var runner = runner(task -> "SUCCESS");

        var execution = task();

        execution.skip();

        assertThrows(
                IllegalStateException.class,
                () -> runner.execute(execution)
        );
    }

    @Test
    void shouldRejectNullTask() {

        var runner = runner(task -> "SUCCESS");

        assertThrows(
                NullPointerException.class,
                () -> runner.execute(null)
        );
    }

    @Test
    void shouldSupportNullResult() {

        var runner = runner(task -> null);

        var execution = task();

        assertTrue(runner.execute(execution));

        assertNull(execution.getResult());

        assertEquals(
                TaskStatus.COMPLETED,
                execution.getStatus()
        );
    }

    @Test
    void shouldHandleExceptionWithoutMessage() {

        var runner = runner(task -> {

            throw new IllegalStateException();
        });

        var execution = task();

        assertFalse(runner.execute(execution));

        assertEquals(
                "IllegalStateException",
                execution.getErrorMessage()
        );
    }

    @Test
    void shouldPreserveInterruption() {

        var runner = runner(task -> {

            throw new InterruptedException();
        });

        var execution = task();

        try {

            assertFalse(runner.execute(execution));

            assertTrue(
                    Thread.currentThread().isInterrupted()
            );

            assertEquals(
                    TaskStatus.FAILED,
                    execution.getStatus()
            );

        } finally {

            Thread.interrupted();
        }
    }

    @Test
    void shouldKeepIndependentExecutionHistories() {

        var runner = runner(task -> "SUCCESS");

        var first = task();

        var second = task();

        assertTrue(runner.execute(first));

        assertTrue(runner.execute(second));

        assertNotEquals(
                first.getExecutionId(),
                second.getExecutionId()
        );

        assertEquals(1, first.getAttemptCount());

        assertEquals(1, second.getAttemptCount());
    }

    @Test
    void shouldPreventConcurrentDuplicateExecution()
            throws Exception {

        var counter = new AtomicInteger();

        var started = new CountDownLatch(1);

        var release = new CountDownLatch(1);

        var runner = runner(task -> {

            counter.incrementAndGet();

            started.countDown();

            if (!release.await(5, TimeUnit.SECONDS)) {

                throw new IllegalStateException(
                        "Test release timed out"
                );
            }

            return "SUCCESS";
        });

        var execution = task();

        try (var pool =
                     Executors.newVirtualThreadPerTaskExecutor()) {

            var first = pool.submit(
                    () -> runner.execute(execution)
            );

            try {

                assertTrue(
                        started.await(
                                3,
                                TimeUnit.SECONDS
                        )
                );

                assertThrows(
                        IllegalStateException.class,
                        () -> runner.execute(execution)
                );

                assertEquals(1, counter.get());

            } finally {

                release.countDown();
            }

            assertTrue(
                    first.get(5, TimeUnit.SECONDS)
            );
        }

        assertEquals(
                TaskStatus.COMPLETED,
                execution.getStatus()
        );

        assertEquals(1, execution.getAttemptCount());
    }

    @Test
    void shouldExecuteIndependentTasksConcurrently()
            throws Exception {

        var started = new CountDownLatch(4);

        var release = new CountDownLatch(1);

        var runner = runner(task -> {

            started.countDown();

            if (!release.await(5, TimeUnit.SECONDS)) {

                throw new IllegalStateException(
                        "Test release timed out"
                );
            }

            return "SUCCESS";
        });

        var executions = List.of(
                task(),
                task(),
                task(),
                task()
        );

        try (var pool =
                     Executors.newVirtualThreadPerTaskExecutor()) {

            var futures = executions.stream()
                    .map(execution -> pool.submit(
                            () -> runner.execute(execution)
                    ))
                    .toList();

            try {

                assertTrue(
                        started.await(
                                3,
                                TimeUnit.SECONDS
                        )
                );

            } finally {

                release.countDown();
            }

            for (var future : futures) {

                assertTrue(
                        future.get(5, TimeUnit.SECONDS)
                );
            }
        }

        for (var execution : executions) {

            assertEquals(
                    TaskStatus.COMPLETED,
                    execution.getStatus()
            );

            assertEquals(
                    1,
                    execution.getAttemptCount()
            );
        }
    }

    @Test
    void shouldPreserveHistoryAfterPermanentFailure() {

        var counter = new AtomicInteger();

        var runner = runner(task -> {

            if (counter.incrementAndGet() == 1) {

                throw new RetryableTaskException(
                        "Temporary failure"
                );
            }

            throw new NonRetryableTaskException(
                    "Permanent failure"
            );
        });

        var execution = task();

        assertFalse(runner.execute(execution));

        assertEquals(2, execution.getAttemptCount());

        assertEquals(1, execution.getRetryCount());

        assertEquals(
                FailureType.NON_RETRYABLE,
                execution.getAttempts()
                        .getLast()
                        .failureType()
        );
    }
}