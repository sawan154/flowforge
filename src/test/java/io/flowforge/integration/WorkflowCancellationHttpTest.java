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
@Import(WorkflowCancellationHttpTest.TestTasks.class)
class WorkflowCancellationHttpTest {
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


    private void awaitPersisted(String path, String expected) throws Exception {
        UUID executionId = UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
        long start = System.nanoTime();
        do {
            String value = jdbc.queryForObject(
                    "SELECT status FROM workflow_executions WHERE execution_id = ?",
                    String.class, executionId);
            if (expected.equals(value)) {
                assertEquals(expected, status(path));
                return;
            }
            Thread.sleep(50);
        } while (System.nanoTime() - start < TimeUnit.SECONDS.toNanos(10));
        fail("No durable " + expected + " for " + executionId);
    }

    @Test void cancelsWaitingAndRunningThenReusesWorker() throws Exception {
        create("ASYNC_GATE");
        try {
            String active = accept("?mode=PARALLEL", "PARALLEL");
            assertTrue(gate.entered.await(5, TimeUnit.SECONDS));
            String waiting = accept("", "SEQUENTIAL");
            assertEquals("PENDING", status(waiting));
            request(waiting + "/cancel", "", 200);
            awaitPersisted(waiting, "CANCELLED");
            request(waiting + "/cancel", "", 200);
            assertEquals("RUNNING", status(active));
            var receipt = request(active + "/cancel", "", 202);
            assertEquals("CANCELLATION_REQUESTED", JSON.readTree(receipt.body()).get("outcome").asText());
            awaitPersisted(active, "CANCELLED");
            request(active + "/cancel", "", 200);
        } finally {
            gate.release.countDown();
        }
        awaitCompleted(accept("", "SEQUENTIAL"));
    }

    @Test void refusesCompletedExecution() throws Exception {
        create("LOG");
        String path = accept("", "SEQUENTIAL");
        awaitPersisted(path, "COMPLETED");
        request(path + "/cancel", "", 409);
        assertEquals("COMPLETED", status(path));
    }

    @Test void unknownExecutionReturns404() throws Exception {
        request("/api/v1/executions/" + UUID.randomUUID() + "/cancel", "", 404);
    }
}
