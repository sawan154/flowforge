package io.flowforge.core.async;

import io.flowforge.core.model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import static io.flowforge.core.async.WorkflowQueue.Admission.*;
import static io.flowforge.core.model.ExecutionMode.*;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(15)
class WorkflowQueueTest {
    private final WorkflowDefinition definition = new WorkflowDefinition(
            "order", "Order", List.of(new TaskDefinition("A", "Receive", "LOG")));

    private WorkflowExecution fresh() { return new WorkflowExecution(definition); }

    @Test void rejectsInvalidCapacity() {
        assertThrows(IllegalArgumentException.class, () -> new WorkflowQueue(0));
        assertThrows(IllegalArgumentException.class, () -> new WorkflowQueue(-1));
    }

    @Test void rejectsMissingArgumentsWithoutConsumingSpace() {
        var queue = new WorkflowQueue(1);
        assertThrows(NullPointerException.class, () -> queue.offer(null, AUTO));
        assertThrows(NullPointerException.class, () -> queue.offer(fresh(), null));
        assertEquals(0, queue.stats().waiting());
    }

    @Test void preservesFifoIdentityAndMode() throws Exception {
        var queue = new WorkflowQueue(2);
        var first = fresh();
        var second = fresh();
        assertEquals(ACCEPTED, queue.offer(first, SEQUENTIAL));
        assertEquals(ACCEPTED, queue.offer(second, PARALLEL));
        try (var lease = queue.take().orElseThrow()) {
            assertSame(first, lease.entry().execution());
            assertEquals(SEQUENTIAL, lease.entry().mode());
            assertEquals(WorkflowStatus.PENDING, first.getStatus());
        }
        try (var lease = queue.take().orElseThrow()) {
            assertSame(second, lease.entry().execution());
            assertEquals(PARALLEL, lease.entry().mode());
        }
        assertEquals(new WorkflowQueue.Stats(2, 0, 0, false), queue.stats());
    }

    @Test void rejectsFullQueueAndFreesWaitingSlotOnTake() throws Exception {
        var queue = new WorkflowQueue(1);
        var second = fresh();
        assertEquals(ACCEPTED, queue.offer(fresh(), AUTO));
        assertEquals(FULL, queue.offer(second, AUTO));
        try (var lease = queue.take().orElseThrow()) {
            assertEquals(AUTO, lease.entry().mode());
            assertEquals(ACCEPTED, queue.offer(second, AUTO));
            assertEquals(new WorkflowQueue.Stats(1, 1, 1, false), queue.stats());
        }
    }

    @Test void duplicateChecksUseUuidEvenWhenFullOrActive() throws Exception {
        var queue = new WorkflowQueue(1);
        var run = fresh();
        var copy = WorkflowExecution.restore(run.getExecutionId(), definition,
                fresh().getTaskExecutions(), run.getCreatedAt(), WorkflowStatus.PENDING,
                null, null, null);
        assertEquals(ACCEPTED, queue.offer(run, AUTO));
        assertEquals(DUPLICATE, queue.offer(copy, PARALLEL));
        try (var lease = queue.take().orElseThrow()) {
            assertEquals(DUPLICATE, queue.offer(copy, AUTO));
            assertTrue(queue.removeWaiting(run.getExecutionId()).isEmpty());
        }
    }

    @Test void rejectsRunningAndTerminalWorkflows() {
        var queue = new WorkflowQueue(1);
        var run = fresh();
        run.start();
        assertEquals(NOT_PENDING, queue.offer(run, AUTO));
        run.fail("Stopped");
        assertEquals(NOT_PENDING, queue.offer(run, AUTO));
        assertEquals(0, queue.stats().waiting());
    }

    @Test void removesOnlyWaitingEntry() {
        var queue = new WorkflowQueue(1);
        var run = fresh();
        queue.offer(run, AUTO);
        assertSame(run, queue.removeWaiting(run.getExecutionId()).orElseThrow().execution());
        assertTrue(queue.removeWaiting(run.getExecutionId()).isEmpty());
        assertEquals(ACCEPTED, queue.offer(fresh(), AUTO));
    }

    @Test void staleLeaseCannotReleaseNewClaim() throws Exception {
        var queue = new WorkflowQueue(1);
        var run = fresh();
        queue.offer(run, AUTO);
        var old = queue.take().orElseThrow();
        old.close();
        assertEquals(ACCEPTED, queue.offer(run, AUTO));
        try (var current = queue.take().orElseThrow()) {
            old.close();
            assertEquals(1, queue.stats().active());
            assertEquals(DUPLICATE, queue.offer(run, AUTO));
        }
        assertEquals(0, queue.stats().active());
    }

    @Test void closesAdmissionAndDrainsWaitingEntries() throws Exception {
        var queue = new WorkflowQueue(1);
        var run = fresh();
        queue.offer(run, AUTO);
        queue.close();
        queue.close();
        assertEquals(CLOSED, queue.offer(fresh(), AUTO));
        try (var lease = queue.take().orElseThrow()) {
            assertSame(run, lease.entry().execution());
        }
        assertTrue(queue.take().isEmpty());
        assertTrue(queue.stats().closed());
    }

    @Test void shutdownReleasesIdleConsumers() throws Exception {
        var queue = new WorkflowQueue(1);
        var ready = new CountDownLatch(3);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var jobs = new ArrayList<Future<Boolean>>();
            for (int i = 0; i < 3; i++) {
                jobs.add(pool.submit(() -> {
                    ready.countDown();
                    return queue.take().isEmpty();
                }));
            }
            try { assertTrue(ready.await(3, TimeUnit.SECONDS)); }
            finally { queue.close(); }
            for (var job : jobs) assertTrue(job.get(3, TimeUnit.SECONDS));
        }
    }

    @Test void interruptedConsumerDoesNotLoseWork() throws Exception {
        var queue = new WorkflowQueue(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var job = pool.submit(() -> {
                Thread.currentThread().interrupt();
                assertThrows(InterruptedException.class, queue::take);
                return true;
            });
            assertTrue(job.get(3, TimeUnit.SECONDS));
        }
        assertEquals(ACCEPTED, queue.offer(fresh(), AUTO));
    }

    @Test void onlyOneConcurrentSubmissionOfSameIdWins() throws Exception {
        var same = fresh();
        assertEquals(1, race(new WorkflowQueue(8), () -> same, DUPLICATE));
    }

    @Test void concurrentProducersCannotExceedCapacity() throws Exception {
        var queue = new WorkflowQueue(5);
        assertEquals(5, race(queue, this::fresh, FULL));
        assertEquals(5, queue.stats().waiting());
    }

    private int race(WorkflowQueue queue, Callable<WorkflowExecution> source,
                     WorkflowQueue.Admission rejection) throws Exception {
        var gate = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var results = new ArrayList<Future<WorkflowQueue.Admission>>();
            for (int i = 0; i < 32; i++) {
                results.add(pool.submit(() -> {
                    gate.await();
                    return queue.offer(source.call(), AUTO);
                }));
            }
            gate.countDown();
            int accepted = 0;
            for (var result : results) {
                var outcome = result.get(3, TimeUnit.SECONDS);
                if (outcome == ACCEPTED) accepted++;
                else assertEquals(rejection, outcome);
            }
            return accepted;
        }
    }
}
