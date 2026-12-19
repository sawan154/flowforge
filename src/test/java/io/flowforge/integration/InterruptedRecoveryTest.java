package io.flowforge.integration;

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
@SpringBootTest(properties = "flowforge.async.reconcile-interrupted=false")
@ActiveProfiles("postgres")
@Timeout(30)
class InterruptedRecoveryTest {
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

    private WorkflowExecution fresh() {
        return new WorkflowExecution(new WorkflowDefinition(key, "Recover", List.of(
                new TaskDefinition("A", "Step", "LOG"),
                new TaskDefinition("B", "Finish", "LOG", List.of("A")))));
    }

    private DurableDispatch previousBoot() {
        return new DurableDispatch(repo, jdbc, manager);
    }

    @AfterEach void cleanup() {
        jdbc.update("DELETE FROM workflow_executions WHERE workflow_id = ?", key);
    }

    private UUID claimed(DurableDispatch owner) {
        var run = fresh();
        owner.submit(run, ExecutionMode.SEQUENTIAL);
        assertTrue(owner.claim(run.getExecutionId(), ExecutionMode.SEQUENTIAL));
        return run.getExecutionId();
    }

    private WorkflowExecution load(UUID id) {
        return repo.findById(id).orElseThrow();
    }

    @Test void previousRunBecomesFailedWithUnknownEffects() {
        UUID id = claimed(previousBoot());
        assertEquals(1, store.interruptPreviousBatch());
        var saved = load(id);
        assertEquals(WorkflowStatus.FAILED, saved.getStatus());
        assertEquals(DurableDispatch.INTERRUPTED, saved.getErrorMessage());
        assertNotNull(saved.getCompletedAt());
        assertTrue(saved.getTaskExecutions().stream().allMatch(t ->
                t.getStatus() == TaskStatus.FAILED && t.getCompletedAt() != null
                && DurableDispatch.INTERRUPTED.equals(t.getErrorMessage())
                && t.getAttemptCount() == 0));
        assertTrue(store.pending().isEmpty());
    }

    @Test void currentOwnerIsExcluded() {
        UUID id = claimed(store);
        assertEquals(0, store.interruptPreviousBatch());
        assertEquals(WorkflowStatus.RUNNING, load(id).getStatus());
    }

    @Test void pendingRemainsEligibleForRecovery() {
        var run = fresh();
        previousBoot().submit(run, ExecutionMode.PARALLEL);
        assertEquals(0, store.interruptPreviousBatch());
        assertEquals(run.getExecutionId(), store.pending().getFirst().id());
    }

    @Test void legacyExecutionIsExcluded() {
        var run = fresh();
        run.start();
        repo.save(run);
        assertEquals(0, store.interruptPreviousBatch());
        assertEquals(WorkflowStatus.RUNNING, load(run.getExecutionId()).getStatus());
    }

    @Test void preservesCompletedTask() {
        UUID id = claimed(previousBoot());
        var run = load(id);
        var first = run.getTaskExecutions().getFirst();
        first.start();
        first.complete("done");
        run.getTaskExecutions().get(1).start();
        repo.save(run);
        assertEquals(1, store.interruptPreviousBatch());
        var saved = load(id);
        assertEquals(TaskStatus.COMPLETED, saved.getTaskExecutions().getFirst().getStatus());
        assertEquals("done", saved.getTaskExecutions().getFirst().getResult());
        assertEquals(TaskStatus.FAILED, saved.getTaskExecutions().get(1).getStatus());
    }

    @Test void secondPassDoesNotRewriteHistory() {
        UUID id = claimed(previousBoot());
        assertEquals(1, store.interruptPreviousBatch());
        var end = load(id).getCompletedAt();
        assertEquals(0, store.interruptPreviousBatch());
        assertEquals(end, load(id).getCompletedAt());
    }

    @Test void failedTaskUpdateRollsBackWorkflowUpdate() {
        UUID id = claimed(previousBoot());
        jdbc.execute("""
                ALTER TABLE task_executions ADD CONSTRAINT test_recovery_block
                CHECK (status <> 'FAILED') NOT VALID
                """);
        try {
            assertThrows(org.springframework.dao.DataAccessException.class, store::interruptPreviousBatch);
            assertEquals(WorkflowStatus.RUNNING, load(id).getStatus());
        } finally {
            jdbc.execute("ALTER TABLE task_executions DROP CONSTRAINT test_recovery_block");
        }
    }

    @Test void defaultStartupLeavesClaimedWorkForReview() {
        UUID id = claimed(previousBoot());
        startup.start();
        assertEquals(WorkflowStatus.RUNNING, load(id).getStatus());
    }
}
