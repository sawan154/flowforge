package io.flowforge.service;

import io.flowforge.core.model.ExecutionMode;
import io.flowforge.core.model.WorkflowExecution;
import io.flowforge.repository.ExecutionRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;

@Service
@Profile("postgres")
public class DurableDispatch {
    public record Candidate(UUID id, ExecutionMode mode, UUID owner) {}
    private final UUID boot = UUID.randomUUID();
    private final ExecutionRepository executions;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public DurableDispatch(ExecutionRepository executions, JdbcTemplate jdbc,
                           PlatformTransactionManager transactions) {
        this.executions = executions;
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactions);
    }

    public void submit(WorkflowExecution run, ExecutionMode mode) {
        if (mode != ExecutionMode.SEQUENTIAL && mode != ExecutionMode.PARALLEL) {
            throw new IllegalArgumentException("Resolve execution mode before saving");
        }
        tx.executeWithoutResult(ignored -> {
            executions.save(run);
            requireOne(jdbc.update("""
                    UPDATE workflow_executions SET async_mode = ?, async_owner = ?
                    WHERE execution_id = ? AND status = 'PENDING' AND async_mode IS NULL
                    """, mode.name(), boot, run.getExecutionId()));
        });
    }

    // Compare and set before invoking user code. Never replay a claimed execution.
    public boolean claim(UUID id, ExecutionMode mode) {
        return Boolean.TRUE.equals(tx.execute(ignored -> jdbc.update("""
                UPDATE workflow_executions SET status = 'RUNNING', started_at = clock_timestamp()
                WHERE execution_id = ? AND async_owner = ? AND async_mode = ?
                  AND status = 'PENDING' AND started_at IS NULL AND completed_at IS NULL
                """, id, boot, mode.name()) == 1));
    }

    public void cancelWaiting(WorkflowExecution cancelled) {
        tx.executeWithoutResult(ignored -> {
            requireOne(jdbc.update("""
                    UPDATE workflow_executions SET status = 'CANCELLED'
                    WHERE execution_id = ? AND async_owner = ? AND status = 'PENDING'
                      AND started_at IS NULL AND completed_at IS NULL
                    """, cancelled.getExecutionId(), boot));
            executions.save(cancelled);
        });
    }

    public List<Candidate> pending() {
        return jdbc.query("""
                SELECT execution_id, async_mode, async_owner FROM workflow_executions
                WHERE status = 'PENDING' AND async_mode IS NOT NULL AND async_owner <> ?
                  AND started_at IS NULL AND completed_at IS NULL
                ORDER BY created_at, execution_id LIMIT 32
                """, (rs, row) -> new Candidate(rs.getObject(1, UUID.class),
                ExecutionMode.valueOf(rs.getString(2)), rs.getObject(3, UUID.class)), boot);
    }

    public void adopt(Candidate item) {
        tx.executeWithoutResult(ignored -> requireOne(jdbc.update("""
                UPDATE workflow_executions SET async_owner = ?
                WHERE execution_id = ? AND async_owner = ? AND async_mode = ?
                  AND status = 'PENDING' AND started_at IS NULL AND completed_at IS NULL
                """, boot, item.id(), item.owner(), item.mode().name())));
    }

    private static void requireOne(int changed) {
        if (changed != 1) throw new IllegalStateException("Async execution no longer available");
    }
}
