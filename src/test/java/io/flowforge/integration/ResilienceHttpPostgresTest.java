package io.flowforge.integration;

import io.flowforge.core.exception.RetryableTaskException;
import io.flowforge.core.executor.TaskExecutor;
import io.flowforge.core.model.TaskDefinition;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("postgres")
@Import(ResilienceHttpPostgresTest.TestTasks.class)
class ResilienceHttpPostgresTest {
    @Container
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestTasks {
        @Bean
        TaskExecutor transientFailureExecutor() {
            return new TaskExecutor() {
                // Each test creates a unique task ID and executes that workflow once.
                private final ConcurrentHashMap<String, Integer> calls = new ConcurrentHashMap<>();

                @Override
                public String getType() {
                    return "RETRY_TEST";
                }

                @Override
                public Object execute(TaskDefinition task) throws Exception {
                    if (calls.merge(task.id(), 1, Integer::sum) <= 2) {
                        throw new RetryableTaskException("Simulated upstream failure");
                    }
                    return "recovered";
                }
            };
        }
    }

    @LocalServerPort
    private int port;
    @Autowired
    private JdbcTemplate jdbc;

    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();
    private final String id = "wf-" + UUID.randomUUID();
    private final String workflow = "/workflows/" + id;

    private JsonNode request(String path, String body, int expected) throws Exception {
        var builder = HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/api/v1" + path))
                .timeout(Duration.ofSeconds(20));
        if (body == null) {
            builder.GET();
        } else {
            builder.header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body));
        }
        var response = CLIENT.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(expected, response.statusCode(), () -> path + " " + response.body());
        return JSON.readTree(response.body());
    }

    private String payload(int attempts, int maxDelay) {
        return """
                {"id":"%s","name":"Order","tasks":[
                  {"id":"%s","name":"Check","type":"RETRY_TEST",
                   "resilience":{"maxAttempts":%d,"initialDelayMs":10,
                     "backoffMultiplier":2.0,"maxDelayMs":%d,
                     "timeoutMs":5000,"jitterStrategy":"NONE"}},
                  {"id":"audit","name":"Audit","type":"LOG"},
                  {"id":"finish","name":"Finish","type":"LOG","dependencies":["%s","audit"]}
                ]}
                """.formatted(id, id, attempts, maxDelay, id);
    }

    private JsonNode task(JsonNode execution, String taskId) {
        for (JsonNode item : execution.get("tasks")) {
            if (taskId.equals(item.get("taskId").asText())) return item;
        }
        throw new AssertionError("Missing task " + taskId + " in " + execution);
    }

    private void verifyRecovery(String mode) throws Exception {
        request("/workflows", payload(3, 100), 201);
        var run = request(workflow + "/execute?mode=" + mode, "", 201);
        assertEquals("COMPLETED", run.get("status").asText());
        String executionId = run.get("executionId").asText();
        var saved = request("/executions/" + executionId, null, 200);
        var history = request(workflow + "/executions", null, 200);
        assertEquals(1, history.size());
        assertEquals(executionId, history.get(0).get("executionId").asText());
        var row = task(saved, id);
        assertEquals(task(run, id).get("executionId"), row.get("executionId"));
        assertEquals(row.get("attempts"), task(history.get(0), id).get("attempts"));
        assertEquals("recovered", row.get("result").asText());
        assertEquals(3, row.get("attemptCount").asInt());
        assertEquals(2, row.get("retryCount").asInt());
        assertEquals(30, row.get("totalRetryDelayMs").asInt());
        assertEquals("COMPLETED", task(saved, "finish").get("status").asText());
        var attempts = row.get("attempts");
        assertEquals(3, attempts.size());
        for (int i = 0; i < 3; i++) {
            var attempt = attempts.get(i);
            assertEquals(i + 1, attempt.get("attemptNumber").asInt());
            assertEquals(i == 2, attempt.get("successful").asBoolean());
            assertEquals(i == 0 ? 10 : i == 1 ? 20 : 0, attempt.get("retryDelayMs").asInt());
            if (i < 2) assertEquals("RETRYABLE", attempt.get("failureType").asText());
        }
        assertEquals(3, jdbc.queryForObject("""
                SELECT COUNT(*) FROM task_execution_attempts
                WHERE task_execution_id = ?
                """, Integer.class, UUID.fromString(row.get("executionId").asText())).intValue());
    }

    @Test
    void sequentialRecovery() throws Exception {
        verifyRecovery("SEQUENTIAL");
    }

    @Test
    void parallelRecovery() throws Exception {
        verifyRecovery("PARALLEL");
    }

    @Test
    void automaticRecovery() throws Exception {
        verifyRecovery("AUTO");
    }

    @Test
    void policySurvivesCreationAndReadback() throws Exception {
        var created = request("/workflows", payload(3, 100), 201);
        var loaded = request(workflow, null, 200);
        assertEquals(created.get("tasks"), loaded.get("tasks"));
        var policy = loaded.get("tasks").get(0).get("resilience");
        assertEquals(3, policy.get("maxAttempts").asInt());
        assertEquals(5000, policy.get("timeoutMs").asInt());
        assertEquals("NONE", policy.get("jitterStrategy").asText());
        assertEquals(1, loaded.get("tasks").get(1).get("resilience").get("maxAttempts").asInt());
    }

    @Test
    void exhaustedTaskBlocksItsDependentButPreservesIndependentWork() throws Exception {
        request("/workflows", payload(2, 100), 201);
        var run = request(workflow + "/execute?mode=PARALLEL", "", 201);
        var saved = request("/executions/" + run.get("executionId").asText(), null, 200);
        assertEquals("FAILED", saved.get("status").asText());
        var failed = task(saved, id);
        assertEquals("FAILED", failed.get("status").asText());
        assertEquals(2, failed.get("attemptCount").asInt());
        assertEquals(10, failed.get("totalRetryDelayMs").asInt());
        assertEquals(0, failed.get("attempts").get(1).get("retryDelayMs").asInt());
        assertEquals("COMPLETED", task(saved, "audit").get("status").asText());
        assertEquals("SKIPPED", task(saved, "finish").get("status").asText());
        assertEquals(0, task(saved, "finish").get("attemptCount").asInt());
    }

    @Test
    void invalidDelayRangeWritesNothing() throws Exception {
        var error = request("/workflows", payload(3, 5), 400);
        assertTrue(error.get("details").has("tasks[0].resilience.maxDelayMs"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM workflows WHERE id = ?",
                Integer.class, id).intValue());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM workflow_tasks WHERE workflow_id = ?",
                Integer.class, id).intValue());
    }
}
