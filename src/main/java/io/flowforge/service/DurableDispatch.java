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

    private WorkerLease lease;

    @org.springframework.beans.factory.annotation.Autowired
    public void configureLeases(
            @org.springframework.beans.factory.annotation.Value("${flowforge.async.leases-enabled:false}") boolean enabled,
            @org.springframework.beans.factory.annotation.Value("${flowforge.async.lease-seconds:30}") int ttl) {
        if (enabled) {
            if (lease != null) throw new IllegalStateException("Already started");
            lease = new WorkerLease(jdbc, boot, ttl);
            lease.start();
        }
    }

    @jakarta.annotation.PreDestroy
    public void stopLease() {
        if (lease != null) lease.close();
    }

    public boolean leased() { return lease != null; }

    public void reapExpired() {
        if (leased()) lease.revokeExpired();
    }

    private void fence() {
        if (leased()) lease.requireCurrent();
    }

    // In lease mode, records without a registered owner require an explicit offline migration.
    private String eligibility() {
        return leased() ? " AND EXISTS (SELECT 1 FROM flowforge_worker_leases l "
                + "WHERE l.worker_id = workflow_executions.async_owner AND l.revoked) "
                : " AND NOT EXISTS (SELECT 1 FROM flowforge_worker_leases l "
                + "WHERE l.worker_id = workflow_executions.async_owner) ";
    }

    public void finish(WorkflowExecution run) {
        if (!run.isTerminal()) throw new IllegalArgumentException("Expected terminal execution");
        tx.executeWithoutResult(ignored -> {
            fence();
            var locked = jdbc.queryForList("""
                    SELECT execution_id FROM workflow_executions
                    WHERE execution_id = ? AND async_owner = ? AND status = 'RUNNING'
                    FOR UPDATE
                    """, UUID.class, run.getExecutionId(), boot);
            requireOne(locked.size());
            executions.save(run);
        });
    }

    public void submit(WorkflowExecution run, ExecutionMode mode) {
        if (mode != ExecutionMode.SEQUENTIAL && mode != ExecutionMode.PARALLEL) {
            throw new IllegalArgumentException("Resolve execution mode before saving");
        }
        tx.executeWithoutResult(ignored -> {
            fence();
            executions.save(run);
            requireOne(jdbc.update("""
                    UPDATE workflow_executions SET async_mode = ?, async_owner = ?
                    WHERE execution_id = ? AND status = 'PENDING' AND async_mode IS NULL
                    """, mode.name(), boot, run.getExecutionId()));
        });
    }

    // Compare and set before invoking user code. Never replay a claimed execution.
    public boolean claim(UUID id, ExecutionMode mode) {
        return Boolean.TRUE.equals(tx.execute(ignored -> {
            fence();
            return jdbc.update("""
                UPDATE workflow_executions SET status = 'RUNNING', started_at = clock_timestamp()
                WHERE execution_id = ? AND async_owner = ? AND async_mode = ?
                  AND status = 'PENDING' AND started_at IS NULL AND completed_at IS NULL
                """, id, boot, mode.name()) == 1;
        }));
    }

    public void cancelWaiting(WorkflowExecution cancelled) {
        tx.executeWithoutResult(ignored -> {
            fence();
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
                """ + eligibility() + " ORDER BY created_at, execution_id LIMIT 32", (rs, row) -> new Candidate(rs.getObject(1, UUID.class),
                ExecutionMode.valueOf(rs.getString(2)), rs.getObject(3, UUID.class)), boot);
    }

    public void adopt(Candidate item) {
        tx.executeWithoutResult(ignored -> {
            fence();
            requireOne(jdbc.update("""
                UPDATE workflow_executions SET async_owner = ?
                WHERE execution_id = ? AND async_owner = ? AND async_mode = ?
                  AND status = 'PENDING' AND started_at IS NULL AND completed_at IS NULL
                """ + eligibility(), boot, item.id(), item.owner(), item.mode().name()));
        });
    }

    public static final String INTERRUPTED =
            "INTERRUPTED_ON_RESTART - Previous process stopped before saving the final result. "
            + "Task effects are unknown. Check external systems before retrying.";

    /**
     * Lease mode only reconciles revoked owners.
     * Never retry partially executed work. Preserve terminal tasks, results and attempt history.
     */
    public int interruptPreviousBatch() {
        return java.util.Objects.requireNonNull(tx.execute(ignored -> {
            fence();
            var ids = jdbc.query("""
                    SELECT execution_id FROM workflow_executions
                    WHERE status = 'RUNNING' AND async_mode IS NOT NULL AND async_owner <> ?
                      AND started_at IS NOT NULL AND completed_at IS NULL
                    """ + eligibility() + " ORDER BY started_at, execution_id LIMIT 32 FOR UPDATE SKIP LOCKED", (rs, row) -> rs.getObject(1, UUID.class), boot);
            for (UUID id : ids) {
                requireOne(jdbc.update("""
                        UPDATE workflow_executions
                        SET status = 'FAILED', error_message = ?,
                            completed_at = GREATEST(clock_timestamp(), started_at)
                        WHERE execution_id = ? AND async_owner <> ? AND status = 'RUNNING'
                          AND completed_at IS NULL
                        """, INTERRUPTED, id, boot));
                // PENDING is the last durable state, even when a task already performed a side effect.
                jdbc.update("""
                        UPDATE task_executions
                        SET status = 'FAILED', error_message = ?,
                            completed_at = (SELECT completed_at FROM workflow_executions WHERE execution_id = ?)
                        WHERE workflow_execution_id = ? AND status IN ('PENDING', 'RUNNING')
                          AND completed_at IS NULL
                        """, INTERRUPTED, id, id);
            }
            return ids.size();
        }));
    }

    private static void requireOne(int changed) {
        if (changed != 1) throw new IllegalStateException("Async execution no longer available");
    }
}
