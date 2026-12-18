package io.flowforge.core.async;

import io.flowforge.core.model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(15)
class WorkflowDispatcherTest {
    private final WorkflowQueue queue = new WorkflowQueue(10);
    private final Duration drain = Duration.ofSeconds(3);

    private WorkflowExecution enqueue() {
        var run = new WorkflowExecution(new WorkflowDefinition("wf", "Order",
                List.of(new TaskDefinition("A", "Receive", "LOG"))));
        assertEquals(WorkflowQueue.Admission.ACCEPTED, queue.offer(run, ExecutionMode.AUTO));
        return run;
    }

    @Test void invalidSettingsDoNotStartWorkers() {
        assertThrows(IllegalArgumentException.class,
                () -> new WorkflowDispatcher(queue, 0, drain, e -> {}));
        assertThrows(IllegalArgumentException.class,
                () -> new WorkflowDispatcher(queue, 1, Duration.ZERO, e -> {}));
    }

    @Test void dispatchesOriginalExecutionOnVirtualThread() throws Exception {
        var observed = new CompletableFuture<WorkflowQueue.Entry>();
        try (var dispatcher = new WorkflowDispatcher(queue, 1, drain, entry -> {
            if (Thread.currentThread().isVirtual()) observed.complete(entry);
        })) {
            var run = enqueue();
            var received = observed.get(3, TimeUnit.SECONDS);
            assertSame(run, received.execution());
            assertEquals(ExecutionMode.AUTO, received.mode());
        }
        assertEquals(0, queue.stats().active());
    }

    @Test void boundsActiveWorkflowCountAndDrainsQueue() throws Exception {
        var entered = new CountDownLatch(2);
        var gate = new CountDownLatch(1);
        var total = new AtomicInteger();
        var dispatcher = new WorkflowDispatcher(queue, 2, drain, entry -> {
            entered.countDown();
            gate.await();
            total.incrementAndGet();
        });
        try (dispatcher) {
            try {
                for (int i = 0; i < 6; i++) enqueue();
                assertTrue(entered.await(3, TimeUnit.SECONDS));
                assertEquals(2, queue.stats().active());
                assertEquals(4, queue.stats().waiting());
            } finally {
                gate.countDown();
            }
        }
        assertEquals(6, total.get());
        assertTrue(dispatcher.isTerminated());
        assertEquals(new WorkflowQueue.Stats(10, 0, 0, true), queue.stats());
    }

    @Test void failedHandlerDoesNotReplayOrLoseNextEntry() {
        var first = enqueue();
        var next = enqueue();
        var seen = new CopyOnWriteArrayList<WorkflowExecution>();
        var dispatcher = new WorkflowDispatcher(queue, 1, drain, entry -> {
            seen.add(entry.execution());
            if (entry.execution() == first) throw new IllegalStateException("Simulated save failure");
        });
        dispatcher.close();
        assertEquals(List.of(first, next), seen);
        assertEquals(1L, dispatcher.errorCount());
        assertEquals(0, queue.stats().active());
    }

    @Test void interruptionDoesNotContaminateNextJob() {
        var first = enqueue();
        enqueue();
        var clean = new AtomicBoolean();
        var dispatcher = new WorkflowDispatcher(queue, 1, drain, entry -> {
            if (entry.execution() == first) {
                Thread.currentThread().interrupt();
                throw new InterruptedException("Simulated interruption");
            }
            clean.set(!Thread.currentThread().isInterrupted());
        });
        dispatcher.close();
        assertTrue(clean.get());
        assertEquals(1L, dispatcher.errorCount());
    }

    @Test void closeIsIdempotentAndStopsAdmission() {
        var dispatcher = new WorkflowDispatcher(queue, 2, drain, entry -> {});
        dispatcher.close();
        dispatcher.close();
        assertTrue(dispatcher.isTerminated());
        assertTrue(queue.stats().closed());
    }

    @Test void drainDeadlineInterruptsCooperativeWorker() throws Exception {
        var entered = new CountDownLatch(1);
        var gate = new CountDownLatch(1);
        var dispatcher = new WorkflowDispatcher(queue, 1, Duration.ofMillis(100), entry -> {
            entered.countDown();
            gate.await();
        });
        try (dispatcher) {
            enqueue();
            assertTrue(entered.await(3, TimeUnit.SECONDS));
        } finally {
            gate.countDown();
        }
        assertTrue(dispatcher.isTerminated());
        assertEquals(1L, dispatcher.errorCount());
        assertEquals(0, queue.stats().active());
    }
}
