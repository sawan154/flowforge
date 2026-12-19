package io.flowforge.observability;

import io.flowforge.core.engine.ParallelDagScheduler;
import io.flowforge.core.engine.WorkflowEngine;
import io.flowforge.core.exception.TaskTimeoutException;
import io.flowforge.core.model.*;
import io.flowforge.core.timeout.TimeoutExecutor;
import io.flowforge.core.timeout.TimeoutPolicy;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "flowforge.async.queue-capacity=31")
class ExecutionMetricsIntegrationTest {
    @Autowired WorkflowEngine sequential;
    @Autowired ParallelDagScheduler parallel;
    @Autowired TimeoutExecutor timeout;
    @Autowired MeterRegistry registry;

    private WorkflowDefinition definition() {
        return new WorkflowDefinition("metrics", "Metrics", List.of(new TaskDefinition("a", "Step", "LOG")));
    }

    private double count(String mode) {
        return registry.get("flowforge.workflow.executions")
                .tags("mode", mode, "outcome", "COMPLETED").counter().count();
    }

    @Test void sequentialDelegationCountsOnce() {
        double before = count("SEQUENTIAL");
        sequential.execute(definition());
        assertEquals(before + 1, count("SEQUENTIAL"));
    }

    @Test void parallelDelegationCountsOnce() throws Exception {
        double before = count("PARALLEL");
        parallel.execute(definition());
        assertEquals(before + 1, count("PARALLEL"));
    }

    @Test void secondClaimLeavesCountUnchanged() {
        var run = new WorkflowExecution(definition());
        sequential.executePending(run);
        double before = count("SEQUENTIAL");
        assertThrows(IllegalStateException.class, () -> sequential.executePending(run));
        assertEquals(before, count("SEQUENTIAL"));
    }

    @Test void deadlineRaisesOneTimeoutEvent() {
        var counter = registry.get("flowforge.task.timeouts").counter();
        double before = counter.count();
        var release = new CountDownLatch(1);
        try {
            assertThrows(TaskTimeoutException.class, () -> timeout.execute(() -> {
                release.await();
                return "late";
            }, new TimeoutPolicy(50)));
        } finally {
            release.countDown();
        }
        assertEquals(before + 1, counter.count());
    }
}
