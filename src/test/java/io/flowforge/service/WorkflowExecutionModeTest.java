package io.flowforge.service;

import io.flowforge.core.engine.ExecutionStrategySelector;
import io.flowforge.core.engine.ParallelDagScheduler;
import io.flowforge.core.engine.WorkflowEngine;

import io.flowforge.core.exception.ResourceNotFoundException;
import io.flowforge.core.exception.WorkflowInterruptedException;

import io.flowforge.core.executor.LogTaskExecutor;
import io.flowforge.core.executor.TaskExecutorRegistry;

import io.flowforge.core.graph.WorkflowValidator;

import io.flowforge.core.model.ExecutionMode;
import io.flowforge.core.model.TaskDefinition;
import io.flowforge.core.model.WorkflowDefinition;
import io.flowforge.core.model.WorkflowStatus;

import io.flowforge.repository.memory.InMemoryExecutionRepository;
import io.flowforge.repository.memory.InMemoryWorkflowRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WorkflowExecutionModeTest {

    private WorkflowService service;

    private WorkflowEngine engine;

    private ParallelDagScheduler scheduler;

    private InMemoryExecutionRepository executionRepository;

    @BeforeEach
    void setUp() {

        var registry = new TaskExecutorRegistry(
                List.of(new LogTaskExecutor())
        );

        var validator = new WorkflowValidator();

        var selector =
                new ExecutionStrategySelector(validator);

        engine = spy(new WorkflowEngine(registry));

        scheduler = spy(
                new ParallelDagScheduler(registry, 4)
        );

        executionRepository =
                new InMemoryExecutionRepository();

        service = new WorkflowService(
                new InMemoryWorkflowRepository(),
                executionRepository,
                engine,
                validator,
                scheduler,
                selector
        );
    }

    private TaskDefinition task(
            String id,
            String... dependencies) {

        return new TaskDefinition(
                id,
                "Task " + id,
                "LOG",
                List.of(dependencies)
        );
    }

    private WorkflowDefinition createWorkflow(
            TaskDefinition... tasks) {

        var definition = new WorkflowDefinition(
                "workflow-1",
                "Execution Mode Test",
                List.of(tasks)
        );

        return service.createWorkflow(definition);
    }

    @Test
    void shouldUseSequentialModeByDefault()
            throws Exception {

        var definition = createWorkflow(
                task("A"),
                task("B")
        );

        var execution =
                service.executeWorkflow(definition.id());

        assertEquals(
                WorkflowStatus.COMPLETED,
                execution.getStatus()
        );

        verify(engine).execute(definition);

        verify(scheduler, never()).execute(any());
    }

    @Test
    void shouldExecuteExplicitSequentialMode()
            throws Exception {

        var definition = createWorkflow(
                task("A"),
                task("B"),
                task("C")
        );

        var execution = service.executeWorkflow(
                definition.id(),
                ExecutionMode.SEQUENTIAL
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                execution.getStatus()
        );

        verify(engine).execute(definition);

        verify(scheduler, never()).execute(any());
    }

    @Test
    void shouldExecuteExplicitParallelMode()
            throws Exception {

        var definition = createWorkflow(
                task("A"),
                task("B"),
                task("C")
        );

        var execution = service.executeWorkflow(
                definition.id(),
                ExecutionMode.PARALLEL
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                execution.getStatus()
        );

        verify(scheduler).execute(definition);

        verify(engine, never()).execute(any());
    }

    @Test
    void shouldSelectSequentialForLinearWorkflow()
            throws Exception {

        var definition = createWorkflow(
                task("A"),
                task("B", "A"),
                task("C", "B")
        );

        var execution = service.executeWorkflow(
                definition.id(),
                ExecutionMode.AUTO
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                execution.getStatus()
        );

        verify(engine).execute(definition);

        verify(scheduler, never()).execute(any());
    }

    @Test
    void shouldSelectParallelForIndependentTasks()
            throws Exception {

        var definition = createWorkflow(
                task("A"),
                task("B"),
                task("C")
        );

        var execution = service.executeWorkflow(
                definition.id(),
                ExecutionMode.AUTO
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                execution.getStatus()
        );

        verify(scheduler).execute(definition);

        verify(engine, never()).execute(any());
    }

    @Test
    void shouldSelectParallelForDiamondGraph()
            throws Exception {

        var definition = createWorkflow(
                task("A"),
                task("B", "A"),
                task("C", "A"),
                task("D", "B", "C")
        );

        var execution = service.executeWorkflow(
                definition.id(),
                ExecutionMode.AUTO
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                execution.getStatus()
        );

        verify(scheduler).execute(definition);
    }

    @Test
    void shouldPersistParallelExecution() {

        var definition = createWorkflow(
                task("A"),
                task("B")
        );

        var execution = service.executeWorkflow(
                definition.id(),
                ExecutionMode.PARALLEL
        );

        var restored = service.getExecution(
                execution.getExecutionId()
        );

        assertEquals(
                execution.getExecutionId(),
                restored.getExecutionId()
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                restored.getStatus()
        );
    }

    @Test
    void shouldPersistAutoExecution() {

        var definition = createWorkflow(
                task("A"),
                task("B"),
                task("C", "A", "B")
        );

        var execution = service.executeWorkflow(
                definition.id(),
                ExecutionMode.AUTO
        );

        assertEquals(
                1,
                service.getAllExecutions().size()
        );

        assertEquals(
                execution.getExecutionId(),
                service.getAllExecutions()
                        .get(0)
                        .getExecutionId()
        );
    }

    @Test
    void shouldPersistFailedParallelExecution() {

        var definition = createWorkflow(

                task("A"),

                new TaskDefinition(
                        "B",
                        "Invalid Task",
                        "UNKNOWN",
                        List.of("A")
                ),

                task("C", "B")
        );

        var execution = service.executeWorkflow(
                definition.id(),
                ExecutionMode.PARALLEL
        );

        assertEquals(
                WorkflowStatus.FAILED,
                execution.getStatus()
        );

        var restored = service.getExecution(
                execution.getExecutionId()
        );

        assertEquals(
                WorkflowStatus.FAILED,
                restored.getStatus()
        );
    }

    @Test
    void shouldRejectUnknownWorkflow() {

        assertThrows(
                ResourceNotFoundException.class,
                () -> service.executeWorkflow(
                        "missing-workflow",
                        ExecutionMode.PARALLEL
                )
        );

        assertTrue(
                service.getAllExecutions().isEmpty()
        );
    }

    @Test
    void shouldRejectNullExecutionMode() {

        var definition = createWorkflow(
                task("A")
        );

        assertThrows(
                NullPointerException.class,
                () -> service.executeWorkflow(
                        definition.id(),
                        null
                )
        );

        assertTrue(
                service.getAllExecutions().isEmpty()
        );
    }

    @Test
    void shouldCreateUniqueExecutionIds() {

        var definition = createWorkflow(
                task("A"),
                task("B")
        );

        var first = service.executeWorkflow(
                definition.id(),
                ExecutionMode.SEQUENTIAL
        );

        var second = service.executeWorkflow(
                definition.id(),
                ExecutionMode.PARALLEL
        );

        var third = service.executeWorkflow(
                definition.id(),
                ExecutionMode.AUTO
        );

        assertNotEquals(
                first.getExecutionId(),
                second.getExecutionId()
        );

        assertNotEquals(
                second.getExecutionId(),
                third.getExecutionId()
        );

        assertNotEquals(
                first.getExecutionId(),
                third.getExecutionId()
        );

        assertEquals(
                3,
                service.getAllExecutions().size()
        );
    }

    @Test
    void shouldPreserveInterruptStatus()
            throws Exception {

        var definition = createWorkflow(
                task("A"),
                task("B")
        );

        var interruption =
                new InterruptedException(
                        "Simulated interruption"
                );

        doThrow(interruption)
                .when(scheduler)
                .execute(definition);

        try {

            var exception = assertThrows(
                    WorkflowInterruptedException.class,
                    () -> service.executeWorkflow(
                            definition.id(),
                            ExecutionMode.PARALLEL
                    )
            );

            assertTrue(
                    Thread.currentThread().isInterrupted()
            );

            assertSame(
                    interruption,
                    exception.getCause()
            );

            assertTrue(
                    executionRepository.findAll().isEmpty()
            );

        } finally {

            Thread.interrupted();
        }
    }
}