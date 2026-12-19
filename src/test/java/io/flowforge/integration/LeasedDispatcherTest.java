package io.flowforge.integration;

import io.flowforge.core.model.*;
import io.flowforge.repository.ExecutionRepository;
import io.flowforge.service.DurableDispatch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@org.springframework.test.annotation.DirtiesContext
@SpringBootTest(properties = {"flowforge.async.leases-enabled=true", "flowforge.async.lease-seconds=9", "flowforge.async.reconcile-interrupted=false"})
@ActiveProfiles("postgres")
@Timeout(30)
class LeasedDispatcherTest {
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
    @Autowired io.flowforge.service.AsyncWorkflowService service;
    @Autowired io.flowforge.repository.WorkflowRepository definitions;

    @Test void springDispatchPersistsTheResultAndRenewsItsLease() throws Exception {
        assertTrue(store.leased());
        var id = UUID.randomUUID().toString();
        definitions.saveIfAbsent(new WorkflowDefinition(id, "Lease test",
                List.of(new TaskDefinition("A", "Step", "LOG"))));
        var job = service.submit(id, ExecutionMode.SEQUENTIAL);
        assertEquals(io.flowforge.core.async.WorkflowQueue.Admission.ACCEPTED, job.admission());
        var heartbeat = """
                SELECT heartbeat_at FROM flowforge_worker_leases l
                JOIN workflow_executions e ON l.worker_id = e.async_owner
                WHERE e.execution_id = ? AND NOT l.revoked
                """;
        var initial = jdbc.queryForObject(heartbeat, java.sql.Timestamp.class, job.executionId());
        long started = System.nanoTime();
        while (System.nanoTime() - started < TimeUnit.SECONDS.toNanos(15)) {
            var now = jdbc.queryForObject(heartbeat, java.sql.Timestamp.class, job.executionId());
            if (now.after(initial) && repo.findById(job.executionId()).orElseThrow().getStatus()
                    == WorkflowStatus.COMPLETED) return;
            Thread.sleep(100);
        }
        fail("No heartbeat advancement or no terminal commit");
    }
}
