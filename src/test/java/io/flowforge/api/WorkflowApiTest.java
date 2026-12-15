
package io.flowforge.api;

import org.junit.jupiter.api.Test;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class WorkflowApiTest {

    @LocalServerPort
    private int port;

    private final HttpClient client =
            HttpClient.newHttpClient();

    private String baseUrl() {
        return "http://localhost:" + port + "/api/v1";
    }

    private String uniqueId() {
        return UUID.randomUUID().toString();
    }

    private String workflowJson(String id) {

        return """
                {
                    "id": "%s",
                    "name": "Integration Workflow",
                    "tasks": [
                        {
                            "id": "t1",
                            "name": "First Task",
                            "type": "LOG"
                        },
                        {
                            "id": "t2",
                            "name": "Second Task",
                            "type": "LOG"
                        }
                    ]
                }
                """.formatted(id);
    }

    private HttpResponse<String> post(
            String path, String body) throws Exception {

        var request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl() + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();

        return client.send(
                request,
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(
            String path) throws Exception {

        var request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl() + path))
                .GET()
                .build();

        return client.send(
                request,
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> delete(
            String path) throws Exception {

        var request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl() + path))
                .DELETE()
                .build();

        return client.send(
                request,
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void shouldCreateWorkflow() throws Exception {

        String id = uniqueId();

        var response = post(
                "/workflows", workflowJson(id));

        assertEquals(201, response.statusCode());
        assertTrue(response.body().contains(id));
        assertTrue(response.headers()
                .firstValue("Location").isPresent());
    }

    @Test
    void shouldRetrieveWorkflow() throws Exception {

        String id = uniqueId();

        assertEquals(201, post(
                "/workflows",
                workflowJson(id)).statusCode());

        var response = get("/workflows/" + id);

        assertEquals(200, response.statusCode());
        assertTrue(response.body().contains(id));
    }

    @Test
    void shouldRejectDuplicateWorkflow() throws Exception {

        String id = uniqueId();

        assertEquals(201, post(
                "/workflows",
                workflowJson(id)).statusCode());

        var response = post(
                "/workflows", workflowJson(id));

        assertEquals(409, response.statusCode());
    }

    @Test
    void shouldReturnNotFound() throws Exception {

        var response = get(
                "/workflows/" + uniqueId());

        assertEquals(404, response.statusCode());
    }

    @Test
    void shouldRejectInvalidRequest() throws Exception {

        var response = post("/workflows", """
                {
                    "id": "",
                    "name": "",
                    "tasks": []
                }
                """);

        assertEquals(400, response.statusCode());

        assertTrue(response.body()
                .contains("Request validation failed"));
    }

    @Test
    void shouldExecuteWorkflow() throws Exception {

        String id = uniqueId();

        assertEquals(201, post(
                "/workflows",
                workflowJson(id)).statusCode());

        var response = post(
                "/workflows/" + id + "/execute", "");

        assertEquals(201, response.statusCode());

        assertTrue(response.body()
                .contains("COMPLETED"));

        assertTrue(response.headers()
                .firstValue("Location").isPresent());
    }

    @Test
    void shouldRetrieveExecutionHistory() throws Exception {

        String id = uniqueId();

        assertEquals(201, post(
                "/workflows",
                workflowJson(id)).statusCode());

        assertEquals(201, post(
                "/workflows/" + id + "/execute",
                "").statusCode());

        var response = get(
                "/workflows/" + id + "/executions");

        assertEquals(200, response.statusCode());

        assertTrue(response.body()
                .contains("COMPLETED"));
    }

    @Test
    void shouldRetrieveExecutionById() throws Exception {

        String id = uniqueId();

        assertEquals(201, post(
                "/workflows",
                workflowJson(id)).statusCode());

        var execution = post(
                "/workflows/" + id + "/execute", "");

        assertEquals(201, execution.statusCode());

        String location = execution.headers()
                .firstValue("Location")
                .orElseThrow();

        var request = HttpRequest.newBuilder()
                .uri(URI.create(location))
                .GET()
                .build();

        var response = client.send(
                request,
                HttpResponse.BodyHandlers.ofString());

        assertEquals(200, response.statusCode());
        assertTrue(response.body().contains("COMPLETED"));
    }

    @Test
    void shouldDeleteWorkflow() throws Exception {

        String id = uniqueId();

        assertEquals(201, post(
                "/workflows",
                workflowJson(id)).statusCode());

        assertEquals(204,
                delete("/workflows/" + id).statusCode());

        assertEquals(404,
                get("/workflows/" + id).statusCode());
    }

    @Test
    void shouldRejectMalformedJson() throws Exception {

        var response = post(
                "/workflows", "{invalid-json");

        assertEquals(400, response.statusCode());
    }

    @Test
    void shouldRejectInvalidExecutionId() throws Exception {

        var response = get(
                "/executions/not-a-valid-uuid");

        assertEquals(400, response.statusCode());
    }

    @Test
    void shouldListWorkflows() throws Exception {

        String id = uniqueId();

        assertEquals(201, post(
                "/workflows",
                workflowJson(id)).statusCode());

        var response = get("/workflows");

        assertEquals(200, response.statusCode());
        assertTrue(response.body().contains(id));
    }

    @Test
    void shouldListExecutions() throws Exception {

        String id = uniqueId();

        assertEquals(201, post(
                "/workflows",
                workflowJson(id)).statusCode());

        assertEquals(201, post(
                "/workflows/" + id + "/execute",
                "").statusCode());

        var response = get("/executions");

        assertEquals(200, response.statusCode());
        assertTrue(response.body().contains(id));
    }
}
