package io.flowforge.observability;

import io.flowforge.core.model.*;
import io.flowforge.core.resilience.ResiliencePolicy;
import io.flowforge.core.retry.*;
import io.flowforge.core.timeout.TimeoutPolicy;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.Executors;

import static io.flowforge.core.model.ExecutionMode.*;
import static org.junit.jupiter.api.Assertions.*;

class ExecutionMetricsTest {
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final ExecutionMetrics metrics = new ExecutionMetrics(registry);

    @AfterEach void close() { registry.close(); }

    private WorkflowExecution fresh() {
        var policy = new ResiliencePolicy(new RetryPolicy(3, 10, 2.0, 100),
                TimeoutPolicy.disabled(), JitterStrategy.NONE);
        var task = new TaskDefinition("task", "Test", "LOG", List.of(), policy);
        return new WorkflowExecution(new WorkflowDefinition("wf", "Order", List.of(task)));
    }

    private WorkflowExecution success() {
        var run = fresh();
        run.start();
        var task = run.getTaskExecutions().getFirst();
        task.start();
        task.complete("ok");
        run.complete();
        return run;
    }

    private double ratio() { return registry.get("flowforge.workflow.success.ratio").gauge().value(); }

    private double count(String mode, String outcome) {
        return registry.get("flowforge.workflow.executions")
                .tags("mode", mode, "outcome", outcome).counter().count();
    }

    @Test void startsAtZero() {
        assertEquals(0.0, ratio());
        assertEquals(0.0, count("PARALLEL", "COMPLETED"));
    }

    @Test void ignoresNonTerminalRuns() {
        var run = fresh();
        metrics.finished(run, SEQUENTIAL);
        run.start();
        metrics.finished(run, SEQUENTIAL);
        assertEquals(0.0, count("SEQUENTIAL", "COMPLETED"));
        assertEquals(0.0, count("SEQUENTIAL", "FAILED"));
    }

    @Test void modesHaveSeparateCountsAndTimers() {
        metrics.finished(success(), PARALLEL);
        assertEquals(1.0, count("PARALLEL", "COMPLETED"));
        assertEquals(0.0, count("SEQUENTIAL", "COMPLETED"));
        assertEquals(1L, registry.get("flowforge.workflow.duration")
                .tags("mode", "PARALLEL", "outcome", "COMPLETED").timer().count());
    }

    @Test void successRatioExcludesCancelledRuns() {
        metrics.finished(success(), SEQUENTIAL);
        var failed = fresh();
        failed.start();
        failed.fail("declined");
        metrics.finished(failed, PARALLEL);
        var cancelled = fresh();
        cancelled.start();
        cancelled.requestCancellation();
        cancelled.finishCancellation();
        metrics.finished(cancelled, PARALLEL);
        assertEquals(1.0, count("PARALLEL", "CANCELLED"));
        assertEquals(1.0, count("PARALLEL", "FAILED"));
        assertEquals(0.5, ratio());
    }

    @Test void countsRetriesWithoutCountingFirstAttempt() {
        var run = fresh();
        run.start();
        var task = run.getTaskExecutions().getFirst();
        task.start();
        var now = Instant.now();
        task.complete("ok", List.of(
                new RetryAttempt(1, now, now, false, FailureType.RETRYABLE, "transient", 10),
                new RetryAttempt(2, now, now, false, FailureType.RETRYABLE, "transient", 20),
                new RetryAttempt(3, now, now, true, null, null, 0)));
        run.complete();
        metrics.finished(run, SEQUENTIAL);
        assertEquals(2.0, registry.get("flowforge.task.retries").counter().count());
    }

    @Test void timeoutIsIndependentOfWorkflowFailure() {
        metrics.timedOut();
        metrics.finished(success(), SEQUENTIAL);
        assertEquals(1.0, registry.get("flowforge.task.timeouts").counter().count());
        assertEquals(1.0, ratio());
    }

    @Test void concurrentUpdatesKeepExactTotals() throws Exception {
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var jobs = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for (int i = 0; i < 100; i++) jobs.add(pool.submit(() -> metrics.finished(success(), PARALLEL)));
            for (var job : jobs) job.get();
        }
        assertEquals(100.0, count("PARALLEL", "COMPLETED"));
        assertEquals(1.0, ratio());
    }

    @Test void doesNotTagExecutionsWithIds() {
        metrics.finished(success(), SEQUENTIAL);
        assertEquals(15, registry.getMeters().size());
        assertTrue(registry.getMeters().stream().flatMap(m -> m.getId().getTags().stream())
                .allMatch(t -> List.of("mode", "outcome").contains(t.getKey())));
    }
}
