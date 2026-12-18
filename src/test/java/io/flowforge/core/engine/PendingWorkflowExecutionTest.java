package io.flowforge.core.engine;

import io.flowforge.core.executor.TaskExecutor;
import io.flowforge.core.executor.TaskExecutorRegistry;
import io.flowforge.core.model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(20)
class PendingWorkflowExecutionTest {
    private final AtomicInteger calls = new AtomicInteger();
    private final TaskExecutorRegistry registry = new TaskExecutorRegistry(List.of(new TaskExecutor() {
        @Override public String getType() { return "PROBE"; }
        @Override public Object execute(TaskDefinition task) {
            calls.incrementAndGet();
            if (task.id().equals("fail")) throw new IllegalArgumentException("expected failure");
            return task.id();
        }
    }));
    private final WorkflowEngine sequential = new WorkflowEngine(registry);
    private final ParallelDagScheduler parallel = new ParallelDagScheduler(registry, 2);

    private WorkflowDefinition dag(String root) {
        return new WorkflowDefinition("wf", "Pending DAG", List.of(
                new TaskDefinition("child", "Child", "PROBE", List.of(root)),
                new TaskDefinition(root, "Root", "PROBE")));
    }

    private void verifyIdentity(boolean useParallel) throws Exception {
        var run = new WorkflowExecution(dag("root"));
        var id = run.getExecutionId();
        var created = run.getCreatedAt();
        var tasks = run.getTaskExecutions();
        var ids = tasks.stream().map(TaskExecution::getExecutionId).toList();
        var result = useParallel ? parallel.executePending(run) : sequential.executePending(run);
        assertSame(run, result);
        assertEquals(id, result.getExecutionId());
        assertEquals(created, result.getCreatedAt());
        assertEquals(WorkflowStatus.COMPLETED, result.getStatus());
        assertNotNull(result.getStartedAt());
        assertNotNull(result.getCompletedAt());
        assertEquals(ids, result.getTaskExecutions().stream().map(TaskExecution::getExecutionId).toList());
        for (int i = 0; i < tasks.size(); i++) {
            assertSame(tasks.get(i), result.getTaskExecutions().get(i));
            assertEquals(TaskStatus.COMPLETED, tasks.get(i).getStatus());
            assertEquals(1, tasks.get(i).getAttemptCount());
        }
        assertEquals(2, calls.get());
    }

    @Test void sequentialPreservesIdentity() throws Exception { verifyIdentity(false); }
    @Test void parallelPreservesIdentity() throws Exception { verifyIdentity(true); }

    @Test void restoredPendingExecutionKeepsAssignedId() throws Exception {
        var original = new WorkflowExecution(dag("root"));
        UUID assigned = UUID.randomUUID();
        var loaded = WorkflowExecution.restore(assigned, original.getDefinition(),
                original.getTaskExecutions(), original.getCreatedAt(), WorkflowStatus.PENDING,
                null, null, null);
        assertEquals(assigned, parallel.executePending(loaded).getExecutionId());
        assertEquals(WorkflowStatus.COMPLETED, loaded.getStatus());
    }

    @Test void sequentialFailureSkipsChildAndCannotBeReplayed() {
        var run = sequential.executePending(new WorkflowExecution(dag("fail")));
        assertEquals(WorkflowStatus.FAILED, run.getStatus());
        assertEquals(TaskStatus.SKIPPED, run.getTaskExecutions().getFirst().getStatus());
        assertThrows(IllegalStateException.class, () -> parallel.executePending(run));
        assertEquals(1, calls.get());
    }

    @Test void parallelFailureSkipsChildAndCannotBeReplayed() throws Exception {
        var run = parallel.executePending(new WorkflowExecution(dag("fail")));
        assertEquals(WorkflowStatus.FAILED, run.getStatus());
        assertEquals(TaskStatus.SKIPPED, run.getTaskExecutions().getFirst().getStatus());
        assertThrows(IllegalStateException.class, () -> sequential.executePending(run));
        assertEquals(1, calls.get());
    }

    @Test void rejectsRunningExecution() {
        var run = new WorkflowExecution(dag("root"));
        run.start();
        assertThrows(IllegalStateException.class, () -> sequential.executePending(run));
        assertThrows(IllegalStateException.class, () -> parallel.executePending(run));
        assertEquals(WorkflowStatus.RUNNING, run.getStatus());
        assertEquals(0, calls.get());
    }

    @Test void rejectsCompletedExecution() {
        var run = sequential.execute(dag("root"));
        assertThrows(IllegalStateException.class, () -> parallel.executePending(run));
        assertThrows(IllegalStateException.class, () -> sequential.executePending(run));
        assertEquals(2, calls.get());
    }

    @Test void rejectsPartiallyStartedWorkflowBeforeRunningAnyOtherTask() {
        var run = new WorkflowExecution(dag("root"));
        run.getTaskExecutions().getFirst().start();
        assertThrows(IllegalStateException.class, () -> sequential.executePending(run));
        assertThrows(IllegalStateException.class, () -> parallel.executePending(run));
        assertEquals(WorkflowStatus.PENDING, run.getStatus());
        assertNull(run.getStartedAt());
        assertEquals(0, calls.get());
    }

    @Test void invalidGraphIsRejectedBeforeClaim() {
        var def = new WorkflowDefinition("wf", "Invalid", List.of(
                new TaskDefinition("a", "A", "PROBE", List.of("missing"))));
        var run = new WorkflowExecution(def);
        assertThrows(IllegalArgumentException.class, () -> sequential.executePending(run));
        assertThrows(IllegalArgumentException.class, () -> parallel.executePending(run));
        assertEquals(WorkflowStatus.PENDING, run.getStatus());
        assertNull(run.getStartedAt());
        assertEquals(0, calls.get());
    }

    @Test void definitionEntryPointsStillAllocateFreshIds() throws Exception {
        var def = dag("root");
        var a = sequential.execute(def);
        var b = parallel.execute(def);
        assertNotEquals(a.getExecutionId(), b.getExecutionId());
        assertEquals(WorkflowStatus.COMPLETED, a.getStatus());
        assertEquals(WorkflowStatus.COMPLETED, b.getStatus());
        assertEquals(4, calls.get());
    }

    @Test void concurrentCoordinatorsOnlyRunTheDagOnce() throws Exception {
        var run = new WorkflowExecution(dag("root"));
        var barrier = new CountDownLatch(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(() -> compete(run, barrier, false));
            var second = pool.submit(() -> compete(run, barrier, true));
            assertNotEquals(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
        }
        assertEquals(WorkflowStatus.COMPLETED, run.getStatus());
        assertEquals(2, calls.get());
    }

    private boolean compete(WorkflowExecution run, CountDownLatch barrier, boolean useParallel)
            throws Exception {
        barrier.countDown();
        assertTrue(barrier.await(5, TimeUnit.SECONDS));
        try {
            if (useParallel) parallel.executePending(run);
            else sequential.executePending(run);
            return true;
        } catch (IllegalStateException rejected) {
            return false;
        }
    }
}
