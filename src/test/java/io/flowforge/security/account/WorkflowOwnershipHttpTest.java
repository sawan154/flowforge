package io.flowforge.security.account;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;

import java.util.Map;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@ActiveProfiles({"postgres", "jwt"})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"flowforge.async.leases-enabled=false", "flowforge.async.reconcile-interrupted=false"})
class WorkflowOwnershipHttpTest {
    @Container static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");
    private static final String KEY = AccessTokensTest.randomSecret();
    @DynamicPropertySource static void database(DynamicPropertyRegistry r) {
        r.add("FLOWFORGE_JWT_SECRET", () -> KEY);
        r.add("spring.datasource.url", postgres::getJdbcUrl);
        r.add("spring.datasource.username", postgres::getUsername);
        r.add("spring.datasource.password", postgres::getPassword);
    }

    @LocalServerPort int port;
    @Autowired UserAccountRepository users;
    private String email = UUID.randomUUID() + "@example.org";
    private static final String PASSWORD = "local integration test passphrase";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private String post(String path, Object body, int expected) throws Exception {
        String raw = body instanceof String s ? s : JSON.writeValueAsString(body);
        var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/auth/" + path))
                .timeout(Duration.ofSeconds(20)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(raw)).build();
        var response = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
        assertEquals(expected, response.statusCode());
        assertTrue(response.headers().firstValue("cache-control").orElse("").contains("no-store"));
        assertFalse(response.headers().firstValue("set-cookie").isPresent());
        assertFalse(response.body().contains(PASSWORD));
        assertFalse(response.body().contains("$2"));
        return response.body();
    }

    private Map<String, String> credentials() {
        return Map.of("email", email, "password", PASSWORD);
    }

    private String login() throws Exception {
        post("register", credentials(), 202);
        var response = JSON.readTree(post("login", credentials(), 200));
        assertEquals(900, response.get("expiresIn").asInt());
        assertEquals("Bearer", response.get("tokenType").asText());
        assertEquals(email, response.get("user").get("email").asText());
        return response.get("accessToken").asText();
    }

    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    private static final String ADMIN = "/api/v1/admin/accounts/summary";
    private static final String FLOWS = "/api/v1/workflows";
    private static final String RUNS = "/api/v1/executions";
    private final String workflow = "rbac-" + UUID.randomUUID();

    private String call(String method, String path, String token, String body, int expected) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(20));
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (body != null) request.header("Content-Type", "application/json");
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        var res = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(expected, res.statusCode(), method + " " + path);
        assertTrue(res.headers().firstValue("set-cookie").isEmpty());
        if (expected == 401 || expected == 403) {
            assertEquals(expected, JSON.readTree(res.body()).get("status").asInt());
            if (expected == 401) assertEquals("Bearer", res.headers().firstValue("www-authenticate").orElseThrow());
        }
        return res.body();
    }

    private void create(String token) throws Exception {
        String body = JSON.writeValueAsString(Map.of("id", workflow, "name", "Role check",
                "tasks", java.util.List.of(Map.of("id", "A", "name", "Log", "type", "LOG"))));
        call("POST", FLOWS, token, body, 201);
    }

    private void role(String role) {
        assertEquals(1, jdbc.update("UPDATE flowforge_users SET account_role=? WHERE email=?", role, email));
    }

    private String other() throws Exception {
        email = UUID.randomUUID() + "@example.org";
        return login();
    }

    private String execute(String token, boolean async) throws Exception {
        var result = call("POST", FLOWS + "/" + workflow + (async ? "/execute-async" : "/execute"),
                token, "{}", async ? 202 : 201);
        return UUID.fromString(JSON.readTree(result).get("executionId").asText()).toString();
    }

    @Test void assignedToAuthenticatedCreator() throws Exception {
        String owner = login();
        create(owner);
        assertEquals(users.findByEmail(email).orElseThrow().id(), jdbc.queryForObject(
                "SELECT owner_id FROM workflow_ownership WHERE workflow_id=?", UUID.class, workflow));
        call("GET", FLOWS + "/" + workflow, owner, null, 200);
    }

    @Test void otherUserCannotReadOrExecute() throws Exception {
        String owner = login();
        create(owner);
        String stranger = other();
        String path = FLOWS + "/" + workflow;
        call("GET", path, stranger, null, 404);
        call("POST", path + "/execute", stranger, "{}", 404);
        call("POST", path + "/execute-async", stranger, "{}", 404);
        call("DELETE", path, stranger, null, 403);
        assertEquals(0, JSON.readTree(call("GET", path + "/executions", owner, null, 200)).size());
    }

    @Test void filtersBothListsAndHistory() throws Exception {
        String owner = login();
        create(owner);
        String run = execute(owner, false);
        String stranger = other();
        assertTrue(call("GET", FLOWS, owner, null, 200).contains(workflow));
        assertTrue(call("GET", RUNS, owner, null, 200).contains(run));
        assertFalse(call("GET", FLOWS, stranger, null, 200).contains(workflow));
        assertFalse(call("GET", RUNS, stranger, null, 200).contains(run));
        call("GET", FLOWS + "/" + workflow + "/executions", stranger, null, 404);
        call("GET", RUNS + "/" + run, stranger, null, 404);
    }

    @Test void asyncReadsAndCancellationAreScoped() throws Exception {
        String owner = login();
        create(owner);
        String stranger = other();
        String path = RUNS + "/" + execute(owner, true);
        call("POST", path + "/cancel", stranger, "{}", 404);
        call("GET", path, stranger, null, 404);
        call("GET", path, owner, null, 200);
    }

    @Test void adminExecutionBelongsToWorkflowOwner() throws Exception {
        String owner = login();
        create(owner);
        String admin = other();
        role("ADMIN");
        String run = execute(admin, false);
        call("GET", RUNS + "/" + run, owner, null, 200);
        call("GET", RUNS + "/" + run, admin, null, 200);
        role("USER");
        call("GET", RUNS + "/" + run, admin, null, 404);
    }

    @Test void deletionDoesNotTransferHistory() throws Exception {
        String owner = login();
        create(owner);
        String run = execute(owner, false);
        String admin = other();
        role("ADMIN");
        call("DELETE", FLOWS + "/" + workflow, admin, null, 204);
        String stranger = other();
        String body = JSON.writeValueAsString(Map.of("id", workflow, "name", "Reuse",
                "tasks", java.util.List.of(Map.of("id", "A", "name", "Log", "type", "LOG"))));
        call("POST", FLOWS, stranger, body, 409);
        call("GET", RUNS + "/" + run, stranger, null, 404);
        call("GET", RUNS + "/" + run, owner, null, 200);
    }

    @Test void legacyDataIsAdminOnly() throws Exception {
        String token = login();
        create(token);
        jdbc.update("UPDATE workflow_ownership SET owner_id=NULL WHERE workflow_id=?", workflow);
        call("GET", FLOWS + "/" + workflow, token, null, 404);
        assertFalse(call("GET", FLOWS, token, null, 200).contains(workflow));
        role("ADMIN");
        call("GET", FLOWS + "/" + workflow, token, null, 200);
    }

    @Test void duplicateCannotChangeOwner() throws Exception {
        String owner = login();
        create(owner);
        String stranger = other();
        String body = JSON.writeValueAsString(Map.of("id", workflow, "name", "Other",
                "tasks", java.util.List.of(Map.of("id", "A", "name", "Log", "type", "LOG"))));
        call("POST", FLOWS, stranger, body, 409);
        call("GET", FLOWS + "/" + workflow, stranger, null, 404);
        call("GET", FLOWS + "/" + workflow, owner, null, 200);
    }
}
