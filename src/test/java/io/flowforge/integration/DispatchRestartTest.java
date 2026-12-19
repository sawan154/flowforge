package io.flowforge.integration;

import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import io.flowforge.core.executor.TaskExecutor;
import io.flowforge.core.model.*;
import io.flowforge.repository.ExecutionRepository;
import io.flowforge.service.DurableDispatch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
class DispatchRestartTest {
    @Container
    static final PostgreSQLContainer db = new PostgreSQLContainer("postgres:17");

    @TestConfiguration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @ComponentScan(basePackages = "io.flowforge", excludeFilters = {
            @ComponentScan.Filter(type = FilterType.ANNOTATION,
                    classes = {TestConfiguration.class, SpringBootApplication.class}),
            @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*Test([$].*)?")
    })
    static class ProbeConfig {
        @Bean TaskExecutor restartProbe(JdbcTemplate jdbc) {
            return new TaskExecutor() {
                public String getType() { return "RESTART_PROBE"; }
                public Object execute(TaskDefinition task) {
                    jdbc.update("INSERT INTO restart_effects(task_id) VALUES (?)", task.id());
                    return "recorded";
                }
            };
        }
    }

    private ConfigurableApplicationContext boot() {
        var app = new SpringApplication(ProbeConfig.class);
        app.setRegisterShutdownHook(false);
        return app.run("--spring.profiles.active=postgres", "--server.port=0",
                "--flowforge.async.reconcile-interrupted=true",
                "--spring.datasource.url=" + db.getJdbcUrl(),
                "--spring.datasource.username=" + db.getUsername(),
                "--spring.datasource.password=" + db.getPassword());
    }

    private WorkflowExecution run(String id) {
        return new WorkflowExecution(new WorkflowDefinition("restart-" + id, "Restart test",
                List.of(new TaskDefinition(id, "Write effect", "RESTART_PROBE"))));
    }

    private void check(ConfigurableApplicationContext ctx, UUID interrupted, UUID pending) throws Exception {
        var repo = ctx.getBean(ExecutionRepository.class);
        var jdbc = ctx.getBean(JdbcTemplate.class);
        long start = System.nanoTime();
        while (!repo.findById(pending).orElseThrow().isTerminal()
                && System.nanoTime() - start < TimeUnit.SECONDS.toNanos(15)) {
            Thread.sleep(50);
        }
        assertEquals(WorkflowStatus.COMPLETED, repo.findById(pending).orElseThrow().getStatus());
        var failed = repo.findById(interrupted).orElseThrow();
        assertEquals(WorkflowStatus.FAILED, failed.getStatus());
        assertEquals(DurableDispatch.INTERRUPTED, failed.getErrorMessage());
        assertEquals(List.of("interrupted", "waiting"), jdbc.queryForList(
                "SELECT task_id FROM restart_effects ORDER BY task_id", String.class));
    }

    @Test @Timeout(150)
    void restartsTwiceWithOnePendingAndOneAlreadyEffectiveTask() throws Exception {
        var active = run("interrupted");
        var waiting = run("waiting");
        try (var first = boot()) {
            first.getBean(JdbcTemplate.class).execute("CREATE TABLE restart_effects(task_id TEXT NOT NULL)");
            var store = first.getBean(DurableDispatch.class);
            store.submit(active, ExecutionMode.SEQUENTIAL);
            assertTrue(store.claim(active.getExecutionId(), ExecutionMode.SEQUENTIAL));
            // Simulate a crash after the side effect but before terminal state was saved.
            first.getBean("restartProbe", TaskExecutor.class).execute(active.getDefinition().tasks().getFirst());
            store.submit(waiting, ExecutionMode.SEQUENTIAL);
        }
        try (var second = boot()) {
            check(second, active.getExecutionId(), waiting.getExecutionId());
        }
        try (var third = boot()) {
            check(third, active.getExecutionId(), waiting.getExecutionId());
        }
    }
}
