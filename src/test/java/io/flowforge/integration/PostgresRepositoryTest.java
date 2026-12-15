
package io.flowforge.integration;

import io.flowforge.core.model.*;
import io.flowforge.repository.WorkflowRepository;
import io.flowforge.repository.ExecutionRepository;
import io.flowforge.core.engine.WorkflowEngine;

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

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@SpringBootTest
@ActiveProfiles("postgres")
class PostgresRepositoryTest {

    @Container
    static final PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17")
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

        WorkflowDefinition restored =
                workflowRepository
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

        WorkflowDefinition restored =
                workflowRepository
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

        Integer remainingTasks =
                jdbcTemplate.queryForObject("""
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

        WorkflowExecution execution =
                workflowEngine.execute(workflow);

        executionRepository.save(execution);

        WorkflowExecution restored =
                executionRepository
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

            TaskExecution original =
                    execution.getTaskExecutions().get(i);

            TaskExecution saved =
                    restored.getTaskExecutions().get(i);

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

        WorkflowDefinition workflow =
                new WorkflowDefinition(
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

        WorkflowExecution execution =
                workflowEngine.execute(workflow);

        executionRepository.save(execution);

        WorkflowExecution restored =
                executionRepository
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

        WorkflowExecution execution =
                workflowEngine.execute(workflow);

        executionRepository.save(execution);

        workflowRepository.deleteById(workflow.id());

        assertTrue(
                workflowRepository
                        .findById(workflow.id())
                        .isEmpty()
        );

        WorkflowExecution restored =
                executionRepository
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

        WorkflowExecution first =
                workflowEngine.execute(workflow);

        WorkflowExecution second =
                workflowEngine.execute(workflow);

        executionRepository.save(first);
        executionRepository.save(second);

        List<WorkflowExecution> history =
                executionRepository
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

        WorkflowDefinition workflow =
                new WorkflowDefinition(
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

        WorkflowExecution execution =
                new WorkflowExecution(workflow);

        execution.start();

        TaskExecution task =
                execution.getTaskExecutions().get(0);

        Map<String, Object> result = Map.of(
                "status", 200,
                "success", true,
                "items", List.of("A", "B")
        );

        task.start();
        task.complete(result);
        execution.complete();

        executionRepository.save(execution);

        WorkflowExecution restored =
                executionRepository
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

        WorkflowDefinition workflow =
                new WorkflowDefinition(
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
}
