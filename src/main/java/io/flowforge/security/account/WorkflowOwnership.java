package io.flowforge.security.account;

import io.flowforge.core.exception.ResourceAlreadyExistsException;
import io.flowforge.core.exception.ResourceNotFoundException;
import io.flowforge.core.model.WorkflowDefinition;
import io.flowforge.core.model.WorkflowExecution;
import io.flowforge.repository.ExecutionRepository;
import io.flowforge.repository.WorkflowRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("postgres & jwt")
public class WorkflowOwnership {
    private final JdbcTemplate jdbc;
    private final WorkflowRepository workflows;
    private final ExecutionRepository executions;

    public WorkflowOwnership(JdbcTemplate jdbc, WorkflowRepository workflows, ExecutionRepository executions) {
        this.jdbc = jdbc;
        this.workflows = workflows;
        this.executions = executions;
    }

    private UserAccount actor() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof UserAccount u && u.active()) {
            return u;
        }
        throw new ResourceNotFoundException("Resource not found");
    }

    @Transactional
    public boolean create(WorkflowDefinition workflow) {
        int reserved = jdbc.update("""
                INSERT INTO workflow_ownership (workflow_id, owner_id) VALUES (?, ?)
                ON CONFLICT (workflow_id) DO NOTHING
                """, workflow.id(), actor().id());
        if (reserved == 0) return false;
        if (!workflows.saveIfAbsent(workflow)) {
            throw new ResourceAlreadyExistsException("Workflow ID unavailable");
        }
        return true;
    }

    public void checkWorkflow(String id) {
        var user = actor();
        if (user.role() == UserAccount.Role.ADMIN) return;
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM workflow_ownership WHERE workflow_id=? AND owner_id=?)
                """, Boolean.class, id, user.id()))) {
            throw new ResourceNotFoundException("Workflow not found: " + id);
        }
    }

    public void checkExecution(UUID id) {
        var user = actor();
        if (user.role() == UserAccount.Role.ADMIN) return;
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM workflow_executions e
                JOIN workflow_ownership o ON o.workflow_id=e.workflow_id
                WHERE e.execution_id=? AND o.owner_id=?)
                """, Boolean.class, id, user.id()))) {
            throw new ResourceNotFoundException("Execution not found: " + id);
        }
    }

    public List<WorkflowDefinition> visibleWorkflows() {
        var user = actor();
        if (user.role() == UserAccount.Role.ADMIN) return workflows.findAll();
        return jdbc.queryForList("""
                SELECT w.id FROM workflows w JOIN workflow_ownership o ON w.id=o.workflow_id
                WHERE o.owner_id=? ORDER BY w.created_at DESC, w.id
                """, String.class, user.id()).stream()
                .map(workflows::findById).flatMap(Optional::stream).toList();
    }

    public List<WorkflowExecution> visibleExecutions() {
        var user = actor();
        if (user.role() == UserAccount.Role.ADMIN) return executions.findAll();
        return jdbc.queryForList("""
                SELECT e.execution_id FROM workflow_executions e
                JOIN workflow_ownership o ON e.workflow_id=o.workflow_id
                WHERE o.owner_id=? ORDER BY e.created_at DESC, e.execution_id
                """, UUID.class, user.id()).stream()
                .map(executions::findById).flatMap(Optional::stream).toList();
    }

    public void requireAdmin() {
        if (actor().role() != UserAccount.Role.ADMIN) {
            throw new ResourceNotFoundException("Workflow not found");
        }
    }
}
