package io.flowforge.security.account;

import io.flowforge.security.PasswordService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@SpringBootTest(properties = {"flowforge.async.leases-enabled=false", "flowforge.async.reconcile-interrupted=false"})
@ActiveProfiles("postgres")
@Timeout(30)
class UserAccountRepositoryTest {
    @Container
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired UserAccountRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordService passwords;
    private static final String INPUT = "demo password for integration tests";
    private static final String HASH = new PasswordService().hash(INPUT);
    private final String email = UUID.randomUUID() + "@example.org";

    @Test void roundTrip() {
        var account = users.insertUser("  " + email.toUpperCase(java.util.Locale.ROOT) + " ", HASH).orElseThrow();
        assertEquals(email, account.email());
        assertEquals(UserAccount.Role.USER, account.role());
        assertTrue(account.active());
        assertEquals(account, users.findById(account.id()).orElseThrow());
        assertEquals(account, users.findByEmail(email).orElseThrow());
        assertFalse(account.toString().contains(HASH));
        String stored = jdbc.queryForObject("SELECT password_hash FROM flowforge_users WHERE id=?",
                String.class, account.id());
        assertEquals(HASH, stored);
        assertTrue(passwords.matches(INPUT, stored));
    }

    @Test void concurrentCreationHasOneWinner() throws Exception {
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> {
                gate.await(5, TimeUnit.SECONDS);
                return users.insertUser(email, HASH);
            });
            var b = pool.submit(() -> {
                gate.await(5, TimeUnit.SECONDS);
                return users.insertUser(email.toUpperCase(java.util.Locale.ROOT), HASH);
            });
            var first = a.get(10, TimeUnit.SECONDS);
            var second = b.get(10, TimeUnit.SECONDS);
            assertNotEquals(first.isPresent(), second.isPresent());
            assertEquals(first.or(() -> second), users.findByEmail(email));
        }
    }

    @Test void togglesActivation() {
        var id = users.insertUser(email, HASH).orElseThrow().id();
        assertTrue(users.setActive(id, false));
        assertFalse(users.findById(id).orElseThrow().active());
        assertTrue(users.setActive(id, true));
        assertTrue(users.findById(id).orElseThrow().active());
    }

    @Test void missingUsers() {
        UUID id = UUID.randomUUID();
        assertTrue(users.findById(id).isEmpty());
        assertTrue(users.findByEmail(email).isEmpty());
        assertFalse(users.setActive(id, false));
    }

    @Test void supportsAdminAndRejectsUnknownRoles() {
        var id = users.insertUser(email, HASH).orElseThrow().id();
        jdbc.update("UPDATE flowforge_users SET account_role='ADMIN' WHERE id=?", id);
        assertEquals(UserAccount.Role.ADMIN, users.findById(id).orElseThrow().role());
        assertThrows(DataIntegrityViolationException.class, () ->
                jdbc.update("UPDATE flowforge_users SET account_role='OTHER' WHERE id=?", id));
    }

    @Test void rejectsPlaintextAtDatabaseBoundary() {
        assertThrows(DataIntegrityViolationException.class, () -> users.insertUser(email, INPUT));
    }

    @Test void rejectsMalformedIdentifiers() {
        for (String invalid : new String[]{null, "", "bad", "a@@b", "@b", "a@", "a b@c", "x".repeat(254)+"@b"}) {
            assertThrows(IllegalArgumentException.class, () -> users.insertUser(invalid, HASH));
        }
    }
}
