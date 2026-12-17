package io.flowforge.repository.jdbc;

import io.flowforge.core.model.TaskDefinition;
import io.flowforge.core.model.WorkflowDefinition;
import io.flowforge.repository.WorkflowRepository;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
@Profile("postgres")
public class JdbcWorkflowRepository
        implements WorkflowRepository {

    private final JdbcTemplate jdbcTemplate;

    private final JdbcDependencyRepository dependencyRepository;

    public JdbcWorkflowRepository(
            JdbcTemplate jdbcTemplate,
            JdbcDependencyRepository dependencyRepository) {

        this.jdbcTemplate = jdbcTemplate;
        this.dependencyRepository = dependencyRepository;
    }

    @Override
    @Transactional
    public boolean saveIfAbsent(
            WorkflowDefinition workflow) {

        int inserted = jdbcTemplate.update("""
                INSERT INTO workflows (id, name)
                VALUES (?, ?)
                ON CONFLICT (id) DO NOTHING
                """,
                workflow.id(),
                workflow.name()
        );

        if (inserted == 0) {
            return false;
        }

        List<Object[]> batchArguments
                = new ArrayList<>();

        for (int i = 0; i < workflow.tasks().size(); i++) {

            TaskDefinition task
                    = workflow.tasks().get(i);

            batchArguments.add(
                    ResiliencePolicyJdbcMapper.append(
                            new Object[]{
                                workflow.id(),
                                task.id(),
                                task.name(),
                                task.type(),
                                i
                            },
                            task.resiliencePolicy()
                    )
            );
        }

        jdbcTemplate.batchUpdate("""
        INSERT INTO workflow_tasks (
            workflow_id,
            task_id,
            name,
            type,
            position,
            max_attempts,
            initial_delay_ms,
            backoff_multiplier,
            max_delay_ms,
            timeout_ms,
            jitter_strategy
        )
        VALUES (
            ?, ?, ?, ?, ?,
            ?, ?, ?, ?, ?, ?
        )
        """,
                batchArguments
        );

        dependencyRepository.saveWorkflowDependencies(
                workflow
        );

        return true;
    }

    @Override
    @Transactional(
            readOnly = true,
            isolation = Isolation.REPEATABLE_READ
    )
    public Optional<WorkflowDefinition> findById(
            String id) {

        List<WorkflowDefinition> workflows
                = jdbcTemplate.query("""
                        SELECT id, name
                        FROM workflows
                        WHERE id = ?
                        """,
                        (rs, rowNum)
                        -> new WorkflowDefinition(
                                rs.getString("id"),
                                rs.getString("name"),
                                findTasks(
                                        rs.getString("id")
                                )
                        ),
                        id
                );

        return workflows.stream().findFirst();
    }

    @Override
    @Transactional(
            readOnly = true,
            isolation = Isolation.REPEATABLE_READ
    )
    public List<WorkflowDefinition> findAll() {

        return jdbcTemplate.query("""
                SELECT id, name
                FROM workflows
                ORDER BY id
                """,
                (rs, rowNum)
                -> new WorkflowDefinition(
                        rs.getString("id"),
                        rs.getString("name"),
                        findTasks(
                                rs.getString("id")
                        )
                )
        );
    }

    @Override
    public boolean existsById(String id) {

        Boolean exists = jdbcTemplate.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    FROM workflows
                    WHERE id = ?
                )
                """,
                Boolean.class,
                id
        );

        return Boolean.TRUE.equals(exists);
    }

    @Override
    @Transactional
    public boolean deleteById(String id) {

        int deleted = jdbcTemplate.update("""
                DELETE FROM workflows
                WHERE id = ?
                """,
                id
        );

        return deleted > 0;
    }

    private List<TaskDefinition> findTasks(
            String workflowId) {

        Map<String, List<String>> dependencies
                = dependencyRepository
                        .findWorkflowDependencies(workflowId);

        return jdbcTemplate.query("""
                SELECT
                    task_id,
                    name,
                    type,
                    max_attempts,
                    initial_delay_ms,
                    backoff_multiplier,
                    max_delay_ms,
                    timeout_ms,
                    jitter_strategy
                FROM workflow_tasks
                WHERE workflow_id = ?
                ORDER BY position
                """,
                (rs, rowNum) -> {

                    String taskId
                    = rs.getString("task_id");

                    return new TaskDefinition(
                            taskId,
                            rs.getString("name"),
                            rs.getString("type"),
                            dependencies.getOrDefault(
                                    taskId,
                                    List.of()
                            ),
                            ResiliencePolicyJdbcMapper.read(rs)
                    );
                },
                workflowId
        );
    }
}
