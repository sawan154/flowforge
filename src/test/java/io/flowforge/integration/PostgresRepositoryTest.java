package io.flowforge.integration;

import io.flowforge.core.model.*;
import io.flowforge.repository.WorkflowRepository;
import io.flowforge.repository.ExecutionRepository;
import io.flowforge.core.engine.WorkflowEngine;
import io.flowforge.service.WorkflowService;
import io.flowforge.core.resilience.ResiliencePolicy;
import io.flowforge.core.retry.RetryPolicy;
import io.flowforge.core.retry.JitterStrategy;
import io.flowforge.core.timeout.TimeoutPolicy;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@SpringBootTest
@ActiveProfiles("postgres")
class PostgresRepositoryTest {

    @Container
    static final PostgreSQLContainer postgres
            = new PostgreSQLContainer("postgres:17")
                    .withDatabaseName("flowforge_test")
                    .withUsername("test")
                    .withPassword("test");

    @DynamicPropertySource
    static void configureDatabase(
            DynamicPropertyRegistry registry) {

        registry.add(
                "spring.datasource.url",
                postgres::getJdbcUrl
        );

        registry.add(
                "spring.datasource.username",
                postgres::getUsername
        );

        registry.add(
                "spring.datasource.password",
                postgres::getPassword
        );
    }

    @Autowired
    private WorkflowRepository workflowRepository;

    @Autowired
    private ExecutionRepository executionRepository;

    @Autowired
    private WorkflowEngine workflowEngine;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private WorkflowService workflowService;

    private WorkflowDefinition createWorkflow() {

        return new WorkflowDefinition(
                UUID.randomUUID().toString(),
                "Integration Test Workflow",
                List.of(
                        new TaskDefinition(
                                "task-1",
                                "First Task",
                                "LOG"
                        ),
                        new TaskDefinition(
                                "task-2",
                                "Second Task",
                                "LOG"
                        )
                )
        );
    }

    private WorkflowDefinition createDagWorkflow() {

        return new WorkflowDefinition(
                UUID.randomUUID().toString(),
                "Persistent DAG Workflow",
                List.of(
                        new TaskDefinition(
                                "A", "Validate", "LOG"
                        ),
                        new TaskDefinition(
                                "B", "Payment", "LOG",
                                List.of("A")
                        ),
                        new TaskDefinition(
                                "C", "Inventory", "LOG",
                                List.of("A")
                        ),
                        new TaskDefinition(
                                "D", "Shipment", "LOG",
                                List.of("B", "C")
                        )
                )
        );
    }

    @Test
    void shouldApplyDependencyMigration() {

        Integer count = jdbcTemplate.queryForObject("""
            SELECT COUNT(*)
            FROM flyway_schema_history
            WHERE version = '2'
            AND success = true
            """,
                Integer.class
        );

        assertEquals(1, count);
    }

    @Test
    void shouldPersistDagDependencies() {

        WorkflowDefinition workflow
                = createDagWorkflow();

        workflowRepository.saveIfAbsent(workflow);

        WorkflowDefinition restored
                = workflowRepository.findById(workflow.id())
                        .orElseThrow();

        assertEquals(workflow, restored);

        assertEquals(
                List.of("B", "C"),
                restored.tasks().get(3).dependencies()
        );
    }

    @Test
    void shouldStoreCorrectNumberOfEdges() {

        WorkflowDefinition workflow
                = createDagWorkflow();

        workflowRepository.saveIfAbsent(workflow);

        Integer count = jdbcTemplate.queryForObject("""
            SELECT COUNT(*)
            FROM workflow_task_dependencies
            WHERE workflow_id = ?
            """,
                Integer.class,
                workflow.id()
        );

        assertEquals(4, count);
    }

    @Test
    void shouldPreserveDependencyOrder() {

        WorkflowDefinition workflow
                = new WorkflowDefinition(
                        UUID.randomUUID().toString(),
                        "Dependency Order Test",
                        List.of(
                                new TaskDefinition(
                                        "A", "First", "LOG"
                                ),
                                new TaskDefinition(
                                        "B", "Second", "LOG"
                                ),
                                new TaskDefinition(
                                        "C", "Third", "LOG",
                                        List.of("B", "A")
                                )
                        )
                );

        workflowRepository.saveIfAbsent(workflow);

        WorkflowDefinition restored
                = workflowRepository.findById(workflow.id())
                        .orElseThrow();

        assertEquals(
                List.of("B", "A"),
                restored.tasks().get(2).dependencies()
        );
    }

    @Test
    void shouldPersistDagExecutionSnapshot() {

        WorkflowDefinition workflow
                = createDagWorkflow();

        WorkflowExecution execution
                = workflowEngine.execute(workflow);

        executionRepository.save(execution);

        WorkflowExecution restored
                = executionRepository.findById(
                        execution.getExecutionId()
                ).orElseThrow();

        assertEquals(
                workflow,
                restored.getDefinition()
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                restored.getStatus()
        );
    }

    @Test
    void shouldPreserveDagHistoryAfterDeletion() {

        WorkflowDefinition workflow
                = createDagWorkflow();

        workflowRepository.saveIfAbsent(workflow);

        WorkflowExecution execution
                = workflowEngine.execute(workflow);

        executionRepository.save(execution);

        workflowRepository.deleteById(workflow.id());

        WorkflowExecution restored
                = executionRepository.findById(
                        execution.getExecutionId()
                ).orElseThrow();

        assertEquals(
                workflow,
                restored.getDefinition()
        );

        assertEquals(
                List.of("B", "C"),
                restored.getDefinition()
                        .tasks().get(3).dependencies()
        );
    }

    @Test
    void shouldDeleteWorkflowDependenciesAutomatically() {

        WorkflowDefinition workflow
                = createDagWorkflow();

        workflowRepository.saveIfAbsent(workflow);
        workflowRepository.deleteById(workflow.id());

        Integer count = jdbcTemplate.queryForObject("""
            SELECT COUNT(*)
            FROM workflow_task_dependencies
            WHERE workflow_id = ?
            """,
                Integer.class,
                workflow.id()
        );

        assertEquals(0, count);
    }

    @Test
    void shouldPreventDuplicateExecutionDependencies() {

        WorkflowDefinition workflow
                = createDagWorkflow();

        WorkflowExecution execution
                = workflowEngine.execute(workflow);

        executionRepository.save(execution);
        executionRepository.save(execution);
        executionRepository.save(execution);

        Integer count = jdbcTemplate.queryForObject("""
            SELECT COUNT(*)
            FROM task_execution_dependencies
            WHERE workflow_execution_id = ?
            """,
                Integer.class,
                execution.getExecutionId()
        );

        assertEquals(4, count);
    }

    @Test
    void shouldRollbackInvalidDependencyInsertion() {

        WorkflowDefinition workflow
                = new WorkflowDefinition(
                        UUID.randomUUID().toString(),
                        "Invalid Dependency",
                        List.of(
                                new TaskDefinition(
                                        "A",
                                        "Task A",
                                        "LOG",
                                        List.of("UNKNOWN")
                                )
                        )
                );

        assertThrows(
                DataAccessException.class,
                () -> workflowRepository.saveIfAbsent(workflow)
        );

        assertFalse(
                workflowRepository.existsById(workflow.id())
        );
    }

    @Test
    void shouldPreserveLegacyWorkflowCompatibility() {

        WorkflowDefinition workflow
                = createWorkflow();

        workflowRepository.saveIfAbsent(workflow);

        WorkflowDefinition restored
                = workflowRepository.findById(workflow.id())
                        .orElseThrow();

        assertEquals(workflow, restored);

        assertTrue(
                restored.tasks()
                        .stream()
                        .allMatch(task
                                -> task.dependencies().isEmpty())
        );
    }

    @Test
    void shouldConnectToPostgres() {

        Integer result = jdbcTemplate.queryForObject(
                "SELECT 1",
                Integer.class
        );

        assertEquals(1, result);
    }

    @Test
    void shouldApplyFlywayMigration() {

        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM flyway_schema_history
                WHERE version = '1'
                  AND success = true
                """,
                Integer.class
        );

        assertEquals(1, count);
    }

    @Test
    void shouldPersistWorkflowDefinition() {

        WorkflowDefinition workflow = createWorkflow();

        assertTrue(
                workflowRepository.saveIfAbsent(workflow)
        );

        WorkflowDefinition restored
                = workflowRepository
                        .findById(workflow.id())
                        .orElseThrow();

        assertEquals(workflow, restored);
    }

    @Test
    void shouldRejectDuplicateWorkflow() {

        WorkflowDefinition workflow = createWorkflow();

        assertTrue(
                workflowRepository.saveIfAbsent(workflow)
        );

        assertFalse(
                workflowRepository.saveIfAbsent(workflow)
        );
    }

    @Test
    void shouldPreserveTaskOrder() {

        WorkflowDefinition workflow = createWorkflow();

        workflowRepository.saveIfAbsent(workflow);

        WorkflowDefinition restored
                = workflowRepository
                        .findById(workflow.id())
                        .orElseThrow();

        assertEquals(
                "task-1",
                restored.tasks().get(0).id()
        );

        assertEquals(
                "task-2",
                restored.tasks().get(1).id()
        );
    }

    @Test
    void shouldDeleteWorkflowAndItsTasks() {

        WorkflowDefinition workflow = createWorkflow();

        workflowRepository.saveIfAbsent(workflow);

        assertTrue(
                workflowRepository.deleteById(workflow.id())
        );

        assertTrue(
                workflowRepository
                        .findById(workflow.id())
                        .isEmpty()
        );

        Integer remainingTasks
                = jdbcTemplate.queryForObject("""
                        SELECT COUNT(*)
                        FROM workflow_tasks
                        WHERE workflow_id = ?
                        """,
                        Integer.class,
                        workflow.id()
                );

        assertEquals(0, remainingTasks);
    }

    @Test
    void shouldPersistCompletedExecution() {

        WorkflowDefinition workflow = createWorkflow();

        workflowRepository.saveIfAbsent(workflow);

        WorkflowExecution execution
                = workflowEngine.execute(workflow);

        executionRepository.save(execution);

        WorkflowExecution restored
                = executionRepository
                        .findById(execution.getExecutionId())
                        .orElseThrow();

        assertEquals(
                execution.getExecutionId(),
                restored.getExecutionId()
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                restored.getStatus()
        );

        assertEquals(
                workflow,
                restored.getDefinition()
        );

        assertEquals(
                2,
                restored.getTaskExecutions().size()
        );

        for (int i = 0; i < 2; i++) {

            TaskExecution original
                    = execution.getTaskExecutions().get(i);

            TaskExecution saved
                    = restored.getTaskExecutions().get(i);

            assertEquals(
                    original.getExecutionId(),
                    saved.getExecutionId()
            );

            assertEquals(
                    TaskStatus.COMPLETED,
                    saved.getStatus()
            );

            assertEquals(
                    original.getResult(),
                    saved.getResult()
            );
        }
    }

    @Test
    void shouldPersistFailedExecution() {

        WorkflowDefinition workflow
                = new WorkflowDefinition(
                        UUID.randomUUID().toString(),
                        "Failing Workflow",
                        List.of(
                                new TaskDefinition(
                                        "invalid",
                                        "Invalid Task",
                                        "UNKNOWN"
                                ),
                                new TaskDefinition(
                                        "next",
                                        "Next Task",
                                        "LOG"
                                )
                        )
                );

        WorkflowExecution execution
                = workflowEngine.execute(workflow);

        executionRepository.save(execution);

        WorkflowExecution restored
                = executionRepository
                        .findById(execution.getExecutionId())
                        .orElseThrow();

        assertEquals(
                WorkflowStatus.FAILED,
                restored.getStatus()
        );

        assertNotNull(restored.getErrorMessage());

        assertEquals(
                TaskStatus.FAILED,
                restored.getTaskExecutions()
                        .get(0).getStatus()
        );

        assertEquals(
                TaskStatus.SKIPPED,
                restored.getTaskExecutions()
                        .get(1).getStatus()
        );
    }

    @Test
    void shouldPreserveExecutionAfterWorkflowDeletion() {

        WorkflowDefinition workflow = createWorkflow();

        workflowRepository.saveIfAbsent(workflow);

        WorkflowExecution execution
                = workflowEngine.execute(workflow);

        executionRepository.save(execution);

        workflowRepository.deleteById(workflow.id());

        assertTrue(
                workflowRepository
                        .findById(workflow.id())
                        .isEmpty()
        );

        WorkflowExecution restored
                = executionRepository
                        .findById(execution.getExecutionId())
                        .orElseThrow();

        assertEquals(
                workflow,
                restored.getDefinition()
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                restored.getStatus()
        );
    }

    @Test
    void shouldRetrieveExecutionHistory() {

        WorkflowDefinition workflow = createWorkflow();

        WorkflowExecution first
                = workflowEngine.execute(workflow);

        WorkflowExecution second
                = workflowEngine.execute(workflow);

        executionRepository.save(first);
        executionRepository.save(second);

        List<WorkflowExecution> history
                = executionRepository
                        .findByWorkflowId(workflow.id());

        assertEquals(2, history.size());

        assertTrue(history.stream().anyMatch(
                execution -> execution.getExecutionId()
                        .equals(first.getExecutionId())
        ));

        assertTrue(history.stream().anyMatch(
                execution -> execution.getExecutionId()
                        .equals(second.getExecutionId())
        ));
    }

    @Test
    void shouldStoreStructuredJsonResult() {

        WorkflowDefinition workflow
                = new WorkflowDefinition(
                        UUID.randomUUID().toString(),
                        "JSON Workflow",
                        List.of(
                                new TaskDefinition(
                                        "json-task",
                                        "JSON Task",
                                        "LOG"
                                )
                        )
                );

        WorkflowExecution execution
                = new WorkflowExecution(workflow);

        execution.start();

        TaskExecution task
                = execution.getTaskExecutions().get(0);

        Map<String, Object> result = Map.of(
                "status", 200,
                "success", true,
                "items", List.of("A", "B")
        );

        task.start();
        task.complete(result);
        execution.complete();

        executionRepository.save(execution);

        WorkflowExecution restored
                = executionRepository
                        .findById(execution.getExecutionId())
                        .orElseThrow();

        assertEquals(
                result,
                restored.getTaskExecutions()
                        .get(0).getResult()
        );
    }

    @Test
    void shouldRollbackWorkflowWhenTaskInsertFails() {

        WorkflowDefinition workflow
                = new WorkflowDefinition(
                        UUID.randomUUID().toString(),
                        "Rollback Test",
                        List.of(
                                new TaskDefinition(
                                        "valid-task",
                                        "Valid Task",
                                        "LOG"
                                ),
                                new TaskDefinition(
                                        "invalid-task",
                                        "Invalid Task",
                                        "X".repeat(101)
                                )
                        )
                );

        assertThrows(
                DataAccessException.class,
                () -> workflowRepository.saveIfAbsent(workflow)
        );

        assertFalse(
                workflowRepository.existsById(workflow.id())
        );

        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM workflow_tasks
                WHERE workflow_id = ?
                """,
                Integer.class,
                workflow.id()
        );

        assertEquals(0, count);
    }

    @Test
    void shouldRollbackExecutionWhenTaskInsertFails() {

        WorkflowDefinition workflow
                = new WorkflowDefinition(
                        UUID.randomUUID().toString(),
                        "Execution Rollback Test",
                        List.of(
                                new TaskDefinition(
                                        "valid-task",
                                        "Valid Task",
                                        "LOG"
                                ),
                                new TaskDefinition(
                                        "invalid-task",
                                        "Invalid Task",
                                        "X".repeat(101)
                                )
                        )
                );

        WorkflowExecution execution
                = workflowEngine.execute(workflow);

        assertThrows(
                DataAccessException.class,
                () -> executionRepository.save(execution)
        );

        Integer workflowCount
                = jdbcTemplate.queryForObject("""
                        SELECT COUNT(*)
                        FROM workflow_executions
                        WHERE execution_id = ?
                        """,
                        Integer.class,
                        execution.getExecutionId()
                );

        Integer taskCount
                = jdbcTemplate.queryForObject("""
                        SELECT COUNT(*)
                        FROM task_executions
                        WHERE workflow_execution_id = ?
                        """,
                        Integer.class,
                        execution.getExecutionId()
                );

        assertEquals(0, workflowCount);
        assertEquals(0, taskCount);

        assertTrue(
                executionRepository
                        .findById(execution.getExecutionId())
                        .isEmpty()
        );
    }

    @Test
    void shouldUpdateExecutionWithoutCreatingDuplicates() {

        WorkflowDefinition workflow = createWorkflow();

        WorkflowExecution execution
                = new WorkflowExecution(workflow);

        executionRepository.save(execution);

        execution.start();

        for (TaskExecution task
                : execution.getTaskExecutions()) {

            task.start();
            task.complete("Success");
        }

        execution.complete();

        executionRepository.save(execution);
        executionRepository.save(execution);

        Integer workflowCount
                = jdbcTemplate.queryForObject("""
                        SELECT COUNT(*)
                        FROM workflow_executions
                        WHERE execution_id = ?
                        """,
                        Integer.class,
                        execution.getExecutionId()
                );

        Integer taskCount
                = jdbcTemplate.queryForObject("""
                        SELECT COUNT(*)
                        FROM task_executions
                        WHERE workflow_execution_id = ?
                        """,
                        Integer.class,
                        execution.getExecutionId()
                );

        assertEquals(1, workflowCount);
        assertEquals(2, taskCount);

        WorkflowExecution restored
                = executionRepository
                        .findById(execution.getExecutionId())
                        .orElseThrow();

        assertEquals(
                WorkflowStatus.COMPLETED,
                restored.getStatus()
        );

        for (TaskExecution task
                : restored.getTaskExecutions()) {

            assertEquals(
                    TaskStatus.COMPLETED,
                    task.getStatus()
            );

            assertEquals("Success", task.getResult());
        }
    }

    @Test
    void shouldPreventConcurrentDuplicateWorkflows()
            throws Exception {

        WorkflowDefinition workflow = createWorkflow();

        int threadCount = 10;

        ExecutorService executor
                = Executors.newFixedThreadPool(threadCount);

        CountDownLatch ready
                = new CountDownLatch(threadCount);

        CountDownLatch start
                = new CountDownLatch(1);

        List<Future<Boolean>> futures
                = new ArrayList<>();

        try {

            for (int i = 0; i < threadCount; i++) {

                futures.add(executor.submit(() -> {

                    ready.countDown();

                    if (!start.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException(
                                "Start signal timed out"
                        );
                    }

                    return workflowRepository
                            .saveIfAbsent(workflow);
                }));
            }

            assertTrue(
                    ready.await(10, TimeUnit.SECONDS)
            );

            start.countDown();

            int successfulCreations = 0;

            for (Future<Boolean> future : futures) {

                if (future.get(30, TimeUnit.SECONDS)) {
                    successfulCreations++;
                }
            }

            assertEquals(1, successfulCreations);

            Integer workflowCount
                    = jdbcTemplate.queryForObject("""
                            SELECT COUNT(*)
                            FROM workflows
                            WHERE id = ?
                            """,
                            Integer.class,
                            workflow.id()
                    );

            Integer taskCount
                    = jdbcTemplate.queryForObject("""
                            SELECT COUNT(*)
                            FROM workflow_tasks
                            WHERE workflow_id = ?
                            """,
                            Integer.class,
                            workflow.id()
                    );

            assertEquals(1, workflowCount);
            assertEquals(2, taskCount);

        } finally {

            start.countDown();

            executor.shutdownNow();

            executor.awaitTermination(
                    30,
                    TimeUnit.SECONDS
            );
        }
    }

    @Test
    void shouldPreserveExecutionTimestamps() {

        TaskDefinition taskDefinition
                = new TaskDefinition(
                        "timestamp-task",
                        "Timestamp Task",
                        "LOG"
                );

        WorkflowDefinition workflow
                = new WorkflowDefinition(
                        UUID.randomUUID().toString(),
                        "Timestamp Workflow",
                        List.of(taskDefinition)
                );

        Instant createdAt
                = Instant.parse(
                        "2026-01-01T10:00:00.123456Z"
                ).truncatedTo(ChronoUnit.MICROS);

        Instant startedAt
                = createdAt.plusSeconds(1);

        Instant completedAt
                = startedAt.plusSeconds(5);

        TaskExecution task = TaskExecution.restore(
                UUID.randomUUID(),
                taskDefinition,
                createdAt,
                TaskStatus.COMPLETED,
                startedAt,
                completedAt,
                "Success",
                null
        );

        WorkflowExecution execution
                = WorkflowExecution.restore(
                        UUID.randomUUID(),
                        workflow,
                        List.of(task),
                        createdAt,
                        WorkflowStatus.COMPLETED,
                        startedAt,
                        completedAt,
                        null
                );

        executionRepository.save(execution);

        WorkflowExecution restored
                = executionRepository
                        .findById(execution.getExecutionId())
                        .orElseThrow();

        assertEquals(
                createdAt,
                restored.getCreatedAt()
        );

        assertEquals(
                startedAt,
                restored.getStartedAt()
        );

        assertEquals(
                completedAt,
                restored.getCompletedAt()
        );

        assertEquals(
                execution.getDuration(),
                restored.getDuration()
        );

        TaskExecution restoredTask
                = restored.getTaskExecutions().get(0);

        assertEquals(
                createdAt,
                restoredTask.getCreatedAt()
        );

        assertEquals(
                startedAt,
                restoredTask.getStartedAt()
        );

        assertEquals(
                completedAt,
                restoredTask.getCompletedAt()
        );

        assertEquals(
                task.getDuration(),
                restoredTask.getDuration()
        );
    }

    @Test
    void shouldPersistParallelWorkflowExecution() {

        var workflow = createDagWorkflow();

        workflowService.createWorkflow(workflow);

        var execution = workflowService.executeWorkflow(
                workflow.id(),
                ExecutionMode.PARALLEL
        );

        var restored = executionRepository
                .findById(execution.getExecutionId())
                .orElseThrow();

        assertEquals(
                WorkflowStatus.COMPLETED,
                restored.getStatus()
        );

        assertEquals(
                execution.getExecutionId(),
                restored.getExecutionId()
        );

        assertEquals(
                workflow,
                restored.getDefinition()
        );

        assertEquals(
                4,
                restored.getTaskExecutions().size()
        );
    }

    @Test
    void shouldPersistAutoWorkflowExecution() {

        var workflow = createDagWorkflow();

        workflowService.createWorkflow(workflow);

        var execution = workflowService.executeWorkflow(
                workflow.id(),
                ExecutionMode.AUTO
        );

        var restored = executionRepository
                .findById(execution.getExecutionId())
                .orElseThrow();

        assertEquals(
                WorkflowStatus.COMPLETED,
                restored.getStatus()
        );

        assertEquals(
                workflow,
                restored.getDefinition()
        );

        for (var task : restored.getTaskExecutions()) {

            assertEquals(
                    TaskStatus.COMPLETED,
                    task.getStatus()
            );
        }
    }

    @Test
    void shouldPreserveParallelTaskDependencies() {

        var workflow = createDagWorkflow();

        workflowService.createWorkflow(workflow);

        var execution = workflowService.executeWorkflow(
                workflow.id(),
                ExecutionMode.PARALLEL
        );

        var restored = executionRepository
                .findById(execution.getExecutionId())
                .orElseThrow();

        var tasks = restored.getDefinition().tasks();

        assertEquals(
                List.of(),
                tasks.get(0).dependencies()
        );

        assertEquals(
                List.of("A"),
                tasks.get(1).dependencies()
        );

        assertEquals(
                List.of("A"),
                tasks.get(2).dependencies()
        );

        assertEquals(
                List.of("B", "C"),
                tasks.get(3).dependencies()
        );
    }

    @Test
    void shouldPersistFailedParallelWorkflow() {

        var workflow = new WorkflowDefinition(
                UUID.randomUUID().toString(),
                "Parallel Failure Persistence",
                List.of(
                        new TaskDefinition(
                                "A",
                                "Start",
                                "LOG"
                        ),
                        new TaskDefinition(
                                "B",
                                "Failing Task",
                                "UNKNOWN",
                                List.of("A")
                        ),
                        new TaskDefinition(
                                "C",
                                "Independent Task",
                                "LOG",
                                List.of("A")
                        ),
                        new TaskDefinition(
                                "D",
                                "Dependent Task",
                                "LOG",
                                List.of("B")
                        )
                )
        );

        workflowService.createWorkflow(workflow);

        var execution = workflowService.executeWorkflow(
                workflow.id(),
                ExecutionMode.PARALLEL
        );

        var restored = executionRepository
                .findById(execution.getExecutionId())
                .orElseThrow();

        assertEquals(
                WorkflowStatus.FAILED,
                restored.getStatus()
        );

        assertNotNull(restored.getErrorMessage());

        var tasks = restored.getTaskExecutions();

        assertEquals(
                TaskStatus.COMPLETED,
                tasks.get(0).getStatus()
        );

        assertEquals(
                TaskStatus.FAILED,
                tasks.get(1).getStatus()
        );

        assertEquals(
                TaskStatus.COMPLETED,
                tasks.get(2).getStatus()
        );

        assertEquals(
                TaskStatus.SKIPPED,
                tasks.get(3).getStatus()
        );
    }

    @Test
    void shouldPersistHistoryAcrossExecutionModes() {

        var workflow = createDagWorkflow();

        workflowService.createWorkflow(workflow);

        var sequential = workflowService.executeWorkflow(
                workflow.id(),
                ExecutionMode.SEQUENTIAL
        );

        var parallel = workflowService.executeWorkflow(
                workflow.id(),
                ExecutionMode.PARALLEL
        );

        var automatic = workflowService.executeWorkflow(
                workflow.id(),
                ExecutionMode.AUTO
        );

        var history = executionRepository
                .findByWorkflowId(workflow.id());

        assertEquals(3, history.size());

        var executionIds = history.stream()
                .map(WorkflowExecution::getExecutionId)
                .toList();

        assertTrue(
                executionIds.contains(
                        sequential.getExecutionId()
                )
        );

        assertTrue(
                executionIds.contains(
                        parallel.getExecutionId()
                )
        );

        assertTrue(
                executionIds.contains(
                        automatic.getExecutionId()
                )
        );

        assertEquals(
                3L,
                executionIds.stream().distinct().count()
        );

        for (var execution : history) {

            assertEquals(
                    WorkflowStatus.COMPLETED,
                    execution.getStatus()
            );
        }
    }

    @Test
    void shouldPreserveParallelHistoryAfterDeletion() {

        var workflow = createDagWorkflow();

        workflowService.createWorkflow(workflow);

        var execution = workflowService.executeWorkflow(
                workflow.id(),
                ExecutionMode.PARALLEL
        );

        workflowService.deleteWorkflow(workflow.id());

        assertTrue(
                workflowRepository
                        .findById(workflow.id())
                        .isEmpty()
        );

        var restored = executionRepository
                .findById(execution.getExecutionId())
                .orElseThrow();

        assertEquals(
                execution.getExecutionId(),
                restored.getExecutionId()
        );

        assertEquals(
                workflow,
                restored.getDefinition()
        );

        assertEquals(
                WorkflowStatus.COMPLETED,
                restored.getStatus()
        );
    }

    @Test
    void shouldPreserveParallelExecutionTimestamps() {

        var workflow = createDagWorkflow();

        workflowService.createWorkflow(workflow);

        var execution = workflowService.executeWorkflow(
                workflow.id(),
                ExecutionMode.PARALLEL
        );

        var restored = executionRepository
                .findById(execution.getExecutionId())
                .orElseThrow();

        assertEquals(
                WorkflowStatus.COMPLETED,
                restored.getStatus()
        );

        for (var task : restored.getTaskExecutions()) {

            assertNotNull(task.getStartedAt());

            assertNotNull(task.getCompletedAt());

            assertFalse(
                    task.getCompletedAt()
                            .isBefore(task.getStartedAt())
            );

            assertEquals(
                    TaskStatus.COMPLETED,
                    task.getStatus()
            );
        }
    }

    @Test
    void shouldPersistConcurrentWorkflowExecutions()
            throws Exception {

        var workflow = createDagWorkflow();

        workflowService.createWorkflow(workflow);

        int executionCount = 5;

        var startSignal = new CountDownLatch(1);

        List<Future<UUID>> futures = new ArrayList<>();

        try (var executor
                = Executors.newFixedThreadPool(executionCount)) {

            for (int i = 0; i < executionCount; i++) {

                futures.add(
                        executor.submit(() -> {

                            startSignal.await();

                            var execution
                                    = workflowService.executeWorkflow(
                                            workflow.id(),
                                            ExecutionMode.PARALLEL
                                    );

                            assertEquals(
                                    WorkflowStatus.COMPLETED,
                                    execution.getStatus()
                            );

                            return execution.getExecutionId();
                        })
                );
            }

            startSignal.countDown();

            List<UUID> executionIds = new ArrayList<>();

            for (var future : futures) {

                executionIds.add(
                        future.get(30, TimeUnit.SECONDS)
                );
            }

            assertEquals(
                    (long) executionCount,
                    executionIds.stream()
                            .distinct()
                            .count()
            );

            var history = executionRepository
                    .findByWorkflowId(workflow.id());

            assertEquals(
                    executionCount,
                    history.size()
            );

            for (UUID executionId : executionIds) {

                var restored = executionRepository
                        .findById(executionId)
                        .orElseThrow();

                assertEquals(
                        WorkflowStatus.COMPLETED,
                        restored.getStatus()
                );

                assertEquals(
                        workflow,
                        restored.getDefinition()
                );

                assertEquals(
                        4,
                        restored.getTaskExecutions().size()
                );
            }
        }
    }

    private WorkflowDefinition createResilientWorkflow(
            ResiliencePolicy policy) {

        return new WorkflowDefinition(
                UUID.randomUUID().toString(),
                "Resilient Workflow",
                List.of(
                        new TaskDefinition(
                                "A",
                                "Process Order",
                                "LOG",
                                List.of(),
                                policy
                        )
                )
        );
    }

    @Test
    void shouldPersistCustomResiliencePolicy() {

        ResiliencePolicy policy
                = new ResiliencePolicy(
                        new RetryPolicy(
                                5,
                                250,
                                2.5,
                                15000
                        ),
                        TimeoutPolicy.ofMillis(5000),
                        JitterStrategy.FULL
                );

        WorkflowDefinition workflow
                = createResilientWorkflow(policy);

        assertTrue(
                workflowRepository.saveIfAbsent(workflow)
        );

        WorkflowDefinition restored
                = workflowRepository.findById(workflow.id())
                        .orElseThrow();

        assertEquals(
                policy,
                restored.tasks().getFirst().resiliencePolicy()
        );
    }

    @Test
    void shouldPersistDisabledResiliencePolicy() {

        WorkflowDefinition workflow
                = createResilientWorkflow(
                        ResiliencePolicy.disabled()
                );

        workflowRepository.saveIfAbsent(workflow);

        WorkflowDefinition restored
                = workflowRepository.findById(workflow.id())
                        .orElseThrow();

        assertEquals(
                ResiliencePolicy.disabled(),
                restored.tasks().getFirst().resiliencePolicy()
        );
    }

    @Test
    void shouldPersistDefaultResiliencePolicy() {

        WorkflowDefinition workflow
                = createResilientWorkflow(
                        ResiliencePolicy.defaultPolicy()
                );

        workflowRepository.saveIfAbsent(workflow);

        WorkflowDefinition restored
                = workflowRepository.findById(workflow.id())
                        .orElseThrow();

        assertEquals(
                ResiliencePolicy.defaultPolicy(),
                restored.tasks().getFirst().resiliencePolicy()
        );
    }

    @Test
    void shouldPersistAllJitterStrategies() {

        for (JitterStrategy strategy
                : JitterStrategy.values()) {

            ResiliencePolicy policy
                    = new ResiliencePolicy(
                            RetryPolicy.defaultPolicy(),
                            TimeoutPolicy.ofMillis(5000),
                            strategy
                    );

            WorkflowDefinition workflow
                    = createResilientWorkflow(policy);

            workflowRepository.saveIfAbsent(workflow);

            WorkflowDefinition restored
                    = workflowRepository.findById(workflow.id())
                            .orElseThrow();

            assertEquals(
                    strategy,
                    restored.tasks()
                            .getFirst()
                            .resiliencePolicy()
                            .jitterStrategy()
            );
        }
    }

    @Test
    void shouldPersistMaximumPolicyValues() {

        ResiliencePolicy policy
                = new ResiliencePolicy(
                        new RetryPolicy(
                                10,
                                300000,
                                10.0,
                                300000
                        ),
                        TimeoutPolicy.ofMillis(3600000),
                        JitterStrategy.EQUAL
                );

        WorkflowDefinition workflow
                = createResilientWorkflow(policy);

        workflowRepository.saveIfAbsent(workflow);

        WorkflowDefinition restored
                = workflowRepository.findById(workflow.id())
                        .orElseThrow();

        assertEquals(
                policy,
                restored.tasks().getFirst().resiliencePolicy()
        );
    }

    @Test
    void shouldPersistTimeoutWithoutRetries() {

        ResiliencePolicy policy
                = new ResiliencePolicy(
                        RetryPolicy.noRetries(),
                        TimeoutPolicy.ofMillis(7500),
                        JitterStrategy.NONE
                );

        WorkflowDefinition workflow
                = createResilientWorkflow(policy);

        workflowRepository.saveIfAbsent(workflow);

        WorkflowDefinition restored
                = workflowRepository.findById(workflow.id())
                        .orElseThrow();

        assertEquals(
                policy,
                restored.tasks().getFirst().resiliencePolicy()
        );
    }

    @Test
    void shouldPersistRetriesWithoutTimeout() {

        ResiliencePolicy policy
                = new ResiliencePolicy(
                        new RetryPolicy(
                                4,
                                100,
                                2.0,
                                5000
                        ),
                        TimeoutPolicy.disabled(),
                        JitterStrategy.FULL
                );

        WorkflowDefinition workflow
                = createResilientWorkflow(policy);

        workflowRepository.saveIfAbsent(workflow);

        WorkflowDefinition restored
                = workflowRepository.findById(workflow.id())
                        .orElseThrow();

        assertEquals(
                policy,
                restored.tasks().getFirst().resiliencePolicy()
        );
    }

    @Test
    void shouldPreserveIndependentTaskPoliciesAndDependencies() {

        ResiliencePolicy firstPolicy
                = ResiliencePolicy.defaultPolicy();

        ResiliencePolicy secondPolicy
                = new ResiliencePolicy(
                        new RetryPolicy(
                                5,
                                200,
                                3.0,
                                12000
                        ),
                        TimeoutPolicy.ofMillis(8000),
                        JitterStrategy.EQUAL
                );

        WorkflowDefinition workflow
                = new WorkflowDefinition(
                        UUID.randomUUID().toString(),
                        "Mixed Policy DAG",
                        List.of(
                                new TaskDefinition(
                                        "A",
                                        "Receive",
                                        "LOG",
                                        List.of(),
                                        firstPolicy
                                ),
                                new TaskDefinition(
                                        "B",
                                        "Process",
                                        "LOG",
                                        List.of("A"),
                                        secondPolicy
                                ),
                                new TaskDefinition(
                                        "C",
                                        "Complete",
                                        "LOG",
                                        List.of("A", "B"),
                                        ResiliencePolicy.disabled()
                                )
                        )
                );

        workflowRepository.saveIfAbsent(workflow);

        WorkflowDefinition restored
                = workflowRepository.findById(workflow.id())
                        .orElseThrow();

        assertEquals(3, restored.tasks().size());

        assertEquals(
                firstPolicy,
                restored.tasks().get(0).resiliencePolicy()
        );

        assertEquals(
                secondPolicy,
                restored.tasks().get(1).resiliencePolicy()
        );

        assertEquals(
                ResiliencePolicy.disabled(),
                restored.tasks().get(2).resiliencePolicy()
        );

        assertEquals(
                List.of("A"),
                restored.tasks().get(1).dependencies()
        );

        assertEquals(
                List.of("A", "B"),
                restored.tasks().get(2).dependencies()
        );

        assertEquals(
                workflow.tasks(),
                restored.tasks()
        );
    }

    @Test
    void shouldPreservePoliciesWhenFindingAllWorkflows() {

        ResiliencePolicy policy
                = ResiliencePolicy.defaultPolicy();

        WorkflowDefinition workflow
                = createResilientWorkflow(policy);

        workflowRepository.saveIfAbsent(workflow);

        WorkflowDefinition restored
                = workflowRepository.findAll()
                        .stream()
                        .filter(item
                                -> item.id().equals(workflow.id()))
                        .findFirst()
                        .orElseThrow();

        assertEquals(
                policy,
                restored.tasks().getFirst().resiliencePolicy()
        );
    }

    @Test
    void shouldNotOverwriteExistingResiliencePolicy() {

        WorkflowDefinition original
                = createResilientWorkflow(
                        ResiliencePolicy.defaultPolicy()
                );

        WorkflowDefinition duplicate
                = new WorkflowDefinition(
                        original.id(),
                        "Replacement",
                        List.of(
                                new TaskDefinition(
                                        "A",
                                        "Replacement Task",
                                        "LOG",
                                        List.of(),
                                        ResiliencePolicy.disabled()
                                )
                        )
                );

        assertTrue(
                workflowRepository.saveIfAbsent(original)
        );

        assertFalse(
                workflowRepository.saveIfAbsent(duplicate)
        );

        WorkflowDefinition restored
                = workflowRepository.findById(original.id())
                        .orElseThrow();

        assertEquals(
                ResiliencePolicy.defaultPolicy(),
                restored.tasks().getFirst().resiliencePolicy()
        );
    }

}
