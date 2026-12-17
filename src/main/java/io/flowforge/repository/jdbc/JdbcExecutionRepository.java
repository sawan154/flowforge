package io.flowforge.repository.jdbc;

import io.flowforge.core.model.TaskDefinition;
import io.flowforge.core.model.TaskExecution;
import io.flowforge.core.model.TaskStatus;
import io.flowforge.core.model.WorkflowDefinition;
import io.flowforge.core.model.WorkflowExecution;
import io.flowforge.core.model.WorkflowStatus;
import io.flowforge.core.model.TaskExecutionSnapshot;
import io.flowforge.core.retry.RetryAttempt;
import io.flowforge.repository.ExecutionRepository;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.Map;

@Repository

@Profile("postgres")
public class JdbcExecutionRepository
        implements ExecutionRepository {

    private final JdbcTemplate jdbcTemplate;

    private final ObjectMapper objectMapper;

    private final JdbcDependencyRepository dependencyRepository;

    private final JdbcAttemptRepository attemptRepository;

    public JdbcExecutionRepository(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            JdbcDependencyRepository dependencyRepository,
            JdbcAttemptRepository attemptRepository) {

        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.dependencyRepository = dependencyRepository;
        this.attemptRepository = attemptRepository;
    }

    @Override
    @Transactional
    public void save(WorkflowExecution execution) {

        jdbcTemplate.update("""
                INSERT INTO workflow_executions (
                    execution_id,
                    workflow_id,
                    workflow_name,
                    status,
                    created_at,
                    started_at,
                    completed_at,
                    error_message
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (execution_id)
                DO UPDATE SET
                    status = EXCLUDED.status,
                    started_at = EXCLUDED.started_at,
                    completed_at = EXCLUDED.completed_at,
                    error_message = EXCLUDED.error_message
                """,
                execution.getExecutionId(),
                execution.getDefinition().id(),
                execution.getDefinition().name(),
                execution.getStatus().name(),
                toDatabaseTime(execution.getCreatedAt()),
                toDatabaseTime(execution.getStartedAt()),
                toDatabaseTime(execution.getCompletedAt()),
                execution.getErrorMessage()
        );

        List<Object[]> batchArguments
                = new ArrayList<>();

        List<TaskExecutionSnapshot> tasks
                = execution.getTaskExecutions()
                        .stream()
                        .map(TaskExecution::snapshot)
                        .toList();

        for (int i = 0; i < tasks.size(); i++) {

            TaskExecutionSnapshot task = tasks.get(i);

            batchArguments.add(
                    ResiliencePolicyJdbcMapper.append(
                            new Object[]{
                                task.executionId(),
                                execution.getExecutionId(),
                                task.definition().id(),
                                task.definition().name(),
                                task.definition().type(),
                                task.status().name(),
                                i,
                                toDatabaseTime(task.createdAt()),
                                toDatabaseTime(task.startedAt()),
                                toDatabaseTime(task.completedAt()),
                                serializeResult(task.result()),
                                task.errorMessage()
                            },
                            task.definition().resiliencePolicy()
                    )
            );
        }

        jdbcTemplate.batchUpdate("""
        INSERT INTO task_executions (
            execution_id,
            workflow_execution_id,
            task_id,
            task_name,
            task_type,
            status,
            position,
            created_at,
            started_at,
            completed_at,
            result,
            error_message,
            max_attempts,
            initial_delay_ms,
            backoff_multiplier,
            max_delay_ms,
            timeout_ms,
            jitter_strategy
        )
        VALUES (
            ?, ?, ?, ?, ?, ?,
            ?, ?, ?, ?,
            CAST(? AS JSONB), ?,
            ?, ?, ?, ?, ?, ?
        )
        ON CONFLICT (execution_id)
        DO UPDATE SET
            status = EXCLUDED.status,
            started_at = EXCLUDED.started_at,
            completed_at = EXCLUDED.completed_at,
            result = EXCLUDED.result,
            error_message = EXCLUDED.error_message
        """,
                batchArguments
        );

        dependencyRepository.saveExecutionDependencies(
                execution
        );

        attemptRepository.saveAttempts(tasks);
    }

    @Override
    @Transactional(
            readOnly = true,
            isolation = Isolation.REPEATABLE_READ
    )
    public Optional<WorkflowExecution> findById(
            UUID executionId) {

        List<WorkflowExecution> executions
                = jdbcTemplate.query("""
                        SELECT *
                        FROM workflow_executions
                        WHERE execution_id = ?
                        """,
                        this::mapWorkflowExecution,
                        executionId
                );

        return executions.stream().findFirst();
    }

    @Override
    @Transactional(
            readOnly = true,
            isolation = Isolation.REPEATABLE_READ
    )
    public List<WorkflowExecution> findByWorkflowId(
            String workflowId) {

        return jdbcTemplate.query("""
                SELECT *
                FROM workflow_executions
                WHERE workflow_id = ?
                ORDER BY created_at DESC, execution_id
                """,
                this::mapWorkflowExecution,
                workflowId
        );
    }

    @Override
    @Transactional(
            readOnly = true,
            isolation = Isolation.REPEATABLE_READ
    )
    public List<WorkflowExecution> findAll() {

        return jdbcTemplate.query("""
                SELECT *
                FROM workflow_executions
                ORDER BY created_at DESC, execution_id
                """,
                this::mapWorkflowExecution
        );
    }

    private WorkflowExecution mapWorkflowExecution(
            ResultSet rs,
            int rowNum) throws SQLException {

        UUID executionId
                = rs.getObject("execution_id", UUID.class);

        List<TaskExecution> tasks
                = findTaskExecutions(executionId);

        List<TaskDefinition> taskDefinitions
                = tasks.stream()
                        .map(TaskExecution::getDefinition)
                        .toList();

        WorkflowDefinition definition
                = new WorkflowDefinition(
                        rs.getString("workflow_id"),
                        rs.getString("workflow_name"),
                        taskDefinitions
                );

        return WorkflowExecution.restore(
                executionId,
                definition,
                tasks,
                readInstant(rs, "created_at"),
                WorkflowStatus.valueOf(
                        rs.getString("status")
                ),
                readInstant(rs, "started_at"),
                readInstant(rs, "completed_at"),
                rs.getString("error_message")
        );
    }

    private List<TaskExecution> findTaskExecutions(
            UUID workflowExecutionId) {

        Map<String, List<String>> dependencies
                = dependencyRepository
                        .findExecutionDependencies(
                                workflowExecutionId
                        );

        Map<UUID, List<RetryAttempt>> attempts
                = attemptRepository.findAttempts(
                        workflowExecutionId
                );

        return jdbcTemplate.query("""
            SELECT *
            FROM task_executions
            WHERE workflow_execution_id = ?
            ORDER BY position
            """,
                (rs, rowNum)
                -> mapTaskExecution(
                        rs,
                        dependencies,
                        attempts
                ),
                workflowExecutionId
        );
    }

    private TaskExecution mapTaskExecution(
            ResultSet rs,
            Map<String, List<String>> dependencies,
            Map<UUID, List<RetryAttempt>> attempts)
            throws SQLException {

        UUID taskExecutionId
                = rs.getObject(
                        "execution_id",
                        UUID.class
                );

        String taskId
                = rs.getString("task_id");

        TaskDefinition definition
                = new TaskDefinition(
                        taskId,
                        rs.getString("task_name"),
                        rs.getString("task_type"),
                        dependencies.getOrDefault(
                                taskId,
                                List.of()
                        ),
                        ResiliencePolicyJdbcMapper.read(rs)
                );

        return TaskExecution.restore(
                taskExecutionId,
                definition,
                readInstant(rs, "created_at"),
                TaskStatus.valueOf(
                        rs.getString("status")
                ),
                readInstant(rs, "started_at"),
                readInstant(rs, "completed_at"),
                deserializeResult(
                        rs.getString("result")
                ),
                rs.getString("error_message"),
                attempts.getOrDefault(
                        taskExecutionId,
                        List.of()
                )
        );
    }

    private OffsetDateTime toDatabaseTime(
            Instant instant) {

        return instant == null
                ? null
                : instant.atOffset(ZoneOffset.UTC);
    }

    private Instant readInstant(
            ResultSet rs,
            String column) throws SQLException {

        OffsetDateTime value
                = rs.getObject(
                        column,
                        OffsetDateTime.class
                );

        return value == null
                ? null
                : value.toInstant();
    }

    private String serializeResult(Object result) {

        if (result == null) {
            return null;
        }

        try {
            return objectMapper.writeValueAsString(result);
        } catch (Exception exception) {

            throw new IllegalStateException(
                    "Unable to serialize task result",
                    exception
            );
        }
    }

    private Object deserializeResult(String json) {

        if (json == null) {
            return null;
        }

        try {
            return objectMapper.readValue(
                    json,
                    Object.class
            );
        } catch (Exception exception) {

            throw new IllegalStateException(
                    "Unable to deserialize task result",
                    exception
            );
        }
    }
}
