package io.flowforge.api;

import org.junit.jupiter.api.Test;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class WorkflowApiTest {

    @LocalServerPort
    private int port;

    private final HttpClient client
            = HttpClient.newHttpClient();

    private final ObjectMapper jsonMapper
            = new ObjectMapper();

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

    private String dagJson(String id) {

        return """
            {
                "id": "%s",
                "name": "DAG Integration Workflow",
                "tasks": [
                    {
                        "id": "D",
                        "name": "Shipment",
                        "type": "LOG",
                        "dependencies": ["B", "C"]
                    },
                    {
                        "id": "B",
                        "name": "Payment",
                        "type": "LOG",
                        "dependencies": ["A"]
                    },
                    {
                        "id": "C",
                        "name": "Inventory",
                        "type": "LOG",
                        "dependencies": ["A"]
                    },
                    {
                        "id": "A",
                        "name": "Validate",
                        "type": "LOG"
                    }
                ]
            }
            """.formatted(id);
    }

    @Test
    void shouldCreateDagWorkflow() throws Exception {

        String id = uniqueId();

        var response = post(
                "/workflows",
                dagJson(id)
        );

        assertEquals(201, response.statusCode());

        JsonNode json
                = jsonMapper.readTree(response.body());

        assertEquals(id, json.get("id").asText());

        assertEquals(4, json.get("tasks").size());

        assertEquals(
                2,
                json.get("tasks")
                        .get(0)
                        .get("dependencies")
                        .size()
        );
    }

    @Test
    void shouldRetrieveDagDependencies() throws Exception {

        String id = uniqueId();

        assertEquals(
                201,
                post("/workflows", dagJson(id)).statusCode()
        );

        var response = get("/workflows/" + id);

        assertEquals(200, response.statusCode());

        JsonNode json
                = jsonMapper.readTree(response.body());

        JsonNode dependencies
                = json.get("tasks")
                        .get(0)
                        .get("dependencies");

        assertEquals("B", dependencies.get(0).asText());
        assertEquals("C", dependencies.get(1).asText());
    }

    @Test
    void shouldExecuteDagWorkflow() throws Exception {

        String id = uniqueId();

        post("/workflows", dagJson(id));

        var response = post(
                "/workflows/" + id + "/execute",
                ""
        );

        assertEquals(201, response.statusCode());

        JsonNode json
                = jsonMapper.readTree(response.body());

        assertEquals(
                "COMPLETED",
                json.get("status").asText()
        );

        assertEquals(4, json.get("tasks").size());

        for (JsonNode task : json.get("tasks")) {

            assertEquals(
                    "COMPLETED",
                    task.get("status").asText()
            );
        }
    }

    @Test
    void shouldRejectCircularDependencies() throws Exception {

        String id = uniqueId();

        var response = post("/workflows", """
            {
                "id": "%s",
                "name": "Circular Workflow",
                "tasks": [
                    {
                        "id": "A",
                        "name": "First",
                        "type": "LOG",
                        "dependencies": ["B"]
                    },
                    {
                        "id": "B",
                        "name": "Second",
                        "type": "LOG",
                        "dependencies": ["A"]
                    }
                ]
            }
            """.formatted(id));

        assertEquals(400, response.statusCode());

        assertTrue(
                response.body().contains(
                        "Circular dependency detected"
                )
        );

        assertEquals(
                404,
                get("/workflows/" + id).statusCode()
        );
    }

    @Test
    void shouldRejectUnknownDependency() throws Exception {

        var response = post("/workflows", """
            {
                "id": "%s",
                "name": "Unknown Dependency",
                "tasks": [
                    {
                        "id": "A",
                        "name": "First",
                        "type": "LOG",
                        "dependencies": ["UNKNOWN"]
                    }
                ]
            }
            """.formatted(uniqueId()));

        assertEquals(400, response.statusCode());
    }

    @Test
    void shouldRejectSelfDependency() throws Exception {

        var response = post("/workflows", """
            {
                "id": "%s",
                "name": "Self Dependency",
                "tasks": [
                    {
                        "id": "A",
                        "name": "First",
                        "type": "LOG",
                        "dependencies": ["A"]
                    }
                ]
            }
            """.formatted(uniqueId()));

        assertEquals(400, response.statusCode());
    }

    @Test
    void shouldRejectDuplicateDependencies() throws Exception {

        var response = post("/workflows", """
            {
                "id": "%s",
                "name": "Duplicate Dependencies",
                "tasks": [
                    {
                        "id": "A",
                        "name": "First",
                        "type": "LOG"
                    },
                    {
                        "id": "B",
                        "name": "Second",
                        "type": "LOG",
                        "dependencies": ["A", "A"]
                    }
                ]
            }
            """.formatted(uniqueId()));

        assertEquals(400, response.statusCode());
    }

    @Test
    void shouldRejectBlankDependency() throws Exception {

        var response = post("/workflows", """
            {
                "id": "%s",
                "name": "Blank Dependency",
                "tasks": [
                    {
                        "id": "A",
                        "name": "First",
                        "type": "LOG",
                        "dependencies": [" "]
                    }
                ]
            }
            """.formatted(uniqueId()));

        assertEquals(400, response.statusCode());
    }

    @Test
    void shouldRejectNullDependencyElement() throws Exception {

        var response = post("/workflows", """
            {
                "id": "%s",
                "name": "Null Dependency",
                "tasks": [
                    {
                        "id": "A",
                        "name": "First",
                        "type": "LOG",
                        "dependencies": [null]
                    }
                ]
            }
            """.formatted(uniqueId()));

        assertEquals(400, response.statusCode());
    }

    @Test
    void shouldPreserveLegacyWorkflowRequests()
            throws Exception {

        String id = uniqueId();

        var response = post(
                "/workflows",
                workflowJson(id)
        );

        assertEquals(201, response.statusCode());

        JsonNode json
                = jsonMapper.readTree(response.body());

        for (JsonNode task : json.get("tasks")) {

            assertEquals(
                    0,
                    task.get("dependencies").size()
            );
        }
    }

    @Test
    void shouldPreserveDependenciesInExecutionHistory()
            throws Exception {

        String id = uniqueId();

        post("/workflows", dagJson(id));

        var execution = post(
                "/workflows/" + id + "/execute",
                ""
        );

        assertEquals(201, execution.statusCode());

        var response = get(
                "/workflows/" + id + "/executions"
        );

        assertEquals(200, response.statusCode());

        JsonNode history
                = jsonMapper.readTree(response.body());

        assertEquals(1, history.size());

        JsonNode task = history.get(0)
                .get("tasks")
                .get(0);

        assertEquals("D", task.get("taskId").asText());

        assertEquals(
                2,
                task.get("dependencies").size()
        );
    }

    @Test
    void shouldPropagateDagFailureThroughApi()
            throws Exception {

        String id = uniqueId();

        var creation = post("/workflows", """
            {
                "id": "%s",
                "name": "Failure Propagation",
                "tasks": [
                    {
                        "id": "A",
                        "name": "Validation",
                        "type": "LOG"
                    },
                    {
                        "id": "B",
                        "name": "Failing Task",
                        "type": "UNKNOWN",
                        "dependencies": ["A"]
                    },
                    {
                        "id": "C",
                        "name": "Independent Task",
                        "type": "LOG",
                        "dependencies": ["A"]
                    },
                    {
                        "id": "D",
                        "name": "Dependent Task",
                        "type": "LOG",
                        "dependencies": ["B"]
                    }
                ]
            }
            """.formatted(id));

        assertEquals(201, creation.statusCode());

        var response = post(
                "/workflows/" + id + "/execute",
                ""
        );

        assertEquals(201, response.statusCode());

        JsonNode json
                = jsonMapper.readTree(response.body());

        assertEquals(
                "FAILED",
                json.get("status").asText()
        );

        JsonNode tasks = json.get("tasks");

        assertEquals(
                "COMPLETED",
                tasks.get(0).get("status").asText()
        );

        assertEquals(
                "FAILED",
                tasks.get(1).get("status").asText()
        );

        assertEquals(
                "COMPLETED",
                tasks.get(2).get("status").asText()
        );

        assertEquals(
                "SKIPPED",
                tasks.get(3).get("status").asText()
        );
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

    @Test
    void shouldExecuteWorkflowInSequentialMode()
            throws Exception {

        String id = uniqueId();

        var creation = post(
                "/workflows",
                dagJson(id)
        );

        assertEquals(201, creation.statusCode());

        var response = post(
                "/workflows/" + id
                + "/execute?mode=SEQUENTIAL",
                ""
        );

        assertEquals(201, response.statusCode());

        JsonNode json
                = jsonMapper.readTree(response.body());

        assertEquals(
                "COMPLETED",
                json.get("status").asText()
        );

        assertEquals(
                4,
                json.get("tasks").size()
        );
    }

    @Test
    void shouldExecuteWorkflowInParallelMode()
            throws Exception {

        String id = uniqueId();

        var creation = post(
                "/workflows",
                dagJson(id)
        );

        assertEquals(201, creation.statusCode());

        var response = post(
                "/workflows/" + id
                + "/execute?mode=PARALLEL",
                ""
        );

        assertEquals(201, response.statusCode());

        JsonNode json
                = jsonMapper.readTree(response.body());

        assertEquals(
                "COMPLETED",
                json.get("status").asText()
        );

        assertEquals(
                4,
                json.get("tasks").size()
        );

        for (JsonNode task : json.get("tasks")) {

            assertEquals(
                    "COMPLETED",
                    task.get("status").asText()
            );
        }
    }

    @Test
    void shouldExecuteWorkflowInAutoMode()
            throws Exception {

        String id = uniqueId();

        var creation = post(
                "/workflows",
                dagJson(id)
        );

        assertEquals(201, creation.statusCode());

        var response = post(
                "/workflows/" + id + "/execute?mode=AUTO",
                ""
        );

        assertEquals(201, response.statusCode());

        JsonNode json
                = jsonMapper.readTree(response.body());

        assertEquals(
                "COMPLETED",
                json.get("status").asText()
        );

        assertEquals(
                4,
                json.get("tasks").size()
        );
    }

    @Test
    void shouldRejectInvalidExecutionMode()
            throws Exception {

        String id = uniqueId();

        var creation = post(
                "/workflows",
                workflowJson(id)
        );

        assertEquals(201, creation.statusCode());

        var response = post(
                "/workflows/" + id + "/execute?mode=INVALID",
                ""
        );

        assertEquals(400, response.statusCode());

        assertTrue(
                response.body().contains("Invalid parameter: mode")
        );

        var history = get(
                "/workflows/" + id + "/executions"
        );

        assertEquals(200, history.statusCode());

        assertEquals(
                0,
                jsonMapper.readTree(history.body()).size()
        );
    }

    @Test
    void shouldRejectLowercaseExecutionMode()
            throws Exception {

        String id = uniqueId();

        var creation = post(
                "/workflows",
                workflowJson(id)
        );

        assertEquals(201, creation.statusCode());

        var response = post(
                "/workflows/" + id
                + "/execute?mode=parallel",
                ""
        );

        assertEquals(400, response.statusCode());
    }

    @Test
    void shouldReturnNotFoundForMissingParallelWorkflow()
            throws Exception {

        var response = post(
                "/workflows/" + uniqueId()
                + "/execute?mode=PARALLEL",
                ""
        );

        assertEquals(404, response.statusCode());
    }

    @Test
    void shouldReturnExecutionLocationForParallelMode()
            throws Exception {

        String id = uniqueId();

        var creation = post(
                "/workflows",
                workflowJson(id)
        );

        assertEquals(201, creation.statusCode());

        var response = post(
                "/workflows/" + id
                + "/execute?mode=PARALLEL",
                ""
        );

        assertEquals(201, response.statusCode());

        JsonNode json
                = jsonMapper.readTree(response.body());

        String executionId
                = json.get("executionId").asText();

        String location = response.headers()
                .firstValue("Location")
                .orElseThrow();

        URI locationUri = URI.create(location);

        assertEquals(
                "/api/v1/executions/" + executionId,
                locationUri.getPath()
        );

        assertNull(locationUri.getQuery());
    }

    @Test
    void shouldRetrieveParallelExecutionById()
            throws Exception {

        String id = uniqueId();

        var creation = post(
                "/workflows",
                dagJson(id)
        );

        assertEquals(201, creation.statusCode());

        var execution = post(
                "/workflows/" + id
                + "/execute?mode=PARALLEL",
                ""
        );

        assertEquals(201, execution.statusCode());

        JsonNode result
                = jsonMapper.readTree(execution.body());

        String executionId
                = result.get("executionId").asText();

        var response = get(
                "/executions/" + executionId
        );

        assertEquals(200, response.statusCode());

        JsonNode restored
                = jsonMapper.readTree(response.body());

        assertEquals(
                executionId,
                restored.get("executionId").asText()
        );

        assertEquals(
                "COMPLETED",
                restored.get("status").asText()
        );

        assertEquals(
                4,
                restored.get("tasks").size()
        );
    }

    @Test
    void shouldMaintainHistoryAcrossExecutionModes()
            throws Exception {

        String id = uniqueId();

        var creation = post(
                "/workflows",
                dagJson(id)
        );

        assertEquals(201, creation.statusCode());

        String[] modes = {
            "SEQUENTIAL",
            "PARALLEL",
            "AUTO"
        };

        for (String mode : modes) {

            var execution = post(
                    "/workflows/" + id
                    + "/execute?mode=" + mode,
                    ""
            );

            assertEquals(
                    201,
                    execution.statusCode()
            );
        }

        var history = get(
                "/workflows/" + id + "/executions"
        );

        assertEquals(200, history.statusCode());

        JsonNode executions
                = jsonMapper.readTree(history.body());

        assertEquals(3, executions.size());

        for (JsonNode execution : executions) {

            assertEquals(
                    "COMPLETED",
                    execution.get("status").asText()
            );
        }
    }

    @Test
    void shouldContinueIndependentTasksAfterParallelFailure()
            throws Exception {

        String id = uniqueId();

        var creation = post("/workflows", """
            {
                "id": "%s",
                "name": "Parallel Failure Test",
                "tasks": [
                    {
                        "id": "A",
                        "name": "Start",
                        "type": "LOG"
                    },
                    {
                        "id": "B",
                        "name": "Failing Task",
                        "type": "UNKNOWN",
                        "dependencies": ["A"]
                    },
                    {
                        "id": "C",
                        "name": "Independent Task",
                        "type": "LOG",
                        "dependencies": ["A"]
                    },
                    {
                        "id": "D",
                        "name": "Dependent Task",
                        "type": "LOG",
                        "dependencies": ["B"]
                    }
                ]
            }
            """.formatted(id));

        assertEquals(201, creation.statusCode());

        var response = post(
                "/workflows/" + id
                + "/execute?mode=PARALLEL",
                ""
        );

        assertEquals(201, response.statusCode());

        JsonNode json
                = jsonMapper.readTree(response.body());

        assertEquals(
                "FAILED",
                json.get("status").asText()
        );

        JsonNode tasks = json.get("tasks");

        assertEquals(4, tasks.size());

        assertEquals(
                "COMPLETED",
                tasks.get(0).get("status").asText()
        );

        assertEquals(
                "FAILED",
                tasks.get(1).get("status").asText()
        );

        assertEquals(
                "COMPLETED",
                tasks.get(2).get("status").asText()
        );

        assertEquals(
                "SKIPPED",
                tasks.get(3).get("status").asText()
        );
    }
}
