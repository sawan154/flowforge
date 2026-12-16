package io.flowforge.core.model;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(30)
class ExecutionThreadSafetyTest {

    private TaskExecution createTask() {

        return new TaskExecution(
                new TaskDefinition(
                        "A",
                        "Test Task",
                        "LOG"
                )
        );
    }

    private WorkflowExecution createWorkflow() {

        return new WorkflowExecution(
                new WorkflowDefinition(
                        "workflow",
                        "Concurrent Workflow",
                        List.of(
                                new TaskDefinition(
                                        "A", "First", "LOG"
                                ),
                                new TaskDefinition(
                                        "B", "Second", "LOG"
                                )
                        )
                )
        );
    }

    @Test
    void shouldAllowOnlyOneConcurrentTaskStart()
            throws Exception {

        TaskExecution task = createTask();

        try (var executor =
                     Executors.newVirtualThreadPerTaskExecutor()) {

            CountDownLatch start =
                    new CountDownLatch(1);

            List<Future<Boolean>> futures =
                    new ArrayList<>();

            for (int i = 0; i < 100; i++) {

                futures.add(executor.submit(() -> {

                    start.await();

                    return task.tryStart();
                }));
            }

            start.countDown();

            int successfulStarts = 0;

            for (Future<Boolean> future : futures) {

                if (future.get(5, TimeUnit.SECONDS)) {
                    successfulStarts++;
                }
            }

            assertEquals(1, successfulStarts);
            assertEquals(TaskStatus.RUNNING, task.getStatus());
        }
    }

    @Test
    void shouldAllowOnlyOneConcurrentWorkflowStart()
            throws Exception {

        WorkflowExecution workflow = createWorkflow();

        try (var executor =
                     Executors.newVirtualThreadPerTaskExecutor()) {

            CountDownLatch start =
                    new CountDownLatch(1);

            List<Future<Boolean>> futures =
                    new ArrayList<>();

            for (int i = 0; i < 100; i++) {

                futures.add(executor.submit(() -> {

                    start.await();

                    return workflow.tryStart();
                }));
            }

            start.countDown();

            int successfulStarts = 0;

            for (Future<Boolean> future : futures) {

                if (future.get(5, TimeUnit.SECONDS)) {
                    successfulStarts++;
                }
            }

            assertEquals(1, successfulStarts);

            assertEquals(
                    WorkflowStatus.RUNNING,
                    workflow.getStatus()
            );
        }
    }

    @Test
    void shouldPreventDuplicateCompletion()
            throws Exception {

        TaskExecution task = createTask();

        task.start();

        try (var executor =
                     Executors.newVirtualThreadPerTaskExecutor()) {

            List<Future<Boolean>> futures =
                    new ArrayList<>();

            for (int i = 0; i < 100; i++) {

                futures.add(executor.submit(() -> {

                    try {

                        task.complete("Success");

                        return true;

                    } catch (IllegalStateException exception) {

                        return false;
                    }
                }));
            }

            int completed = 0;

            for (Future<Boolean> future : futures) {

                if (future.get(5, TimeUnit.SECONDS)) {
                    completed++;
                }
            }

            assertEquals(1, completed);
            assertEquals(TaskStatus.COMPLETED, task.getStatus());
        }
    }

    @Test
    void shouldResolveConcurrentSuccessAndFailure()
            throws Exception {

        TaskExecution task = createTask();

        task.start();

        try (var executor =
                     Executors.newVirtualThreadPerTaskExecutor()) {

            CountDownLatch start =
                    new CountDownLatch(1);

            Future<Boolean> success =
                    executor.submit(() -> {

                        start.await();

                        try {
                            task.complete("Success");
                            return true;
                        } catch (IllegalStateException exception) {
                            return false;
                        }
                    });

            Future<Boolean> failure =
                    executor.submit(() -> {

                        start.await();

                        try {
                            task.fail("Failure");
                            return true;
                        } catch (IllegalStateException exception) {
                            return false;
                        }
                    });

            start.countDown();

            assertNotEquals(
                    success.get(5, TimeUnit.SECONDS),
                    failure.get(5, TimeUnit.SECONDS)
            );

            assertTrue(task.isTerminal());

            TaskExecutionSnapshot snapshot =
                    task.snapshot();

            if (snapshot.status() == TaskStatus.COMPLETED) {

                assertEquals("Success", snapshot.result());
                assertNull(snapshot.errorMessage());

            } else {

                assertEquals(TaskStatus.FAILED, snapshot.status());
                assertEquals("Failure", snapshot.errorMessage());
                assertNull(snapshot.result());
            }
        }
    }

    @Test
    void shouldPreventStartingCompletedTask() {

        TaskExecution task = createTask();

        task.start();
        task.complete("Done");

        assertFalse(task.tryStart());
    }

    @Test
    void shouldPreventStartingFailedTask() {

        TaskExecution task = createTask();

        task.start();
        task.fail("Failure");

        assertFalse(task.tryStart());
        assertTrue(task.isTerminal());
    }

    @Test
    void shouldPreventStartingSkippedTask() {

        TaskExecution task = createTask();

        task.skip();

        assertFalse(task.tryStart());
        assertTrue(task.isTerminal());
    }

    @Test
    void shouldIdentifyNonTerminalTask() {

        TaskExecution task = createTask();

        assertFalse(task.isTerminal());

        task.start();

        assertFalse(task.isTerminal());
    }

    @Test
    void shouldCaptureTaskSnapshot() {

        TaskExecution task = createTask();

        task.start();
        task.complete("Result");

        TaskExecutionSnapshot snapshot =
                task.snapshot();

        assertEquals(
                task.getExecutionId(),
                snapshot.executionId()
        );

        assertEquals(
                TaskStatus.COMPLETED,
                snapshot.status()
        );

        assertEquals("Result", snapshot.result());
        assertNotNull(snapshot.startedAt());
        assertNotNull(snapshot.completedAt());
    }

    @Test
    void shouldPreservePreviousSnapshot() {

        TaskExecution task = createTask();

        TaskExecutionSnapshot before = task.snapshot();

        task.start();
        task.complete("Done");

        TaskExecutionSnapshot after = task.snapshot();

        assertEquals(TaskStatus.PENDING, before.status());
        assertEquals(TaskStatus.COMPLETED, after.status());

        assertNull(before.result());
        assertEquals("Done", after.result());
    }

    @Test
    void shouldCaptureWorkflowSnapshot() {

        WorkflowExecution workflow = createWorkflow();

        workflow.start();

        WorkflowExecutionSnapshot snapshot =
                workflow.snapshot();

        assertEquals(
                WorkflowStatus.RUNNING,
                snapshot.status()
        );

        assertEquals(2, snapshot.tasks().size());
        assertNotNull(snapshot.startedAt());
    }

    @Test
    void shouldProtectWorkflowSnapshotTaskList() {

        WorkflowExecution workflow = createWorkflow();

        WorkflowExecutionSnapshot snapshot =
                workflow.snapshot();

        assertThrows(
                UnsupportedOperationException.class,
                () -> snapshot.tasks().clear()
        );
    }

    @Test
    void shouldDetectAllTerminalTasks() {

        WorkflowExecution workflow = createWorkflow();

        workflow.start();

        assertFalse(workflow.allTasksTerminal());

        for (TaskExecution task :
                workflow.getTaskExecutions()) {

            task.start();
            task.complete("Success");
        }

        assertTrue(workflow.allTasksTerminal());

        workflow.complete();

        assertTrue(workflow.isTerminal());
    }

    @Test
    void shouldSupportConcurrentIndependentTasks()
            throws Exception {

        WorkflowExecution workflow = createWorkflow();

        workflow.start();

        try (var executor =
                     Executors.newVirtualThreadPerTaskExecutor()) {

            List<Future<?>> futures =
                    new ArrayList<>();

            for (TaskExecution task :
                    workflow.getTaskExecutions()) {

                futures.add(executor.submit(() -> {

                    task.start();

                    task.complete(
                            task.getDefinition().id()
                    );
                }));
            }

            for (Future<?> future : futures) {
                future.get(5, TimeUnit.SECONDS);
            }

            workflow.complete();

            assertEquals(
                    WorkflowStatus.COMPLETED,
                    workflow.getStatus()
            );

            assertTrue(workflow.allTasksTerminal());
        }
    }

    @Test
    void shouldPreventDuplicateWorkflowCompletion()
            throws Exception {

        WorkflowExecution workflow = createWorkflow();

        workflow.start();

        for (TaskExecution task :
                workflow.getTaskExecutions()) {

            task.start();
            task.complete("Done");
        }

        try (var executor =
                     Executors.newVirtualThreadPerTaskExecutor()) {

            List<Future<Boolean>> futures =
                    new ArrayList<>();

            for (int i = 0; i < 50; i++) {

                futures.add(executor.submit(() -> {

                    try {

                        workflow.complete();
                        return true;

                    } catch (IllegalStateException exception) {

                        return false;
                    }
                }));
            }

            int successes = 0;

            for (Future<Boolean> future : futures) {

                if (future.get(5, TimeUnit.SECONDS)) {
                    successes++;
                }
            }

            assertEquals(1, successes);
            assertTrue(workflow.isTerminal());
        }
    }
}