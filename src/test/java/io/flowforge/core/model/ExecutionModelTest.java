
package io.flowforge.core.model;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ExecutionModelTest {

    private TaskDefinition createTask() {
        return new TaskDefinition(
                "t1", "Process Payment", "PAYMENT");
    }

    private WorkflowDefinition createWorkflow() {
        return new WorkflowDefinition(
                "w1",
                "Order Processing",
                List.of(
                        createTask(),
                        new TaskDefinition(
                                "t2", "Send Email", "EMAIL")
                ));
    }

    @Test
    void shouldCreatePendingTaskExecution() {

        TaskExecution task = new TaskExecution(createTask());

        assertEquals(TaskStatus.PENDING, task.getStatus());
        assertNotNull(task.getExecutionId());
        assertNotNull(task.getCreatedAt());
        assertNull(task.getStartedAt());
    }

    @Test
    void shouldCompleteTaskSuccessfully() {

        TaskExecution task = new TaskExecution(createTask());

        task.start();
        task.complete("Payment successful");

        assertEquals(TaskStatus.COMPLETED, task.getStatus());
        assertEquals("Payment successful", task.getResult());
        assertNotNull(task.getStartedAt());
        assertNotNull(task.getCompletedAt());
    }

    @Test
    void shouldRecordTaskFailure() {

        TaskExecution task = new TaskExecution(createTask());

        task.start();
        task.fail("Payment declined");

        assertEquals(TaskStatus.FAILED, task.getStatus());
        assertEquals("Payment declined", task.getErrorMessage());
    }

    @Test
    void shouldRejectInvalidStateTransition() {

        TaskExecution task = new TaskExecution(createTask());

        assertThrows(
                IllegalStateException.class,
                () -> task.complete("Invalid result"));

        task.start();
        task.complete("Success");

        assertThrows(
                IllegalStateException.class,
                task::start);
    }

    @Test
    void shouldCreateIndependentExecutions() {

        WorkflowDefinition definition = createWorkflow();

        WorkflowExecution first =
                new WorkflowExecution(definition);

        WorkflowExecution second =
                new WorkflowExecution(definition);

        first.start();
        first.getTaskExecutions().get(0).start();

        assertNotEquals(
                first.getExecutionId(),
                second.getExecutionId());

        assertEquals(
                WorkflowStatus.PENDING,
                second.getStatus());

        assertEquals(
                TaskStatus.PENDING,
                second.getTaskExecutions().get(0).getStatus());
    }

    @Test
    void shouldCompleteWorkflow() {

        WorkflowExecution workflow =
                new WorkflowExecution(createWorkflow());

        workflow.start();

        for (TaskExecution task : workflow.getTaskExecutions()) {
            task.start();
            task.complete("Success");
        }

        workflow.complete();

        assertEquals(
                WorkflowStatus.COMPLETED,
                workflow.getStatus());

        assertNotNull(workflow.getCompletedAt());
    }

    @Test
    void shouldRejectPrematureWorkflowCompletion() {

        WorkflowExecution workflow =
                new WorkflowExecution(createWorkflow());

        workflow.start();

        assertThrows(
                IllegalStateException.class,
                workflow::complete);
    }

    @Test
    void shouldSkipRemainingTasksAfterFailure() {

        WorkflowExecution workflow =
                new WorkflowExecution(createWorkflow());

        workflow.start();

        TaskExecution first =
                workflow.getTaskExecutions().get(0);

        first.start();
        first.fail("Payment declined");

        workflow.fail("Payment task failed");

        assertEquals(
                WorkflowStatus.FAILED,
                workflow.getStatus());

        assertEquals(
                TaskStatus.FAILED,
                first.getStatus());

        assertEquals(
                TaskStatus.SKIPPED,
                workflow.getTaskExecutions().get(1).getStatus());
    }
}
