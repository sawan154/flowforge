package io.flowforge.repository.jdbc;

import io.flowforge.core.model.TaskDefinition;
import io.flowforge.core.model.WorkflowDefinition;
import io.flowforge.core.model.WorkflowExecution;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Repository
@Profile("postgres")
public class JdbcDependencyRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcDependencyRepository(
            JdbcTemplate jdbcTemplate) {

        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void saveWorkflowDependencies(
            WorkflowDefinition workflow) {

        List<Object[]> arguments =
                buildArguments(
                        workflow.id(),
                        workflow.tasks()
                );

        if (arguments.isEmpty()) {
            return;
        }

        jdbcTemplate.batchUpdate("""
                INSERT INTO workflow_task_dependencies (
                    workflow_id,
                    task_id,
                    depends_on_task_id,
                    position
                )
                VALUES (?, ?, ?, ?)
                """,
                arguments
        );
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void saveExecutionDependencies(
            WorkflowExecution execution) {

        List<Object[]> arguments =
                buildArguments(
                        execution.getExecutionId(),
                        execution.getDefinition().tasks()
                );

        if (arguments.isEmpty()) {
            return;
        }

        jdbcTemplate.batchUpdate("""
                INSERT INTO task_execution_dependencies (
                    workflow_execution_id,
                    task_id,
                    depends_on_task_id,
                    position
                )
                VALUES (?, ?, ?, ?)
                ON CONFLICT (
                    workflow_execution_id,
                    task_id,
                    depends_on_task_id
                )
                DO NOTHING
                """,
                arguments
        );
    }

    public Map<String, List<String>>
            findWorkflowDependencies(String workflowId) {

        return loadDependencies("""
                SELECT task_id, depends_on_task_id
                FROM workflow_task_dependencies
                WHERE workflow_id = ?
                ORDER BY task_id, position
                """,
                workflowId
        );
    }

    public Map<String, List<String>>
            findExecutionDependencies(UUID executionId) {

        return loadDependencies("""
                SELECT task_id, depends_on_task_id
                FROM task_execution_dependencies
                WHERE workflow_execution_id = ?
                ORDER BY task_id, position
                """,
                executionId
        );
    }

    private List<Object[]> buildArguments(
            Object parentId,
            List<TaskDefinition> tasks) {

        List<Object[]> arguments = new ArrayList<>();

        for (TaskDefinition task : tasks) {

            List<String> dependencies =
                    task.dependencies();

            for (int i = 0; i < dependencies.size(); i++) {

                arguments.add(new Object[]{
                        parentId,
                        task.id(),
                        dependencies.get(i),
                        i
                });
            }
        }

        return arguments;
    }

    private Map<String, List<String>> loadDependencies(
            String sql,
            Object parentId) {

        Map<String, List<String>> dependencies =
                new HashMap<>();

        jdbcTemplate.query(
                sql,
                rs -> {
                    String taskId =
                            rs.getString("task_id");

                    String prerequisite =
                            rs.getString("depends_on_task_id");

                    dependencies
                            .computeIfAbsent(
                                    taskId,
                                    key -> new ArrayList<>()
                            )
                            .add(prerequisite);
                },
                parentId
        );

        dependencies.replaceAll(
                (key, value) -> List.copyOf(value)
        );

        return Map.copyOf(dependencies);
    }
}