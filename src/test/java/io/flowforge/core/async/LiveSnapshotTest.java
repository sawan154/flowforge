package io.flowforge.core.async;

import io.flowforge.core.model.*;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LiveSnapshotTest {
    private final WorkflowQueue queue = new WorkflowQueue(2);
    private WorkflowExecution submit() {
        var run = new WorkflowExecution(new WorkflowDefinition("wf", "Test",
                List.of(new TaskDefinition("a", "Step", "LOG"))));
        assertEquals(WorkflowQueue.Admission.ACCEPTED, queue.offer(run, ExecutionMode.AUTO));
        return run;
    }

    @Test void waitingIsNotActive() {
        var run = submit();
        assertTrue(queue.activeSnapshot(run.getExecutionId()).isEmpty());
    }

    @Test void unknownIdIsAbsent() {
        assertTrue(queue.activeSnapshot(UUID.randomUUID()).isEmpty());
    }

    @Test void rejectsNullId() {
        assertThrows(NullPointerException.class, () -> queue.activeSnapshot(null));
    }

    @Test void releasingLeaseRemovesLiveEntry() throws Exception {
        var id = submit().getExecutionId();
        try (var lease = queue.take().orElseThrow()) {
            assertEquals(WorkflowStatus.PENDING, queue.activeSnapshot(id).orElseThrow().status());
        }
        assertTrue(queue.activeSnapshot(id).isEmpty());
    }

    @Test void earlierSnapshotIsStableAfterCompletion() throws Exception {
        var run = submit();
        var id = run.getExecutionId();
        try (var lease = queue.take().orElseThrow()) {
            run.start();
            var task = run.getTaskExecutions().get(0);
            task.start();
            var before = queue.activeSnapshot(id).orElseThrow();
            task.complete("ok");
            run.complete();
            var after = queue.activeSnapshot(id).orElseThrow();
            assertEquals(WorkflowStatus.RUNNING, before.status());
            assertEquals(TaskStatus.RUNNING, before.tasks().get(0).status());
            assertEquals(WorkflowStatus.COMPLETED, after.status());
            assertEquals("ok", after.tasks().get(0).result());
        }
    }

    @Test void closingQueuePreservesIndependentActiveEntriesUntilRelease() throws Exception {
        var a = submit();
        var b = submit();
        try (var first = queue.take().orElseThrow(); var second = queue.take().orElseThrow()) {
            queue.close();
            a.start();
            assertEquals(WorkflowStatus.RUNNING, queue.activeSnapshot(a.getExecutionId()).orElseThrow().status());
            first.close();
            assertTrue(queue.activeSnapshot(a.getExecutionId()).isEmpty());
            assertEquals(WorkflowStatus.PENDING, queue.activeSnapshot(b.getExecutionId()).orElseThrow().status());
        }
        assertEquals(0, queue.stats().active());
    }
}
