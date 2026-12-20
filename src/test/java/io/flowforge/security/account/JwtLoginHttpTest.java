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
class JwtLoginHttpTest {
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

    private String me(String header, int expected) throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/auth/me"))
                .timeout(Duration.ofSeconds(10));
        if (header != null) req.header("Authorization", header);
        var res = HTTP.send(req.GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(expected, res.statusCode());
        assertTrue(res.headers().firstValue("cache-control").orElse("").contains("no-store"));
        if (expected == 401) assertEquals("Bearer", res.headers().firstValue("www-authenticate").orElseThrow());
        return res.body();
    }

    @Test void authenticatedIdentity() throws Exception {
        var body = JSON.readTree(me("Bearer " + login(), 200));
        assertEquals(3, body.size());
        assertEquals(email, body.get("email").asText());
        assertEquals("USER", body.get("role").asText());
        assertEquals(users.findByEmail(email).orElseThrow().id().toString(), body.get("id").asText());
    }
    @Test void disabledAfterLogin() throws Exception {
        String token = login();
        users.setActive(users.findByEmail(email).orElseThrow().id(), false);
        me("Bearer " + token, 401);
    }
    @Test void credentialsRequired() throws Exception {
        me(null, 401);
        me("Basic example", 401);
        me("Bearer invalid", 401);
    }
    @Test void deniedLoginHasNoToken() throws Exception {
        post("register", credentials(), 202);
        String error = post("login", Map.of("email", email, "password", "wrong password"), 401);
        assertFalse(error.contains("accessToken"));
    }
}
