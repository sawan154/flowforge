package io.flowforge.core.async;

import io.flowforge.core.engine.ParallelDagScheduler;
import io.flowforge.core.engine.WorkflowEngine;
import io.flowforge.core.executor.TaskExecutor;
import io.flowforge.core.executor.TaskExecutorRegistry;
import io.flowforge.core.model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(20)
class WorkflowCancellationTest {
    private final WorkflowQueue queue = new WorkflowQueue(1);
    private WorkflowExecution submit() {
        var run = new WorkflowExecution(new WorkflowDefinition("wf", "Order", List.of(
                new TaskDefinition("a", "Receive", "BLOCK"),
                new TaskDefinition("b", "Finish", "BLOCK", List.of("a")))));
        assertEquals(WorkflowQueue.Admission.ACCEPTED, queue.offer(run, ExecutionMode.AUTO));
        return run;
    }

    @Test void queuedCancellationPreservesIdsAndFreesSlot() {
        var run = submit();
        var saved = new AtomicReference<WorkflowExecution>();
        assertEquals(WorkflowQueue.Cancellation.SAVED, queue.cancel(run.getExecutionId(), saved::set));
        assertEquals(WorkflowStatus.CANCELLED, saved.get().getStatus());
        assertEquals(run.getExecutionId(), saved.get().getExecutionId());
        assertNull(saved.get().getStartedAt());
        assertNotNull(saved.get().getCompletedAt());
        assertEquals(run.getTaskExecutions().get(0).getExecutionId(),
                saved.get().getTaskExecutions().get(0).getExecutionId());
        assertTrue(saved.get().getTaskExecutions().stream().allMatch(t -> t.getStatus() == TaskStatus.SKIPPED));
        assertEquals(0, queue.stats().waiting());
        submit();
    }

    @Test void failedWriteRestoresWaitingExecution() throws Exception {
        var run = submit();
        assertThrows(IllegalStateException.class, () -> queue.cancel(run.getExecutionId(), copy -> {
            throw new IllegalStateException("Write failed");
        }));
        assertEquals(0, queue.reservations());
        assertEquals(1, queue.stats().waiting());
        try (var lease = queue.take().orElseThrow()) {
            assertSame(run, lease.entry().execution());
            assertEquals(WorkflowStatus.PENDING, run.getStatus());
        }
    }

    @Test void missingIdDoesNotWrite() {
        assertEquals(WorkflowQueue.Cancellation.INACTIVE, queue.cancel(UUID.randomUUID(),
                copy -> { throw new AssertionError(); }));
    }

    @Test void completedWorkflowCannotBeCancelled() throws Exception {
        var run = submit();
        try (var lease = queue.take().orElseThrow()) {
            run.start();
            for (var t : run.getTaskExecutions()) {
                t.start();
                t.complete("ok");
            }
            run.complete();
            assertEquals(WorkflowQueue.Cancellation.INACTIVE, queue.cancel(run.getExecutionId(), x -> {}));
            assertEquals(WorkflowStatus.COMPLETED, run.getStatus());
        }
    }

    @Test void cancellationBeforeEngineStartPreventsExecution() throws Exception {
        var run = submit();
        try (var lease = queue.take().orElseThrow()) {
            assertEquals(WorkflowQueue.Cancellation.REQUESTED, queue.cancel(run.getExecutionId(), x -> {}));
            new WorkflowEngine(new TaskExecutorRegistry(List.of())).executePending(run);
            assertEquals(WorkflowStatus.CANCELLED, run.getStatus());
            assertTrue(run.getTaskExecutions().stream().allMatch(t -> t.getStatus() == TaskStatus.SKIPPED));
        }
    }

    @Test void cancellationWinsBeforeFinalCommit() {
        var run = submit();
        run.start();
        assertTrue(run.requestCancellation());
        assertTrue(run.requestCancellation());
        run.complete();
        assertEquals(WorkflowStatus.CANCELLED, run.getStatus());
        assertTrue(!run.requestCancellation());
    }

    @Test void sequentialInterruptsAndSkipsDependent() throws Exception { interrupt(false); }
    @Test void parallelInterruptsAndSkipsDependent() throws Exception { interrupt(true); }

    private void interrupt(boolean parallel) throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var interrupted = new AtomicBoolean();
        var calls = new AtomicInteger();
        var registry = new TaskExecutorRegistry(List.of(new TaskExecutor() {
            public String getType() { return "BLOCK"; }
            public Object execute(TaskDefinition task) throws Exception {
                calls.incrementAndGet();
                entered.countDown();
                try {
                    release.await(8, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    interrupted.set(true);
                    throw new InterruptedException("Stopped");
                }
                return "done";
            }
        }));
        var run = submit();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor();
             var lease = queue.take().orElseThrow()) {
            var future = pool.submit(() -> {
                if (parallel) new ParallelDagScheduler(registry, 2).executePending(run);
                else new WorkflowEngine(registry).executePending(run);
                return Thread.currentThread().isInterrupted();
            });
            try {
                assertTrue(entered.await(4, TimeUnit.SECONDS));
                assertEquals(WorkflowQueue.Cancellation.REQUESTED, queue.cancel(run.getExecutionId(),
                        x -> { throw new AssertionError(); }));
                assertTrue(!future.get(4, TimeUnit.SECONDS));
                assertTrue(interrupted.get());
                assertEquals(1, calls.get());
                assertEquals(WorkflowStatus.CANCELLED, run.getStatus());
                assertEquals(TaskStatus.SKIPPED, run.getTaskExecutions().get(1).getStatus());
            } finally {
                release.countDown();
            }
        }
        assertEquals(0, queue.stats().active());
    }
}
