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
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@ActiveProfiles("postgres")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"flowforge.async.leases-enabled=false", "flowforge.async.reconcile-interrupted=false"})
class AccountAuthHttpTest {
    @Container static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");
    @DynamicPropertySource static void database(DynamicPropertyRegistry r) {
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

    @Test void registersAndLogsIn() throws Exception {
        post("register", credentials(), 202);
        var result = JSON.readTree(post("login", credentials(), 200));
        assertEquals(3, result.size());
        assertEquals(users.findByEmail(email).orElseThrow().id().toString(), result.get("id").asText());
        assertEquals(email, result.get("email").asText());
        assertEquals("USER", result.get("role").asText());
    }

    @Test void duplicateKeepsOriginalPassword() throws Exception {
        String first = post("register", credentials(), 202);
        var other = Map.of("email", email.toUpperCase(Locale.ROOT), "password", "different test passphrase");
        assertEquals(first, post("register", other, 202));
        post("login", other, 401);
        post("login", credentials(), 200);
    }

    @Test void indistinguishableDenials() throws Exception {
        String unknown = post("login", credentials(), 401);
        post("register", credentials(), 202);
        String wrong = post("login", Map.of("email", email, "password", "incorrect test password"), 401);
        users.setActive(users.findByEmail(email).orElseThrow().id(), false);
        String disabled = post("login", credentials(), 401);
        for (String response : new String[]{unknown, wrong, disabled}) {
            assertEquals("Invalid email or password.", JSON.readTree(response).get("message").asText());
        }
    }

    @Test void rejectsRoleInjection() throws Exception {
        post("register", Map.of("email", email, "password", PASSWORD, "role", "ADMIN"), 400);
        assertTrue(users.findByEmail(email).isEmpty());
    }

    @Test void rejectsWeakPasswords() throws Exception {
        for (String password : new String[]{"too short", "a".repeat(73), " ".repeat(20)}) {
            post("register", Map.of("email", email, "password", password), 400);
        }
        assertTrue(users.findByEmail(email).isEmpty());
    }

    @Test void rejectsMalformedInput() throws Exception {
        for (String path : new String[]{"register", "login"}) {
            post(path, "{", 400);
            post(path, Map.of("email", email), 400);
            post(path, Map.of("email", email, "password", 123456), 400);
            post(path, Map.of("email", "invalid", "password", PASSWORD), 400);
        }
    }

    @Test void canonicalEmailAndExactPassword() throws Exception {
        post("register", Map.of("email", " " + email.toUpperCase(Locale.ROOT) + " ", "password", PASSWORD + " "), 202);
        post("login", credentials(), 401);
        post("login", Map.of("email", email, "password", PASSWORD + " "), 200);
    }
}
