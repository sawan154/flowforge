package io.flowforge.core.executor;

import io.flowforge.core.engine.WorkflowTaskRunner;
import io.flowforge.core.model.TaskDefinition;
import io.flowforge.core.model.TaskExecution;
import io.flowforge.core.model.TaskStatus;
import io.flowforge.core.resilience.ResiliencePolicy;
import io.flowforge.core.resilience.ResilientTaskExecutor;
import io.flowforge.core.retry.FailureType;
import io.flowforge.core.retry.JitterStrategy;
import io.flowforge.core.retry.RetryExecutor;
import io.flowforge.core.retry.RetryPolicy;
import io.flowforge.core.timeout.TimeoutExecutor;
import io.flowforge.core.timeout.TimeoutPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(30)
class DevelopmentFaultTest {
    private static final String TRANSIENT = "DEV_FAIL_TWICE";
    private static final String PERMANENT = "DEV_PERMANENT_FAILURE";
    private final DevelopmentFaultConfiguration config = new DevelopmentFaultConfiguration();
    private final WorkflowTaskRunner runner = new WorkflowTaskRunner(
            new TaskExecutorRegistry(List.of(config.failTwiceExecutor(), config.permanentFailureExecutor())),
            new ResilientTaskExecutor(new RetryExecutor(), new TimeoutExecutor(8)));

    private TaskExecution run(String type, int limit) {
        var policy = new ResiliencePolicy(new RetryPolicy(limit, 10, 2.0, 100),
                TimeoutPolicy.ofMillis(5000), JitterStrategy.NONE);
        var task = new TaskExecution(new TaskDefinition("B", "Payment", type, List.of(), policy));
        runner.execute(task);
        return task;
    }

    private void checkProfiles(boolean enabled, String... profiles) {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().setActiveProfiles(profiles);
            context.register(DevelopmentFaultConfiguration.class);
            context.refresh();
            var registry = new TaskExecutorRegistry(
                    List.copyOf(context.getBeansOfType(TaskExecutor.class).values()));
            assertEquals(enabled, registry.supports(TRANSIENT));
            assertEquals(enabled, registry.supports(PERMANENT));
        }
    }

    @Test
    void absentByDefaultAndWithPostgresAlone() {
        checkProfiles(false);
        checkProfiles(false, "postgres");
    }

    @Test
    void enabledOnlyWhenRequestedOutsideProduction() {
        checkProfiles(true, "postgres", "fault-injection");
        checkProfiles(false, "prod", "fault-injection");
        checkProfiles(false, "production", "fault-injection");
    }

    @Test
    void recoversOnThirdAttempt() {
        var task = run(TRANSIENT, 4);
        assertEquals(TaskStatus.COMPLETED, task.getStatus());
        assertEquals("Recovered on attempt 3", task.getResult());
        assertEquals(3, task.getAttemptCount());
        assertEquals(30L, task.getTotalRetryDelayMs());
        assertTrue(task.getAttempts().getLast().successful());
    }

    @Test
    void exhaustsTwoAttempts() {
        var task = run(TRANSIENT, 2);
        assertEquals(TaskStatus.FAILED, task.getStatus());
        assertEquals(2, task.getAttemptCount());
        assertEquals(10L, task.getTotalRetryDelayMs());
        assertEquals(0L, task.getAttempts().getLast().retryDelayMs());
    }

    @Test
    void permanentFailureDoesNotRetry() {
        var task = run(PERMANENT, 4);
        assertEquals(TaskStatus.FAILED, task.getStatus());
        assertEquals(1, task.getAttemptCount());
        assertEquals(FailureType.NON_RETRYABLE, task.getAttempts().getFirst().failureType());
    }

    @Test
    void sameIdStartsFreshAfterExhaustion() {
        assertEquals(TaskStatus.FAILED, run(TRANSIENT, 2).getStatus());
        assertEquals(3, run(TRANSIENT, 3).getAttemptCount());
    }

    @Test
    void concurrentRunsWithSameTaskIdAreIndependent() throws Exception {
        var start = new CountDownLatch(1);
        Callable<TaskExecution> job = () -> {
            start.await();
            return run(TRANSIENT, 3);
        };
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(job);
            var second = pool.submit(job);
            start.countDown();
            var a = first.get(10, TimeUnit.SECONDS);
            var b = second.get(10, TimeUnit.SECONDS);
            assertNotEquals(a.getExecutionId(), b.getExecutionId());
            for (var task : List.of(a, b)) {
                assertEquals(TaskStatus.COMPLETED, task.getStatus());
                assertEquals(3, task.getAttemptCount());
                assertEquals(30L, task.getTotalRetryDelayMs());
            }
        }
    }
}
