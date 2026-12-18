package io.flowforge.core.async;

import io.flowforge.core.model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static io.flowforge.core.async.WorkflowQueue.Admission.*;
import static io.flowforge.core.model.ExecutionMode.AUTO;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(15)
class QueuePublicationTest {
    private final WorkflowQueue queue = new WorkflowQueue(1);
    private WorkflowExecution fresh() {
        return new WorkflowExecution(new WorkflowDefinition("wf", "Order",
                List.of(new TaskDefinition("A", "Receive", "LOG"))));
    }

    @Test void fullAndClosedQueuesNeverInvokeSave() {
        var writes = new AtomicInteger();
        queue.offer(fresh(), AUTO);
        assertEquals(FULL, queue.offerAfterSave(fresh(), AUTO, writes::incrementAndGet));
        queue.close();
        assertEquals(CLOSED, queue.offerAfterSave(fresh(), AUTO, writes::incrementAndGet));
        assertEquals(0, writes.get());
    }

    @Test void failedSaveFreesSlotAndDoesNotPublish() {
        assertThrows(IllegalStateException.class, () -> queue.offerAfterSave(fresh(), AUTO,
                () -> { throw new IllegalStateException("Simulated write failure"); }));
        assertEquals(0, queue.stats().waiting());
        assertEquals(0, queue.reservations());
        assertEquals(ACCEPTED, queue.offer(fresh(), AUTO));
    }

    @Test void reservesWithoutPublishingOrHoldingQueueLock() throws Exception {
        var run = fresh();
        var saving = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var result = pool.submit(() -> queue.offerAfterSave(run, AUTO, () -> {
                saving.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Timeout");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }));
            try {
                assertTrue(saving.await(3, TimeUnit.SECONDS));
                assertEquals(1, queue.reservations());
                assertEquals(0, queue.stats().waiting());
                assertEquals(DUPLICATE, queue.offer(run, AUTO));
                assertEquals(FULL, queue.offer(fresh(), AUTO));
                queue.close();
                var worker = pool.submit(queue::take);
                try {
                    assertThrows(TimeoutException.class, () -> worker.get(100, TimeUnit.MILLISECONDS));
                } finally {
                    release.countDown();
                }
                assertEquals(ACCEPTED, result.get(3, TimeUnit.SECONDS));
                try (var lease = worker.get(3, TimeUnit.SECONDS).orElseThrow()) {
                    assertSame(run, lease.entry().execution());
                }
                assertTrue(queue.take().isEmpty());
            } finally {
                release.countDown();
            }
        }
    }

    @Test void closeDuringFailedSaveLeavesNothingToDrain() throws Exception {
        assertThrows(IllegalStateException.class, () -> queue.offerAfterSave(fresh(), AUTO, () -> {
            queue.close();
            throw new IllegalStateException("Simulated failure");
        }));
        assertTrue(queue.take().isEmpty());
    }
}
