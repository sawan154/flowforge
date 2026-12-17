package io.flowforge.core.engine;

import io.flowforge.core.exception.NonRetryableTaskException;
import io.flowforge.core.exception.RetryableTaskException;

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

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ResilientWorkflowEngineTest {

    @FunctionalInterface
    private interface Operation {

        Object execute(TaskDefinition task)
                throws Exception;
    }

    private final List<Long> delays =
            new ArrayList<>();

    private WorkflowEngine engine(Operation operation) {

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

        var retries = new RetryExecutor(
                new ExceptionClassifier(),
                new RetryDelayCalculator(),
                delay -> delays.add(delay)
        );

        var resilience = new ResilientTaskExecutor(
                retries,
                new TimeoutExecutor(16)
        );

        return new WorkflowEngine(
                registry,
                resilience,
                new WorkflowValidator()
        );
    }

    private ResiliencePolicy policy() {

        return new ResiliencePolicy(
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
                "workflow-1",
                "Resilient Workflow",
                List.of(tasks)
        );
    }

    @Test
    void shouldExecuteSuccessfullyOnFirstAttempt() {

        var engine = engine(task -> "SUCCESS");

        var execution = engine.execute(
                workflow(task("A"))
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                execution.getStatus()
        );

        var task = execution.getTaskExecutions()
                .getFirst();

        assertEquals("SUCCESS", task.getResult());

        assertEquals(1, task.getAttemptCount());

        assertEquals(0, task.getRetryCount());

        assertTrue(delays.isEmpty());
    }

    @Test
    void shouldRecoverAfterTwoFailures() {

        var counter = new AtomicInteger();

        var engine = engine(task -> {

            if (counter.incrementAndGet() < 3) {

                throw new RetryableTaskException(
                        "Temporary failure"
                );
            }

            return "RECOVERED";
        });

        var execution = engine.execute(
                workflow(task("A"))
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                execution.getStatus()
        );

        var task = execution.getTaskExecutions()
                .getFirst();

        assertEquals("RECOVERED", task.getResult());

        assertEquals(3, task.getAttemptCount());

        assertEquals(2, task.getRetryCount());

        assertEquals(
                3000,
                task.getTotalRetryDelayMs()
        );

        assertEquals(
                List.of(1000L, 2000L),
                delays
        );
    }

    @Test
    void shouldFailAfterRetryExhaustion() {

        var counter = new AtomicInteger();

        var engine = engine(task -> {

            counter.incrementAndGet();

            throw new RetryableTaskException(
                    "Unavailable"
            );
        });

        var execution = engine.execute(
                workflow(task("A"))
        );

        assertEquals(
                WorkflowStatus.FAILED,
                execution.getStatus()
        );

        var task = execution.getTaskExecutions()
                .getFirst();

        assertEquals(4, counter.get());

        assertEquals(4, task.getAttemptCount());

        assertEquals(3, task.getRetryCount());

        assertEquals(
                7000,
                task.getTotalRetryDelayMs()
        );

        assertEquals(
                TaskStatus.FAILED,
                task.getStatus()
        );
    }

    @Test
    void shouldNotRetryPermanentFailure() {

        var counter = new AtomicInteger();

        var engine = engine(task -> {

            counter.incrementAndGet();

            throw new NonRetryableTaskException(
                    "Invalid configuration"
            );
        });

        var execution = engine.execute(
                workflow(task("A"))
        );

        assertEquals(
                WorkflowStatus.FAILED,
                execution.getStatus()
        );

        assertEquals(1, counter.get());

        assertTrue(delays.isEmpty());

        assertEquals(
                1,
                execution.getTaskExecutions()
                        .getFirst()
                        .getAttemptCount()
        );
    }

    @Test
    void shouldPreservePermanentFailureAfterRetries() {

        var counter = new AtomicInteger();

        var engine = engine(task -> {

            if (counter.incrementAndGet() < 3) {

                throw new RetryableTaskException(
                        "Temporary failure"
                );
            }

            throw new NonRetryableTaskException(
                    "Permanent failure"
            );
        });

        var execution = engine.execute(
                workflow(task("A"))
        );

        var failed = execution.getTaskExecutions()
                .getFirst();

        assertEquals(3, failed.getAttemptCount());

        assertEquals(
                FailureType.NON_RETRYABLE,
                failed.getAttempts()
                        .getLast()
                        .failureType()
        );

        assertEquals(
                "Permanent failure",
                failed.getErrorMessage()
        );
    }

    @Test
    void shouldRespectDisabledRetries() {

        var counter = new AtomicInteger();

        var engine = engine(task -> {

            counter.incrementAndGet();

            throw new RetryableTaskException(
                    "Temporary failure"
            );
        });

        var legacyTask = new TaskDefinition(
                "A",
                "Legacy Task",
                "TEST"
        );

        var execution = engine.execute(
                workflow(legacyTask)
        );

        assertEquals(1, counter.get());

        assertEquals(
                WorkflowStatus.FAILED,
                execution.getStatus()
        );

        assertTrue(delays.isEmpty());
    }

    @Test
    void shouldEnforceTaskTimeout() {

        var timeoutPolicy = new ResiliencePolicy(
                RetryPolicy.defaultPolicy(),
                TimeoutPolicy.ofMillis(500),
                JitterStrategy.NONE
        );

        var slowTask = new TaskDefinition(
                "A",
                "Slow Task",
                "TEST",
                List.of(),
                timeoutPolicy
        );

        var engine = engine(task -> {

            Thread.sleep(10000);

            return "LATE";
        });

        var execution = engine.execute(
                workflow(slowTask)
        );

        var failed = execution.getTaskExecutions()
                .getFirst();

        assertEquals(
                WorkflowStatus.FAILED,
                execution.getStatus()
        );

        assertEquals(
                TaskStatus.FAILED,
                failed.getStatus()
        );

        assertEquals(1, failed.getAttemptCount());

        assertEquals(
                FailureType.NON_RETRYABLE,
                failed.getAttempts()
                        .getFirst()
                        .failureType()
        );

        assertTrue(
                failed.getErrorMessage()
                        .contains("timeout")
        );
    }

    @Test
    void shouldExecuteDependentTaskAfterRecovery() {

        var counter = new AtomicInteger();

        var order = new ArrayList<String>();

        var engine = engine(task -> {

            order.add(task.id());

            if (task.id().equals("A")
                    && counter.incrementAndGet() < 3) {

                throw new RetryableTaskException(
                        "Temporary failure"
                );
            }

            return "SUCCESS";
        });

        var execution = engine.execute(
                workflow(
                        task("A"),
                        task("B", "A")
                )
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                execution.getStatus()
        );

        assertEquals(
                List.of("A", "A", "A", "B"),
                order
        );

        assertEquals(
                3,
                execution.getTaskExecutions()
                        .get(0)
                        .getAttemptCount()
        );

        assertEquals(
                1,
                execution.getTaskExecutions()
                        .get(1)
                        .getAttemptCount()
        );
    }

    @Test
    void shouldSkipDependentTaskAfterExhaustion() {

        var engine = engine(task -> {

            throw new RetryableTaskException(
                    "Unavailable"
            );
        });

        var execution = engine.execute(
                workflow(
                        task("A"),
                        task("B", "A")
                )
        );

        var tasks = execution.getTaskExecutions();

        assertEquals(
                TaskStatus.FAILED,
                tasks.get(0).getStatus()
        );

        assertEquals(
                TaskStatus.SKIPPED,
                tasks.get(1).getStatus()
        );

        assertEquals(4, tasks.get(0).getAttemptCount());

        assertEquals(0, tasks.get(1).getAttemptCount());
    }

    @Test
    void shouldContinueIndependentDagBranches() {

        var engine = engine(task -> {

            if (task.id().equals("B")) {

                throw new RetryableTaskException(
                        "Unavailable"
                );
            }

            return "SUCCESS";
        });

        var execution = engine.execute(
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
                TaskStatus.COMPLETED,
                tasks.get(0).getStatus()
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

        assertEquals(1, tasks.get(2).getAttemptCount());
    }

    @Test
    void shouldPreserveSequentialFailFastBehaviour() {

        var counter = new AtomicInteger();

        var engine = engine(task -> {

            counter.incrementAndGet();

            throw new NonRetryableTaskException(
                    "Permanent failure"
            );
        });

        var execution = engine.execute(
                workflow(
                        task("A"),
                        task("B")
                )
        );

        assertEquals(1, counter.get());

        assertEquals(
                TaskStatus.SKIPPED,
                execution.getTaskExecutions()
                        .get(1)
                        .getStatus()
        );
    }

    @Test
    void shouldPreserveNullTaskResult() {

        var engine = engine(task -> null);

        var execution = engine.execute(
                workflow(task("A"))
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                execution.getStatus()
        );

        assertNull(
                execution.getTaskExecutions()
                        .getFirst()
                        .getResult()
        );
    }

    @Test
    void shouldKeepIndependentTaskHistories() {

        var counter = new AtomicInteger();

        var engine = engine(task -> {

            if (task.id().equals("A")
                    && counter.incrementAndGet() == 1) {

                throw new RetryableTaskException(
                        "Temporary failure"
                );
            }

            return task.id();
        });

        var execution = engine.execute(
                workflow(
                        task("A"),
                        task("B"),
                        task("C")
                )
        );

        var tasks = execution.getTaskExecutions();

        assertEquals(2, tasks.get(0).getAttemptCount());

        assertEquals(1, tasks.get(1).getAttemptCount());

        assertEquals(1, tasks.get(2).getAttemptCount());

        assertEquals("A", tasks.get(0).getResult());

        assertEquals("B", tasks.get(1).getResult());

        assertEquals("C", tasks.get(2).getResult());
    }

    @Test
    void shouldPreserveAttemptHistoryInSnapshot() {

        var counter = new AtomicInteger();

        var engine = engine(task -> {

            if (counter.incrementAndGet() == 1) {

                throw new RetryableTaskException(
                        "Temporary failure"
                );
            }

            return "SUCCESS";
        });

        var execution = engine.execute(
                workflow(task("A"))
        );

        var snapshot = execution
                .getTaskExecutions()
                .getFirst()
                .snapshot();

        assertEquals(2, snapshot.attemptCount());

        assertEquals(1, snapshot.retryCount());

        assertEquals(1000, snapshot.totalRetryDelayMs());

        assertTrue(
                snapshot.attempts()
                        .getLast()
                        .successful()
        );
    }

    @Test
    void shouldHandleUnknownExecutor() {

        var engine = engine(task -> "SUCCESS");

        var unknown = new TaskDefinition(
                "A",
                "Unknown Task",
                "UNKNOWN",
                List.of(),
                policy()
        );

        var execution = engine.execute(
                workflow(unknown)
        );

        assertEquals(
                WorkflowStatus.FAILED,
                execution.getStatus()
        );

        assertEquals(
                0,
                execution.getTaskExecutions()
                        .getFirst()
                        .getAttemptCount()
        );
    }

    @Test
    void shouldPreserveInterruption() {

        var engine = engine(task -> {

            throw new InterruptedException(
                    "Interrupted task"
            );
        });

        try {

            var execution = engine.execute(
                    workflow(task("A"))
            );

            assertEquals(
                    WorkflowStatus.FAILED,
                    execution.getStatus()
            );

            assertTrue(
                    Thread.currentThread().isInterrupted()
            );

            assertEquals(
                    FailureType.INTERRUPTED,
                    execution.getTaskExecutions()
                            .getFirst()
                            .getAttempts()
                            .getFirst()
                            .failureType()
            );

        } finally {

            Thread.interrupted();
        }
    }

    @Test
    void shouldNormalizeInterruptedBackoffHistory() {

        var recorder = new AttemptRecorder();

        var now = java.time.Instant.now();

        recorder.record(
                new RetryAttempt(
                        1,
                        now,
                        now,
                        false,
                        FailureType.RETRYABLE,
                        "Temporary failure",
                        1000
                )
        );

        var terminal = recorder.terminalSnapshot();

        assertEquals(
                0,
                terminal.getFirst().retryDelayMs()
        );

        assertEquals(
                1000,
                recorder.snapshot()
                        .getFirst()
                        .retryDelayMs()
        );

        assertEquals(1, terminal.size());
    }
}