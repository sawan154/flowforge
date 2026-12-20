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
class RoleAccessHttpTest {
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
    private final String email = UUID.randomUUID() + "@example.org";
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

    @Test void anonymousReadsRejected() throws Exception {
        for (var path : java.util.List.of(FLOWS, RUNS, ADMIN, FLOWS + "/demo",
                FLOWS + "/demo/executions", RUNS + "/" + UUID.randomUUID())) {
            call("GET", path, null, null, 401);
        }
    }
    @Test void anonymousWritesRejectedBeforeProcessing() throws Exception {
        for (var path : java.util.List.of(FLOWS, FLOWS + "/demo/execute",
                FLOWS + "/demo/execute-async", RUNS + "/" + UUID.randomUUID() + "/cancel")) {
            call("POST", path, null, "{}", 401);
        }
        call("DELETE", FLOWS + "/demo", null, null, 401);
    }
    @Test void invalidBearerRejected() throws Exception {
        call("GET", FLOWS, "invalid", null, 401);
    }
    @Test void userCanRunAndRead() throws Exception {
        String token = login();
        create(token);
        String path = FLOWS + "/" + workflow;
        call("GET", path, token, null, 200);
        String id = JSON.readTree(call("POST", path + "/execute", token, "{}", 201))
                .get("executionId").asText();
        call("GET", RUNS + "/" + UUID.fromString(id), token, null, 200);
        call("GET", path + "/executions", token, null, 200);
        call("GET", RUNS, token, null, 200);
        call("GET", FLOWS, null, null, 401);
    }
    @Test void userCannotDelete() throws Exception {
        String token = login();
        create(token);
        call("DELETE", FLOWS + "/" + workflow, token, null, 403);
        call("GET", FLOWS + "/" + workflow, token, null, 200);
    }
    @Test void userCannotViewSummary() throws Exception {
        call("GET", ADMIN, login(), null, 403);
    }
    @Test void adminCanDelete() throws Exception {
        String token = login();
        role("ADMIN");
        create(token);
        call("DELETE", FLOWS + "/" + workflow, token, null, 204);
        call("GET", FLOWS + "/" + workflow, token, null, 404);
    }
    @Test void privilegesReflectCurrentRole() throws Exception {
        String token = login();
        role("ADMIN");
        var summary = JSON.readTree(call("GET", ADMIN, token, null, 200));
        assertEquals(3, summary.size());
        assertTrue(summary.get("admins").asInt() >= 1);
        role("USER");
        call("GET", ADMIN, token, null, 403);
    }
    @Test void disabledAdminDenied() throws Exception {
        String token = login();
        role("ADMIN");
        users.setActive(users.findByEmail(email).orElseThrow().id(), false);
        call("GET", ADMIN, token, null, 401);
        call("GET", FLOWS, token, null, 401);
    }
    @Test void unknownRouteDenied() throws Exception {
        call("GET", "/api/v1/unlisted", login(), null, 403);
    }
    @Test void publicHealth() throws Exception {
        call("GET", "/actuator/health", null, null, 200);
    }
    @Test void userCanSubmitAsync() throws Exception {
        String token = login();
        create(token);
        var receipt = JSON.readTree(call("POST", FLOWS + "/" + workflow + "/execute-async?mode=SEQUENTIAL",
                token, "{}", 202));
        assertNotNull(UUID.fromString(receipt.get("executionId").asText()));
    }
    @Test void authorizedCancellationReachesController() throws Exception {
        call("POST", RUNS + "/" + UUID.randomUUID() + "/cancel", login(), null, 404);
    }
}
