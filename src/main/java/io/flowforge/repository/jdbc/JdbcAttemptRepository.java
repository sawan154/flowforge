package io.flowforge.repository.jdbc;

import io.flowforge.core.model.TaskExecutionSnapshot;
import io.flowforge.core.retry.FailureType;
import io.flowforge.core.retry.RetryAttempt;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Repository
@Profile("postgres")
public class JdbcAttemptRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcAttemptRepository(
            JdbcTemplate jdbcTemplate) {

        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void saveAttempts(
            List<TaskExecutionSnapshot> tasks) {

        List<Object[]> batchArguments =
                new ArrayList<>();

        for (TaskExecutionSnapshot task : tasks) {

            for (RetryAttempt attempt : task.attempts()) {

                batchArguments.add(new Object[]{

                        task.executionId(),

                        attempt.attemptNumber(),

                        attempt.startedAt()
                                .atOffset(ZoneOffset.UTC),

                        attempt.completedAt()
                                .atOffset(ZoneOffset.UTC),

                        attempt.successful(),

                        attempt.failureType() == null
                                ? null
                                : attempt.failureType().name(),

                        attempt.errorMessage(),

                        attempt.retryDelayMs()
                });
            }
        }

        if (batchArguments.isEmpty()) {
            return;
        }

        jdbcTemplate.batchUpdate("""
                INSERT INTO task_execution_attempts (
                    task_execution_id,
                    attempt_number,
                    started_at,
                    completed_at,
                    successful,
                    failure_type,
                    error_message,
                    retry_delay_ms
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (
                    task_execution_id,
                    attempt_number
                )
                DO NOTHING
                """,
                batchArguments
        );
    }

    @Transactional(readOnly = true)
    public Map<UUID, List<RetryAttempt>> findAttempts(
            UUID workflowExecutionId) {

        Map<UUID, List<RetryAttempt>> attempts =
                new HashMap<>();

        jdbcTemplate.query("""
                SELECT
                    a.task_execution_id,
                    a.attempt_number,
                    a.started_at,
                    a.completed_at,
                    a.successful,
                    a.failure_type,
                    a.error_message,
                    a.retry_delay_ms
                FROM task_execution_attempts a
                INNER JOIN task_executions t
                    ON t.execution_id =
                       a.task_execution_id
                WHERE t.workflow_execution_id = ?
                ORDER BY
                    a.task_execution_id,
                    a.attempt_number
                """,
                rs -> {

                    UUID taskExecutionId =
                            rs.getObject(
                                    "task_execution_id",
                                    UUID.class
                            );

                    attempts.computeIfAbsent(
                            taskExecutionId,
                            ignored -> new ArrayList<>()
                    ).add(mapAttempt(rs));
                },
                workflowExecutionId
        );

        attempts.replaceAll(
                (id, history) -> List.copyOf(history)
        );

        return Map.copyOf(attempts);
    }

    private RetryAttempt mapAttempt(
            ResultSet rs) throws SQLException {

        String failureType =
                rs.getString("failure_type");

        return new RetryAttempt(

                rs.getInt("attempt_number"),

                rs.getObject(
                        "started_at",
                        OffsetDateTime.class
                ).toInstant(),

                rs.getObject(
                        "completed_at",
                        OffsetDateTime.class
                ).toInstant(),

                rs.getBoolean("successful"),

                failureType == null
                        ? null
                        : FailureType.valueOf(failureType),

                rs.getString("error_message"),

                rs.getLong("retry_delay_ms")
        );
    }
}