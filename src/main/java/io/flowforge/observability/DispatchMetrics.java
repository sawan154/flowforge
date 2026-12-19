package io.flowforge.observability;

import io.flowforge.core.async.WorkflowDispatcher;
import io.flowforge.core.async.WorkflowQueue;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/** Process-local readings. No execution IDs, workflow names or database calls on scrapes. */
@Component
public final class DispatchMetrics implements SmartInitializingSingleton {
    private final MeterRegistry registry;
    private final WorkflowQueue queue;
    private final WorkflowDispatcher dispatcher;

    public DispatchMetrics(MeterRegistry registry, WorkflowQueue queue, WorkflowDispatcher dispatcher) {
        this.registry = registry;
        this.queue = queue;
        this.dispatcher = dispatcher;
    }

    @Override
    public void afterSingletonsInstantiated() {
        Gauge.builder("flowforge.queue.capacity", queue, q -> q.stats().capacity())
                .description("Configured waiting queue capacity").register(registry);
        Gauge.builder("flowforge.queue.waiting", queue, q -> q.stats().waiting())
                .description("Published workflows waiting for a worker").register(registry);
        Gauge.builder("flowforge.queue.reserved", queue, WorkflowQueue::reservations)
                .description("Slots reserved during submission or cancellation writes").register(registry);
        Gauge.builder("flowforge.queue.available", queue, WorkflowQueue::availableSlots)
                .description("Slots currently available for new workflows").register(registry);
        Gauge.builder("flowforge.queue.closed", queue, q -> q.stats().closed() ? 1 : 0)
                .description("One when admission is closed, otherwise zero").register(registry);
        Gauge.builder("flowforge.dispatch.active", queue, q -> q.stats().active())
                .description("Workflow leases currently held by local dispatchers").register(registry);
        FunctionCounter.builder("flowforge.dispatch.errors", dispatcher, WorkflowDispatcher::errorCount)
                .description("Dispatch handler errors since startup, excluding normal workflow failures")
                .register(registry);
    }
}
