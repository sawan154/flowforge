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
import io.flowforge.core.retry.RetryAttempt;
import io.flowforge.core.retry.FailureType;
import io.flowforge.core.engine.ParallelDagScheduler;
import io.flowforge.core.executor.TaskExecutor;
import io.flowforge.core.executor.TaskExecutorRegistry;
import io.flowforge.core.exception.RetryableTaskException;

import org.junit.jupiter.api.Timeout;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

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

    private WorkflowExecution createRetryExecution(
            boolean successful) {

        ResiliencePolicy policy
                = new ResiliencePolicy(
                        new RetryPolicy(
                                3,
                                1000,
                                2.0,
                                10000
                        ),
                        TimeoutPolicy.ofMillis(5000),
                        JitterStrategy.NONE
                );

        WorkflowDefinition workflow
                = createResilientWorkflow(policy);

        TaskDefinition taskDefinition
                = workflow.tasks().getFirst();

        Instant createdAt
                = Instant.now().truncatedTo(ChronoUnit.MICROS);

        Instant startedAt
                = createdAt.plusSeconds(1);

        Instant completedAt
                = startedAt.plusSeconds(10);

        List<RetryAttempt> attempts = List.of(
                new RetryAttempt(
                        1,
                        startedAt,
                        startedAt.plusMillis(100),
                        false,
                        FailureType.RETRYABLE,
                        "Temporary network failure",
                        1000
                ),
                new RetryAttempt(
                        2,
                        startedAt.plusSeconds(2),
                        startedAt.plusMillis(2200),
                        false,
                        FailureType.RETRYABLE,
                        "Service unavailable",
                        2000
                ),
                new RetryAttempt(
                        3,
                        startedAt.plusSeconds(5),
                        startedAt.plusSeconds(6),
                        successful,
                        successful
                                ? null
                                : FailureType.RETRYABLE,
                        successful
                                ? null
                                : "Retry attempts exhausted",
                        0
                )
        );

        TaskExecution task
                = TaskExecution.restore(
                        UUID.randomUUID(),
                        taskDefinition,
                        createdAt,
                        successful
                                ? TaskStatus.COMPLETED
                                : TaskStatus.FAILED,
                        startedAt,
                        completedAt,
                        successful ? "Recovered" : null,
                        successful
                                ? null
                                : "Retry attempts exhausted",
                        attempts
                );

        return WorkflowExecution.restore(
                UUID.randomUUID(),
                workflow,
                List.of(task),
                createdAt,
                successful
                        ? WorkflowStatus.COMPLETED
                        : WorkflowStatus.FAILED,
                startedAt,
                completedAt,
                successful
                        ? null
                        : "Retry attempts exhausted"
        );
    }

    private WorkflowExecution reloadRetryExecution(
            WorkflowExecution execution) {

        executionRepository.save(execution);

        return executionRepository
                .findById(execution.getExecutionId())
                .orElseThrow();
    }

    private int countPersistedAttempts(
            UUID taskExecutionId) {

        Integer count = jdbcTemplate.queryForObject("""
            SELECT COUNT(*)
            FROM task_execution_attempts
            WHERE task_execution_id = ?
            """,
                Integer.class,
                taskExecutionId
        );

        return count == null ? 0 : count;
    }

    private static final class RetryPersistenceExecutor
            implements TaskExecutor {

        private final Map<String, AtomicInteger> counters
                = new ConcurrentHashMap<>();

        @Override
        public String getType() {
            return "TEST";
        }

        @Override
        public Object execute(TaskDefinition task)
                throws Exception {

            int attempt = counters.computeIfAbsent(
                    task.id(),
                    ignored -> new AtomicInteger()
            ).incrementAndGet();

            if (task.id().equals("B") && attempt <= 2) {

                throw new RetryableTaskException(
                        "Payment temporarily unavailable"
                );
            }

            if (task.id().equals("C") && attempt <= 1) {

                throw new RetryableTaskException(
                        "Inventory temporarily unavailable"
                );
            }

            return "Completed " + task.id();
        }
    }

    private WorkflowDefinition createRetryPersistenceDag() {
        ResiliencePolicy policy = new ResiliencePolicy(
                new RetryPolicy(3, 10, 2.0, 100),
                TimeoutPolicy.disabled(),
                JitterStrategy.NONE
        );

        return new WorkflowDefinition(
                UUID.randomUUID().toString(),
                "Retry Persistence DAG",
                List.of(
                        new TaskDefinition("A", "Receive Order", "TEST", List.of(), policy),
                        new TaskDefinition("B", "Process Payment", "TEST", List.of("A"), policy),
                        new TaskDefinition("C", "Check Inventory", "TEST", List.of("A"), policy),
                        new TaskDefinition("D", "Confirm Order", "TEST", List.of("B", "C"), policy)
                )
        );
    }

    private WorkflowExecution executeRetryPersistenceDag(
            WorkflowDefinition definition)
            throws InterruptedException {

        TaskExecutor executor
                = new RetryPersistenceExecutor();

        TaskExecutorRegistry registry
                = new TaskExecutorRegistry(
                        List.of(executor)
                );

        ParallelDagScheduler scheduler
                = new ParallelDagScheduler(
                        registry,
                        4
                );

        return scheduler.execute(definition);
    }

    private void assertRetryPersistenceDag(
            WorkflowExecution execution) {

        assertEquals(
                WorkflowStatus.COMPLETED,
                execution.getStatus()
        );

        List<TaskExecution> tasks
                = execution.getTaskExecutions();

        assertEquals(4, tasks.size());

        Map<String, Integer> expectedAttempts
                = Map.of(
                        "A", 1,
                        "B", 3,
                        "C", 2,
                        "D", 1
                );

        int totalAttempts = 0;

        for (TaskExecution task : tasks) {

            String taskId
                    = task.getDefinition().id();

            assertTrue(
                    expectedAttempts.containsKey(taskId)
            );

            assertEquals(
                    TaskStatus.COMPLETED,
                    task.getStatus()
            );

            assertEquals(
                    expectedAttempts.get(taskId).intValue(),
                    task.getAttemptCount()
            );

            assertEquals(
                    task.getAttemptCount() - 1,
                    task.getRetryCount()
            );

            assertEquals(
                    "Completed " + taskId,
                    task.getResult()
            );

            assertTrue(
                    task.getAttempts()
                            .getLast()
                            .successful()
            );

            List<RetryAttempt> attempts
                    = task.getAttempts();

            for (int i = 0; i < attempts.size(); i++) {

                RetryAttempt attempt = attempts.get(i);

                assertEquals(
                        i + 1,
                        attempt.attemptNumber()
                );

                if (i < attempts.size() - 1) {

                    assertFalse(attempt.successful());

                    assertEquals(
                            FailureType.RETRYABLE,
                            attempt.failureType()
                    );
                }
            }

            totalAttempts += task.getAttemptCount();
        }

        assertEquals(7, totalAttempts);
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

    @Test
    void shouldPersistSuccessfulRetryRecovery() {

        WorkflowExecution execution
                = createRetryExecution(true);

        WorkflowExecution restored
                = reloadRetryExecution(execution);

        TaskExecution task
                = restored.getTaskExecutions().getFirst();

        assertEquals(
                WorkflowStatus.COMPLETED,
                restored.getStatus()
        );

        assertEquals(
                TaskStatus.COMPLETED,
                task.getStatus()
        );

        assertEquals(3, task.getAttemptCount());

        assertEquals(2, task.getRetryCount());

        assertEquals(3000L, task.getTotalRetryDelayMs());

        assertEquals("Recovered", task.getResult());

        assertEquals(
                execution.getTaskExecutions()
                        .getFirst()
                        .getAttempts(),
                task.getAttempts()
        );

        assertEquals(
                3,
                countPersistedAttempts(task.getExecutionId())
        );
    }

    @Test
    void shouldPersistExhaustedRetryHistory() {

        WorkflowExecution execution
                = createRetryExecution(false);

        WorkflowExecution restored
                = reloadRetryExecution(execution);

        TaskExecution task
                = restored.getTaskExecutions().getFirst();

        assertEquals(
                WorkflowStatus.FAILED,
                restored.getStatus()
        );

        assertEquals(
                TaskStatus.FAILED,
                task.getStatus()
        );

        assertEquals(3, task.getAttemptCount());

        assertEquals(2, task.getRetryCount());

        assertEquals(3000L, task.getTotalRetryDelayMs());

        assertEquals(
                "Retry attempts exhausted",
                task.getErrorMessage()
        );

        assertTrue(
                task.getAttempts()
                        .stream()
                        .noneMatch(RetryAttempt::successful)
        );

        assertEquals(
                execution.getTaskExecutions()
                        .getFirst()
                        .getAttempts(),
                task.getAttempts()
        );
    }

    @Test
    void shouldNotDuplicateAttemptsOnRepeatedSaves() {

        WorkflowExecution execution
                = createRetryExecution(true);

        for (int i = 0; i < 5; i++) {
            executionRepository.save(execution);
        }

        UUID taskExecutionId
                = execution.getTaskExecutions()
                        .getFirst()
                        .getExecutionId();

        assertEquals(
                3,
                countPersistedAttempts(taskExecutionId)
        );

        WorkflowExecution restored
                = executionRepository
                        .findById(execution.getExecutionId())
                        .orElseThrow();

        assertEquals(
                3,
                restored.getTaskExecutions()
                        .getFirst()
                        .getAttemptCount()
        );
    }

    @Test
    void shouldRestoreHistoricalResiliencePolicy() {

        WorkflowExecution execution
                = createRetryExecution(true);

        WorkflowExecution restored
                = reloadRetryExecution(execution);

        ResiliencePolicy originalPolicy
                = execution.getTaskExecutions()
                        .getFirst()
                        .getDefinition()
                        .resiliencePolicy();

        ResiliencePolicy restoredPolicy
                = restored.getTaskExecutions()
                        .getFirst()
                        .getDefinition()
                        .resiliencePolicy();

        assertEquals(originalPolicy, restoredPolicy);

        assertEquals(
                3,
                restoredPolicy.retryPolicy().maxAttempts()
        );

        assertEquals(
                1000L,
                restoredPolicy.retryPolicy().initialDelayMs()
        );

        assertEquals(
                2.0,
                restoredPolicy.retryPolicy().backoffMultiplier()
        );

        assertEquals(
                10000L,
                restoredPolicy.retryPolicy().maxDelayMs()
        );

        assertEquals(
                5000L,
                restoredPolicy.timeoutPolicy().timeoutMs()
        );

        assertEquals(
                JitterStrategy.NONE,
                restoredPolicy.jitterStrategy()
        );
    }

    @Test
    void shouldRestoreAttemptsInCorrectOrder() {

        WorkflowExecution restored
                = reloadRetryExecution(
                        createRetryExecution(true)
                );

        List<RetryAttempt> attempts
                = restored.getTaskExecutions()
                        .getFirst()
                        .getAttempts();

        assertEquals(3, attempts.size());

        assertEquals(1, attempts.get(0).attemptNumber());
        assertEquals(2, attempts.get(1).attemptNumber());
        assertEquals(3, attempts.get(2).attemptNumber());

        assertEquals(1000L, attempts.get(0).retryDelayMs());
        assertEquals(2000L, attempts.get(1).retryDelayMs());
        assertEquals(0L, attempts.get(2).retryDelayMs());

        assertFalse(attempts.get(0).successful());
        assertFalse(attempts.get(1).successful());
        assertTrue(attempts.get(2).successful());

        assertEquals(
                "Temporary network failure",
                attempts.get(0).errorMessage()
        );

        assertEquals(
                "Service unavailable",
                attempts.get(1).errorMessage()
        );

        assertNull(attempts.get(2).failureType());
        assertNull(attempts.get(2).errorMessage());

        assertThrows(
                UnsupportedOperationException.class,
                attempts::clear
        );
    }

    @Test
    void shouldIsolateAttemptsBetweenExecutions() {

        WorkflowExecution first
                = createRetryExecution(true);

        WorkflowExecution second
                = createRetryExecution(false);

        executionRepository.save(first);
        executionRepository.save(second);

        WorkflowExecution restoredFirst
                = executionRepository
                        .findById(first.getExecutionId())
                        .orElseThrow();

        WorkflowExecution restoredSecond
                = executionRepository
                        .findById(second.getExecutionId())
                        .orElseThrow();

        TaskExecution firstTask
                = restoredFirst.getTaskExecutions().getFirst();

        TaskExecution secondTask
                = restoredSecond.getTaskExecutions().getFirst();

        assertNotEquals(
                firstTask.getExecutionId(),
                secondTask.getExecutionId()
        );

        assertEquals(3, firstTask.getAttemptCount());
        assertEquals(3, secondTask.getAttemptCount());

        assertTrue(
                firstTask.getAttempts()
                        .getLast()
                        .successful()
        );

        assertFalse(
                secondTask.getAttempts()
                        .getLast()
                        .successful()
        );

        assertEquals(
                3,
                countPersistedAttempts(
                        firstTask.getExecutionId()
                )
        );

        assertEquals(
                3,
                countPersistedAttempts(
                        secondTask.getExecutionId()
                )
        );
    }

    @Test
    void shouldRestoreLegacyExecutionWithoutAttemptHistory() {

        WorkflowDefinition workflow
                = createResilientWorkflow(
                        ResiliencePolicy.disabled()
                );

        Instant createdAt
                = Instant.now().truncatedTo(ChronoUnit.MICROS);

        Instant startedAt
                = createdAt.plusSeconds(1);

        Instant completedAt
                = startedAt.plusSeconds(2);

        TaskExecution task
                = TaskExecution.restore(
                        UUID.randomUUID(),
                        workflow.tasks().getFirst(),
                        createdAt,
                        TaskStatus.COMPLETED,
                        startedAt,
                        completedAt,
                        "Legacy result",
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

        WorkflowExecution restored
                = reloadRetryExecution(execution);

        TaskExecution restoredTask
                = restored.getTaskExecutions().getFirst();

        assertTrue(restoredTask.getAttempts().isEmpty());

        assertEquals(0, restoredTask.getAttemptCount());

        assertEquals(0, restoredTask.getRetryCount());

        assertEquals(
                "Legacy result",
                restoredTask.getResult()
        );

        assertEquals(
                0,
                countPersistedAttempts(
                        restoredTask.getExecutionId()
                )
        );
    }

    @Test
    void shouldRollbackExecutionWhenAttemptPersistenceFails() {

        WorkflowExecution execution
                = createRetryExecution(true);

        UUID workflowExecutionId
                = execution.getExecutionId();

        UUID taskExecutionId
                = execution.getTaskExecutions()
                        .getFirst()
                        .getExecutionId();

        String constraintName
                = "chk_test_rollback_"
                + UUID.randomUUID()
                        .toString()
                        .replace("-", "");

        String addConstraint = """
            ALTER TABLE task_execution_attempts
            ADD CONSTRAINT %s
            CHECK (
                task_execution_id <> '%s'::uuid
                OR attempt_number <> 3
            )
            """.formatted(
                constraintName,
                taskExecutionId
        );

        jdbcTemplate.execute(addConstraint);

        try {

            DataAccessException failure = assertThrows(
                    DataAccessException.class,
                    () -> executionRepository.save(execution)
            );

            assertTrue(
                    failure.getMostSpecificCause()
                            .getMessage()
                            .contains(constraintName)
            );

            Integer workflowCount
                    = jdbcTemplate.queryForObject("""
                        SELECT COUNT(*)
                        FROM workflow_executions
                        WHERE execution_id = ?
                        """,
                            Integer.class,
                            workflowExecutionId
                    );

            Integer taskCount
                    = jdbcTemplate.queryForObject("""
                        SELECT COUNT(*)
                        FROM task_executions
                        WHERE execution_id = ?
                        """,
                            Integer.class,
                            taskExecutionId
                    );

            assertEquals(0, workflowCount);

            assertEquals(0, taskCount);

            assertEquals(
                    0,
                    countPersistedAttempts(taskExecutionId)
            );

        } finally {

            jdbcTemplate.execute(
                    "ALTER TABLE task_execution_attempts "
                    + "DROP CONSTRAINT IF EXISTS "
                    + constraintName
            );
        }
    }

    @Test
    @Timeout(30)
    void shouldPersistEngineGeneratedRetryHistory()
            throws Exception {

        WorkflowDefinition definition
                = createRetryPersistenceDag();

        assertTrue(
                workflowRepository.saveIfAbsent(definition)
        );

        WorkflowDefinition loadedDefinition
                = workflowRepository.findById(definition.id())
                        .orElseThrow();

        WorkflowExecution execution
                = executeRetryPersistenceDag(loadedDefinition);

        assertRetryPersistenceDag(execution);

        executionRepository.save(execution);

        WorkflowExecution restored
                = executionRepository
                        .findById(execution.getExecutionId())
                        .orElseThrow();

        assertRetryPersistenceDag(restored);

        assertEquals(
                execution.getExecutionId(),
                restored.getExecutionId()
        );

        for (TaskExecution task
                : restored.getTaskExecutions()) {

            assertEquals(
                    task.getAttemptCount(),
                    countPersistedAttempts(
                            task.getExecutionId()
                    )
            );
        }
    }

    @Test
    @Timeout(30)
    void shouldPreserveEngineGeneratedRetryMetadata()
            throws Exception {

        WorkflowExecution execution
                = executeRetryPersistenceDag(
                        createRetryPersistenceDag()
                );

        WorkflowExecution restored
                = reloadRetryExecution(execution);

        TaskExecution payment
                = restored.getTaskExecutions()
                        .stream()
                        .filter(task
                                -> task.getDefinition()
                                        .id()
                                        .equals("B"))
                        .findFirst()
                        .orElseThrow();

        TaskExecution inventory
                = restored.getTaskExecutions()
                        .stream()
                        .filter(task
                                -> task.getDefinition()
                                        .id()
                                        .equals("C"))
                        .findFirst()
                        .orElseThrow();

        assertEquals(3, payment.getAttemptCount());

        assertEquals(2, inventory.getAttemptCount());

        assertEquals(
                30L,
                payment.getTotalRetryDelayMs()
        );

        assertEquals(
                10L,
                inventory.getTotalRetryDelayMs()
        );

        assertEquals(
                10L,
                payment.getAttempts()
                        .get(0)
                        .retryDelayMs()
        );

        assertEquals(
                20L,
                payment.getAttempts()
                        .get(1)
                        .retryDelayMs()
        );

        assertEquals(
                0L,
                payment.getAttempts()
                        .get(2)
                        .retryDelayMs()
        );

        assertEquals(
                "Payment temporarily unavailable",
                payment.getAttempts()
                        .getFirst()
                        .errorMessage()
        );

        assertEquals(
                "Inventory temporarily unavailable",
                inventory.getAttempts()
                        .getFirst()
                        .errorMessage()
        );
    }

    @Test
    @Timeout(30)
    void shouldPreserveDependenciesAlongsideRetryHistory()
            throws Exception {

        WorkflowDefinition definition
                = createRetryPersistenceDag();

        WorkflowExecution execution
                = executeRetryPersistenceDag(definition);

        WorkflowExecution restored
                = reloadRetryExecution(execution);

        assertEquals(
                definition.tasks(),
                restored.getDefinition().tasks()
        );

        for (TaskExecution task
                : restored.getTaskExecutions()) {

            TaskDefinition original
                    = definition.tasks()
                            .stream()
                            .filter(candidate
                                    -> candidate.id().equals(
                                            task.getDefinition().id()
                                    ))
                            .findFirst()
                            .orElseThrow();

            assertEquals(
                    original.dependencies(),
                    task.getDefinition().dependencies()
            );

            assertEquals(
                    original.resiliencePolicy(),
                    task.getDefinition().resiliencePolicy()
            );
        }

        assertRetryPersistenceDag(restored);
    }

    @Test
    @Timeout(60)
    void shouldIsolateConcurrentRetryPersistence()
            throws Exception {

        WorkflowDefinition definition
                = createRetryPersistenceDag();

        assertTrue(
                workflowRepository.saveIfAbsent(definition)
        );

        int executionCount = 8;

        CountDownLatch ready
                = new CountDownLatch(executionCount);

        CountDownLatch start
                = new CountDownLatch(1);

        List<Future<UUID>> futures
                = new ArrayList<>();

        Set<UUID> workflowExecutionIds
                = new HashSet<>();

        Set<UUID> taskExecutionIds
                = new HashSet<>();

        try (ExecutorService pool
                = Executors.newVirtualThreadPerTaskExecutor()) {

            for (int i = 0; i < executionCount; i++) {

                futures.add(pool.submit(() -> {

                    ready.countDown();

                    if (!start.await(10, TimeUnit.SECONDS)) {

                        throw new IllegalStateException(
                                "Start signal timed out"
                        );
                    }

                    WorkflowExecution execution
                            = executeRetryPersistenceDag(
                                    definition
                            );

                    executionRepository.save(execution);

                    return execution.getExecutionId();
                }));
            }

            try {

                assertTrue(
                        ready.await(10, TimeUnit.SECONDS)
                );

            } finally {

                start.countDown();
            }

            for (Future<UUID> future : futures) {

                UUID executionId
                        = future.get(30, TimeUnit.SECONDS);

                assertTrue(
                        workflowExecutionIds.add(executionId),
                        "Duplicate workflow execution ID"
                );
            }
        }

        assertEquals(
                executionCount,
                workflowExecutionIds.size()
        );

        List<WorkflowExecution> restoredExecutions
                = executionRepository.findByWorkflowId(
                        definition.id()
                );

        assertEquals(
                executionCount,
                restoredExecutions.size()
        );

        int totalAttempts = 0;

        for (WorkflowExecution execution
                : restoredExecutions) {

            assertTrue(
                    workflowExecutionIds.remove(
                            execution.getExecutionId()
                    )
            );

            assertRetryPersistenceDag(execution);

            for (TaskExecution task
                    : execution.getTaskExecutions()) {

                assertTrue(
                        taskExecutionIds.add(
                                task.getExecutionId()
                        ),
                        "Duplicate task execution ID"
                );

                totalAttempts += task.getAttemptCount();
            }
        }

        assertTrue(workflowExecutionIds.isEmpty());

        assertEquals(32, taskExecutionIds.size());

        assertEquals(56, totalAttempts);

        Integer databaseAttempts
                = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*)
                    FROM task_execution_attempts a
                    JOIN task_executions t
                        ON a.task_execution_id =
                           t.execution_id
                    JOIN workflow_executions w
                        ON t.workflow_execution_id =
                           w.execution_id
                    WHERE w.workflow_id = ?
                    """,
                        Integer.class,
                        definition.id()
                );

        assertEquals(56, databaseAttempts);
    }

    @Test
    @Timeout(30)
    void shouldPreserveMultiTaskHistoryOnRepeatedSaves()
            throws Exception {

        WorkflowExecution execution
                = executeRetryPersistenceDag(
                        createRetryPersistenceDag()
                );

        for (int i = 0; i < 5; i++) {

            executionRepository.save(execution);
        }

        WorkflowExecution restored
                = executionRepository
                        .findById(execution.getExecutionId())
                        .orElseThrow();

        assertRetryPersistenceDag(restored);

        Integer taskCount
                = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*)
                    FROM task_executions
                    WHERE workflow_execution_id = ?
                    """,
                        Integer.class,
                        execution.getExecutionId()
                );

        Integer attemptCount
                = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*)
                    FROM task_execution_attempts a
                    JOIN task_executions t
                        ON a.task_execution_id =
                           t.execution_id
                    WHERE t.workflow_execution_id = ?
                    """,
                        Integer.class,
                        execution.getExecutionId()
                );

        assertEquals(4, taskCount);

        assertEquals(7, attemptCount);
    }

}
