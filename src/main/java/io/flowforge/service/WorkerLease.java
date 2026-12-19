package io.flowforge.service;

import org.springframework.jdbc.core.JdbcTemplate;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Each process gets a fresh UUID. Losing this identity requires a process restart. */
public final class WorkerLease implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(WorkerLease.class.getName());
    private final JdbcTemplate jdbc;
    private final UUID id;
    private final int ttl;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("flowforge-heartbeat").factory());

    public WorkerLease(JdbcTemplate jdbc, UUID id, int seconds) {
        if (seconds < 3 || seconds > 3600) throw new IllegalArgumentException("Lease TTL must be 3..3600 seconds");
        this.jdbc = jdbc;
        this.id = id;
        this.ttl = seconds;
        jdbc.update("""
                INSERT INTO flowforge_worker_leases(worker_id, heartbeat_at, expires_at)
                VALUES (?, clock_timestamp(), clock_timestamp() + make_interval(secs => ?))
                """, id, seconds);
    }

    public void start() {
        timer.scheduleWithFixedDelay(() -> {
            try {
                if (!renew()) {
                    LOG.log(System.Logger.Level.ERROR, "Worker lease lost. Restart required: " + id);
                    timer.shutdown();
                }
            } catch (RuntimeException failure) {
                LOG.log(System.Logger.Level.WARNING, "Worker heartbeat failed", failure);
            }
        }, ttl / 3, ttl / 3, TimeUnit.SECONDS);
    }

    public boolean renew() {
        return jdbc.update("""
                UPDATE flowforge_worker_leases SET heartbeat_at = clock_timestamp(),
                    expires_at = clock_timestamp() + make_interval(secs => ?)
                WHERE worker_id = ? AND NOT revoked AND expires_at > clock_timestamp()
                """, ttl, id) == 1;
    }

    // UPDATE rechecks its predicate after any concurrent heartbeat commits.
    public int revokeExpired() {
        return jdbc.update("""
                UPDATE flowforge_worker_leases SET revoked = TRUE
                WHERE NOT revoked AND expires_at <= clock_timestamp()
                """);
    }

    /** Hold the lease row until the enclosing transaction commits. */
    void requireCurrent() {
        if (jdbc.queryForList("""
                SELECT worker_id FROM flowforge_worker_leases WHERE worker_id = ?
                AND NOT revoked AND expires_at > clock_timestamp() FOR SHARE
                """, UUID.class, id).isEmpty()) {
            throw new IllegalStateException("Worker lease unavailable. Restart required: " + id);
        }
    }

    @Override public void close() {
        timer.shutdownNow();
        // Let the lease expire naturally after shutdown. Do not release it while work could be draining.
    }
}
