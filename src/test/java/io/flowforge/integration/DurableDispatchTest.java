package io.flowforge.integration;

import io.flowforge.core.async.WorkflowQueue;
import io.flowforge.core.model.*;
import io.flowforge.repository.ExecutionRepository;
import io.flowforge.service.DurableDispatch;
import io.flowforge.service.PendingRecovery;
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
@SpringBootTest
@ActiveProfiles("postgres")
@Timeout(30)
class DurableDispatchTest {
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
    @Autowired PendingRecovery startup;

    private final String key = "recovery-" + UUID.randomUUID();
    private final WorkflowQueue isolated = new WorkflowQueue(1);

    private WorkflowExecution fresh() {
        return new WorkflowExecution(new WorkflowDefinition(key, "Recover", List.of(
                new TaskDefinition("A", "Step", "LOG"),
                new TaskDefinition("B", "Finish", "LOG", List.of("A")))));
    }

    private DurableDispatch previousBoot() {
        return new DurableDispatch(repo, jdbc, manager);
    }

    @AfterEach void cleanup() {
        isolated.close();
        jdbc.update("DELETE FROM workflow_executions WHERE workflow_id = ?", key);
    }

    @Test void excludesLegacyAndCurrentBoot() {
        repo.save(fresh());
        store.submit(fresh(), ExecutionMode.SEQUENTIAL);
        assertTrue(store.pending().isEmpty());
    }

    @Test void rejectsAutoBeforeWritingAnything() {
        var run = fresh();
        assertThrows(IllegalArgumentException.class, () -> store.submit(run, ExecutionMode.AUTO));
        assertTrue(repo.findById(run.getExecutionId()).isEmpty());
    }

    @Test void preservesIdsDependenciesAndModeOnAdoption() throws Exception {
        var run = fresh();
        var old = previousBoot();
        old.submit(run, ExecutionMode.PARALLEL);
        var recovery = new PendingRecovery(store, repo, isolated);
        assertFalse(recovery.recoverBatch());
        assertTrue(store.pending().isEmpty());
        assertEquals(1, isolated.stats().waiting());
        try (var lease = isolated.take().orElseThrow()) {
            var copy = lease.entry().execution();
            assertEquals(ExecutionMode.PARALLEL, lease.entry().mode());
            assertEquals(run.getExecutionId(), copy.getExecutionId());
            assertEquals(run.getTaskExecutions().get(0).getExecutionId(),
                    copy.getTaskExecutions().get(0).getExecutionId());
            assertEquals(List.of("A"), copy.getDefinition().tasks().get(1).dependencies());
            assertFalse(old.claim(run.getExecutionId(), ExecutionMode.PARALLEL));
            assertTrue(store.claim(run.getExecutionId(), ExecutionMode.PARALLEL));
        }
    }

    @Test void alreadyClaimedIsNeverReplayed() {
        var old = previousBoot();
        var run = fresh();
        old.submit(run, ExecutionMode.SEQUENTIAL);
        assertTrue(old.claim(run.getExecutionId(), ExecutionMode.SEQUENTIAL));
        assertTrue(store.pending().isEmpty());
        assertEquals(WorkflowStatus.RUNNING, repo.findById(run.getExecutionId()).orElseThrow().getStatus());
    }

    @Test void rejectsWrongMode() {
        var run = fresh();
        store.submit(run, ExecutionMode.PARALLEL);
        assertFalse(store.claim(run.getExecutionId(), ExecutionMode.SEQUENTIAL));
        assertTrue(store.claim(run.getExecutionId(), ExecutionMode.PARALLEL));
    }

    @Test void onlyOneConcurrentClaimWins() throws Exception {
        var run = fresh();
        store.submit(run, ExecutionMode.SEQUENTIAL);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new CountDownLatch(1);
            Callable<Boolean> claim = () -> {
                start.await();
                return store.claim(run.getExecutionId(), ExecutionMode.SEQUENTIAL);
            };
            var a = pool.submit(claim);
            var b = pool.submit(claim);
            start.countDown();
            assertNotEquals(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS));
        }
    }

    @Test void fullQueueDefersAdoptionUntilNextBatch() {
        var blocker = fresh();
        isolated.offer(blocker, ExecutionMode.SEQUENTIAL);
        previousBoot().submit(fresh(), ExecutionMode.SEQUENTIAL);
        var recovery = new PendingRecovery(store, repo, isolated);
        assertTrue(recovery.recoverBatch());
        assertEquals(1, store.pending().size());
        isolated.removeWaiting(blocker.getExecutionId());
        assertFalse(recovery.recoverBatch());
        assertTrue(store.pending().isEmpty());
        assertEquals(1, isolated.stats().waiting());
    }

    @Test void cancelledWorkIsExcluded() {
        var run = fresh();
        var old = previousBoot();
        old.submit(run, ExecutionMode.SEQUENTIAL);
        run.requestCancellation();
        run.finishCancellation();
        old.cancelWaiting(run);
        assertTrue(store.pending().isEmpty());
        assertFalse(old.claim(run.getExecutionId(), ExecutionMode.SEQUENTIAL));
    }

    @Test void staleAdoptionCannotOverrideClaim() {
        var old = previousBoot();
        var run = fresh();
        old.submit(run, ExecutionMode.SEQUENTIAL);
        var stale = store.pending().getFirst();
        assertTrue(old.claim(run.getExecutionId(), ExecutionMode.SEQUENTIAL));
        assertThrows(IllegalStateException.class, () -> store.adopt(stale));
    }

    @Test void startupDrainsPendingWorkThroughRealDispatcher() throws Exception {
        var run = fresh();
        previousBoot().submit(run, ExecutionMode.SEQUENTIAL);
        startup.start();
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        do {
            var saved = repo.findById(run.getExecutionId()).orElseThrow();
            if (saved.isTerminal()) {
                assertEquals(WorkflowStatus.COMPLETED, saved.getStatus());
                assertTrue(store.pending().isEmpty());
                return;
            }
            Thread.sleep(50);
        } while (System.nanoTime() < until);
        fail("Recovered execution did not complete");
    }
}
