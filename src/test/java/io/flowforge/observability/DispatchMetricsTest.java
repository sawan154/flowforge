package io.flowforge.observability;

import io.flowforge.core.async.WorkflowDispatcher;
import io.flowforge.core.async.WorkflowQueue;
import io.flowforge.core.model.*;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(15)
class DispatchMetricsTest {
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final WorkflowQueue queue = new WorkflowQueue(2);
    private final CountDownLatch entered = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private final WorkflowDispatcher dispatcher = new WorkflowDispatcher(queue, 1,
            Duration.ofSeconds(3), entry -> {
                entered.countDown();
                if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Test timed out");
                if (entry.mode() == ExecutionMode.PARALLEL) throw new IllegalStateException("Test dispatch failure");
                entry.execution().start();
                entry.execution().fail("Ordinary task failure");
            });

    DispatchMetricsTest() {
        new DispatchMetrics(registry, queue, dispatcher).afterSingletonsInstantiated();
    }

    @AfterEach void close() {
        release.countDown();
        dispatcher.close();
        registry.close();
    }

    private WorkflowExecution fresh() {
        return new WorkflowExecution(new WorkflowDefinition("order", "Order", List.of(
                new TaskDefinition("a", "Validate", "LOG"))));
    }

    private double gauge(String name) {
        return registry.get("flowforge." + name).gauge().value();
    }

    private double errors() {
        return registry.get("flowforge.dispatch.errors").functionCounter().count();
    }

    @Test void readsInitialCapacity() {
        assertEquals(2.0, gauge("queue.capacity"));
        assertEquals(2.0, gauge("queue.available"));
        assertEquals(0.0, gauge("queue.closed"));
        assertEquals(0.0, gauge("dispatch.active"));
        assertEquals(0.0, errors());
    }

    @Test void failedSaveReleasesCapacity() {
        assertThrows(IllegalStateException.class, () -> queue.offerAfterSave(fresh(), ExecutionMode.AUTO, () -> {
            assertEquals(1.0, gauge("queue.reserved"));
            assertEquals(1.0, gauge("queue.available"));
            assertEquals(0.0, gauge("queue.waiting"));
            throw new IllegalStateException("Write failed");
        }));
        assertEquals(0.0, gauge("queue.reserved"));
        assertEquals(2.0, gauge("queue.available"));
    }

    @Test void saturationExcludesActiveWorkflow() throws Exception {
        queue.offer(fresh(), ExecutionMode.AUTO);
        assertTrue(entered.await(3, TimeUnit.SECONDS));
        assertEquals(1.0, gauge("dispatch.active"));
        assertEquals(2.0, gauge("queue.available"));
        queue.offer(fresh(), ExecutionMode.AUTO);
        queue.offer(fresh(), ExecutionMode.AUTO);
        assertEquals(WorkflowQueue.Admission.FULL, queue.offer(fresh(), ExecutionMode.AUTO));
        assertEquals(2.0, gauge("queue.waiting"));
        assertEquals(0.0, gauge("queue.available"));
    }

    @Test void cancellationReservesSlotUntilCommit() throws Exception {
        queue.offer(fresh(), ExecutionMode.AUTO);
        assertTrue(entered.await(3, TimeUnit.SECONDS));
        var other = fresh();
        queue.offer(other, ExecutionMode.AUTO);
        queue.cancel(other.getExecutionId(), copy -> {
            assertEquals(1.0, gauge("queue.reserved"));
            assertEquals(1.0, gauge("queue.available"));
        });
        assertEquals(2.0, gauge("queue.available"));
    }

    @Test void closedQueueHasNoAvailableCapacity() {
        queue.close();
        assertEquals(1.0, gauge("queue.closed"));
        assertEquals(0.0, gauge("queue.available"));
    }

    @Test void countsOnlyDispatchExceptions() {
        queue.offer(fresh(), ExecutionMode.PARALLEL);
        queue.offer(fresh(), ExecutionMode.SEQUENTIAL);
        release.countDown();
        dispatcher.close();
        assertEquals(1.0, errors());
        assertEquals(0.0, gauge("dispatch.active"));
        assertEquals(0.0, gauge("queue.waiting"));
    }

    @Test void registrationHasBoundedCardinality() {
        new DispatchMetrics(registry, queue, dispatcher).afterSingletonsInstantiated();
        assertEquals(7, registry.getMeters().size());
        assertTrue(registry.getMeters().stream().allMatch(m -> m.getId().getTags().isEmpty()));
    }
}
