package io.flowforge.integration;

import io.flowforge.core.async.WorkflowQueue;
import io.flowforge.core.model.*;
import io.flowforge.repository.ExecutionRepository;
import io.flowforge.service.DurableDispatch;
import io.flowforge.service.WorkerLease;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@SpringBootTest(properties = {"flowforge.async.leases-enabled=false", "flowforge.async.reconcile-interrupted=false"})
@ActiveProfiles("postgres")
@Timeout(30)
class WorkerLeaseTest {
    @Container
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired DurableDispatch store;
    @Autowired ExecutionRepository repo;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager manager;

    private final String key = "recovery-" + UUID.randomUUID();

    private WorkflowExecution fresh() {
        return new WorkflowExecution(new WorkflowDefinition(key, "Recover", List.of(
                new TaskDefinition("A", "Step", "LOG"),
                new TaskDefinition("B", "Finish", "LOG", List.of("A")))));
    }

    private DurableDispatch previousBoot() {
        return new DurableDispatch(repo, jdbc, manager);
    }

    @AfterEach void cleanup() {
        for (var worker : workers) worker.stopLease();
        jdbc.update("DELETE FROM workflow_executions WHERE workflow_id = ?", key);
    }

    private final List<DurableDispatch> workers = new java.util.ArrayList<>();

    private DurableDispatch worker() {
        var dispatch = previousBoot();
        dispatch.configureLeases(true, 60);
        workers.add(dispatch);
        return dispatch;
    }

    private void expire(UUID run) {
        assertEquals(1, jdbc.update("""
                UPDATE flowforge_worker_leases SET expires_at = clock_timestamp() - interval '1 second'
                WHERE worker_id = (SELECT async_owner FROM workflow_executions WHERE execution_id = ?)
                """, run));
    }

    @Test void heartbeatExtendsExpiry() {
        UUID id = UUID.randomUUID();
        try (var lease = new WorkerLease(jdbc, id, 30)) {
            jdbc.update("UPDATE flowforge_worker_leases SET expires_at = now() + interval '10 seconds' WHERE worker_id = ?", id);
            assertTrue(lease.renew());
            assertEquals(Boolean.TRUE, jdbc.queryForObject("""
                    SELECT expires_at > now() + interval '20 seconds'
                    FROM flowforge_worker_leases WHERE worker_id = ?
                    """, Boolean.class, id));
        }
    }

    @Test void invalidDurationIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new WorkerLease(jdbc, UUID.randomUUID(), 2));
        assertThrows(IllegalArgumentException.class, () -> new WorkerLease(jdbc, UUID.randomUUID(), 3601));
    }

    @Test void expiredLeaseNeverRevives() {
        UUID id = UUID.randomUUID();
        try (var lease = new WorkerLease(jdbc, id, 30)) {
            jdbc.update("UPDATE flowforge_worker_leases SET expires_at = now() - interval '1 second' WHERE worker_id = ?", id);
            assertFalse(lease.renew());
            lease.revokeExpired();
            assertFalse(lease.renew());
        }
    }

    @Test void liveOwnerKeepsPendingAndRunning() {
        var first = worker();
        var peer = worker();
        first.submit(fresh(), ExecutionMode.PARALLEL);
        var run = fresh();
        first.submit(run, ExecutionMode.SEQUENTIAL);
        assertTrue(first.claim(run.getExecutionId(), ExecutionMode.SEQUENTIAL));
        peer.reapExpired();
        assertTrue(peer.pending().isEmpty());
        assertEquals(0, peer.interruptPreviousBatch());
    }

    @Test void defaultRecoveryIgnoresLeasedRecords() {
        var first = worker();
        first.submit(fresh(), ExecutionMode.SEQUENTIAL);
        var run = fresh();
        first.submit(run, ExecutionMode.PARALLEL);
        assertTrue(first.claim(run.getExecutionId(), ExecutionMode.PARALLEL));
        assertTrue(store.pending().isEmpty());
        assertEquals(0, store.interruptPreviousBatch());
    }

    @Test void leaseModeIgnoresUnregisteredOwners() {
        store.submit(fresh(), ExecutionMode.SEQUENTIAL);
        assertTrue(worker().pending().isEmpty());
    }

    @Test void expiredOwnerCannotClaimOrSubmit() {
        var first = worker();
        var run = fresh();
        first.submit(run, ExecutionMode.SEQUENTIAL);
        expire(run.getExecutionId());
        assertThrows(IllegalStateException.class, () -> first.claim(run.getExecutionId(), ExecutionMode.SEQUENTIAL));
        var next = fresh();
        assertThrows(IllegalStateException.class, () -> first.submit(next, ExecutionMode.SEQUENTIAL));
        assertTrue(repo.findById(next.getExecutionId()).isEmpty());
    }

    @Test void expiredPendingWorkIsAdoptedWithOriginalId() {
        var first = worker();
        var peer = worker();
        var run = fresh();
        first.submit(run, ExecutionMode.PARALLEL);
        expire(run.getExecutionId());
        peer.reapExpired();
        var job = peer.pending().getFirst();
        assertEquals(run.getExecutionId(), job.id());
        assertEquals(ExecutionMode.PARALLEL, job.mode());
        peer.adopt(job);
        assertTrue(peer.claim(job.id(), job.mode()));
        assertFalse(peer.claim(job.id(), job.mode()));
    }

    @Test void revokedOwnerCannotOverwriteReconciledResult() {
        var first = worker();
        var peer = worker();
        var run = fresh();
        first.submit(run, ExecutionMode.SEQUENTIAL);
        assertTrue(first.claim(run.getExecutionId(), ExecutionMode.SEQUENTIAL));
        run.start();
        expire(run.getExecutionId());
        peer.reapExpired();
        assertTrue(peer.pending().isEmpty());
        assertEquals(1, peer.interruptPreviousBatch());
        run.fail("stale result");
        assertThrows(IllegalStateException.class, () -> first.finish(run));
        assertEquals(DurableDispatch.INTERRUPTED, repo.findById(run.getExecutionId()).orElseThrow().getErrorMessage());
    }

    @Test void onlyOwnerCanCommitTerminalStateOnce() {
        var first = worker();
        var run = fresh();
        first.submit(run, ExecutionMode.SEQUENTIAL);
        assertTrue(first.claim(run.getExecutionId(), ExecutionMode.SEQUENTIAL));
        run.start();
        run.fail("test failure");
        var other = worker();
        assertThrows(IllegalStateException.class, () -> other.finish(run));
        first.finish(run);
        assertThrows(IllegalStateException.class, () -> first.finish(run));
        assertEquals(WorkflowStatus.FAILED, repo.findById(run.getExecutionId()).orElseThrow().getStatus());
    }

    @Test void concurrentAdoptersHaveOneWinner() throws Exception {
        var first = worker();
        var left = worker();
        var right = worker();
        var run = fresh();
        first.submit(run, ExecutionMode.SEQUENTIAL);
        expire(run.getExecutionId());
        left.reapExpired();
        var item = left.pending().getFirst();
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = pool.submit(() -> adopt(left, item, start));
            var b = pool.submit(() -> adopt(right, item, start));
            start.countDown();
            assertNotEquals(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS));
        }
        assertNotEquals(left.claim(item.id(), item.mode()), right.claim(item.id(), item.mode()));
    }

    private boolean adopt(DurableDispatch worker, DurableDispatch.Candidate item,
                          CountDownLatch start) throws InterruptedException {
        start.await();
        try {
            worker.adopt(item);
            return true;
        } catch (IllegalStateException lost) {
            return false;
        }
    }
}
