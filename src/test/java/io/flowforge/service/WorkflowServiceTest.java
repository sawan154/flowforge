package io.flowforge.service;

import io.flowforge.core.engine.WorkflowEngine;
import io.flowforge.core.executor.LogTaskExecutor;
import io.flowforge.core.executor.TaskExecutorRegistry;
import io.flowforge.core.exception.*;
import io.flowforge.core.model.*;
import io.flowforge.repository.memory.*;
import io.flowforge.core.engine.ExecutionStrategySelector;
import io.flowforge.core.engine.ParallelDagScheduler;
import io.flowforge.core.graph.WorkflowValidator;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class WorkflowServiceTest {

    private WorkflowService service;

    @BeforeEach
    void setUp() {

        var registry = new TaskExecutorRegistry(
                List.of(new LogTaskExecutor())
        );

        var validator = new WorkflowValidator();

        var selector
                = new ExecutionStrategySelector(validator);

        var scheduler
                = new ParallelDagScheduler(registry, 4);

        service = new WorkflowService(
                new InMemoryWorkflowRepository(),
                new InMemoryExecutionRepository(),
                new WorkflowEngine(registry),
                validator,
                scheduler,
                selector
        );
    }

    private WorkflowDefinition createDefinition() {

        return new WorkflowDefinition(
                "w1",
                "Test Workflow",
                List.of(
                        new TaskDefinition(
                                "t1", "First Task", "LOG"),
                        new TaskDefinition(
                                "t2", "Second Task", "LOG")
                ));
    }

    @Test
    void shouldCreateWorkflow() {

        var definition = createDefinition();

        service.createWorkflow(definition);

        assertEquals(
                definition,
                service.getWorkflow("w1"));
    }

    @Test
    void shouldRejectDuplicateWorkflow() {

        service.createWorkflow(createDefinition());

        assertThrows(
                ResourceAlreadyExistsException.class,
                () -> service.createWorkflow(
                        createDefinition()));
    }

    @Test
    void shouldRejectMissingWorkflow() {

        assertThrows(
                ResourceNotFoundException.class,
                () -> service.getWorkflow("missing"));
    }

    @Test
    void shouldListWorkflows() {

        service.createWorkflow(createDefinition());

        assertEquals(
                1,
                service.getAllWorkflows().size());
    }

    @Test
    void shouldExecuteAndStoreWorkflow() {

        service.createWorkflow(createDefinition());

        var execution
                = service.executeWorkflow("w1");

        assertEquals(
                WorkflowStatus.COMPLETED,
                execution.getStatus());

        var stored = service.getExecution(
                execution.getExecutionId());

        assertEquals(
                execution.getExecutionId(),
                stored.getExecutionId());
    }

    @Test
    void shouldMaintainExecutionHistory() {

        service.createWorkflow(createDefinition());

        var first = service.executeWorkflow("w1");
        var second = service.executeWorkflow("w1");

        assertNotEquals(
                first.getExecutionId(),
                second.getExecutionId());

        assertEquals(
                2,
                service.getWorkflowExecutions("w1").size());
    }

    @Test
    void shouldRejectMissingExecution() {

        assertThrows(
                ResourceNotFoundException.class,
                () -> service.getExecution(
                        UUID.randomUUID()));
    }

    @Test
    void shouldDeleteWorkflow() {

        service.createWorkflow(createDefinition());

        service.deleteWorkflow("w1");

        assertTrue(
                service.getAllWorkflows().isEmpty());

        assertThrows(
                ResourceNotFoundException.class,
                () -> service.getWorkflow("w1"));
    }

    @Test
    void shouldRejectDeletingMissingWorkflow() {

        assertThrows(
                ResourceNotFoundException.class,
                () -> service.deleteWorkflow("missing"));
    }

    @Test
    void shouldStoreFailedExecution() {

        var definition = new WorkflowDefinition(
                "failed-workflow",
                "Failure Test",
                List.of(
                        new TaskDefinition(
                                "t1", "Unsupported", "UNKNOWN")
                ));

        service.createWorkflow(definition);

        var execution
                = service.executeWorkflow("failed-workflow");

        assertEquals(
                WorkflowStatus.FAILED,
                execution.getStatus());

        assertEquals(
                WorkflowStatus.FAILED,
                service.getExecution(
                        execution.getExecutionId())
                        .getStatus());
    }
}
