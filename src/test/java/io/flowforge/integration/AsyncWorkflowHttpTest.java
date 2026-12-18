package io.flowforge.integration;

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
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"flowforge.async.workers=1", "flowforge.async.queue-capacity=1"})
@ActiveProfiles("postgres")
@Import(AsyncWorkflowHttpTest.TestTasks.class)
class AsyncWorkflowHttpTest {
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
        @Bean Gate gate() { return new Gate(); }
    }

    static class Gate implements TaskExecutor {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        public String getType() { return "ASYNC_GATE"; }
        public Object execute(TaskDefinition task) throws Exception {
            entered.countDown();
            if (!release.await(30, TimeUnit.SECONDS)) throw new IllegalStateException("Gate timed out");
            return "done";
        }
    }

    @Autowired Gate gate;
    @Autowired JdbcTemplate jdbc;
    @LocalServerPort int port;
    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();
    private final String id = "async-" + UUID.randomUUID();
    private final String submit = "/api/v1/workflows/" + id + "/execute-async";

    private HttpResponse<String> request(String path, String body, int expected) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10));
        if (body == null) b.GET();
        else b.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        var response = CLIENT.send(b.build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(expected, response.statusCode(), response.body());
        return response;
    }

    private void create(String type) throws Exception {
        request("/api/v1/workflows", """
                {"id":"%s","name":"Async test","tasks":[{"id":"a","name":"First","type":"%s"}]}
                """.formatted(id, type), 201);
    }

    private String accept(String query, String mode) throws Exception {
        var response = request(submit + query, "", 202);
        var receipt = JSON.readTree(response.body());
        assertEquals(id, receipt.get("workflowId").asText());
        assertEquals(mode, receipt.get("mode").asText());
        String path = "/api/v1/executions/" + UUID.fromString(receipt.get("executionId").asText());
        assertEquals(path, receipt.get("statusUrl").asText());
        assertEquals(path, response.headers().firstValue("Location").orElseThrow());
        return path;
    }

    private String status(String path) throws Exception {
        var run = JSON.readTree(request(path, null, 200).body());
        assertEquals(id, run.get("workflowId").asText());
        assertEquals(path, "/api/v1/executions/" + run.get("executionId").asText());
        return run.get("status").asText();
    }

    private void awaitCompleted(String path) throws Exception {
        long start = System.nanoTime();
        String current;
        do {
            current = status(path);
            if ("COMPLETED".equals(current)) return;
            if ("FAILED".equals(current)) break;
            Thread.sleep(50);
        } while (System.nanoTime() - start < TimeUnit.SECONDS.toNanos(10));
        fail(path + " ended polling with " + current);
    }

    @Test void boundsWaitingWorkAndRejectsWithoutSaving() throws Exception {
        create("ASYNC_GATE");
        String first, second;
        try {
            first = accept("", "SEQUENTIAL");
            assertTrue(gate.entered.await(5, TimeUnit.SECONDS));
            assertEquals("RUNNING", status(first));
            var running = JSON.readTree(request(first, null, 200).body());
            assertEquals("RUNNING", running.get("tasks").get(0).get("status").asText());
            assertFalse(running.get("startedAt").isNull());
            var all = JSON.readTree(request("/api/v1/executions", null, 200).body());
            boolean seen = false;
            for (var row : all) {
                if (id.equals(row.get("workflowId").asText())) {
                    assertEquals("RUNNING", row.get("status").asText());
                    seen = true;
                }
            }
            assertTrue(seen);
            second = accept("?mode=SEQUENTIAL", "SEQUENTIAL");
            assertNotEquals(first, second);
            assertEquals("PENDING", status(second));
            var rejected = request(submit, "", 503);
            assertEquals("1", rejected.headers().firstValue("Retry-After").orElseThrow());
            assertEquals("FULL", JSON.readTree(rejected.body()).get("details").get("queue").asText());
            assertEquals(2, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM workflow_executions WHERE workflow_id = ?", Integer.class, id).intValue());
        } finally {
            gate.release.countDown();
        }
        awaitCompleted(first);
        awaitCompleted(second);
    }

    @Test void acceptsExplicitParallelExecution() throws Exception {
        create("LOG");
        awaitCompleted(accept("?mode=PARALLEL", "PARALLEL"));
    }

    @Test void missingWorkflowReturns404() throws Exception {
        request(submit, "", 404);
    }

    @Test void invalidModeReturns400() throws Exception {
        request(submit + "?mode=INVALID", "", 400);
    }
}
