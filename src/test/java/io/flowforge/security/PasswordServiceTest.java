package io.flowforge.security;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PasswordServiceTest {
    private final PasswordService passwords = new PasswordService();

    @Test
    void saltsIndependentlyAndChecksExactInput() {
        String input = "  sample password for tests  ";
        String hash = passwords.hash(input);
        assertNotEquals(input, hash);
        assertNotEquals(hash, passwords.hash(input));
        assertTrue(hash.startsWith("$2a$12$") || hash.startsWith("$2b$12$"));
        assertTrue(passwords.matches(input, hash));
        assertFalse(passwords.matches(input.trim(), hash));
        assertFalse(passwords.matches("different password", hash));
    }

    @Test
    void rejectsInvalidRegistrationInputs() {
        for (String input : new String[]{null, "", " ".repeat(20), "a".repeat(14),
                "a".repeat(73), "a".repeat(15) + (char) 0, "a".repeat(15) + (char) 0xd800}) {
            assertThrows(IllegalArgumentException.class, () -> passwords.hash(input));
        }
    }

    @Test
    void enforcesUtf8ByteLimitDuringCreationAndVerification() {
        String boundary = Character.toString(0xe9).repeat(36);
        String hash = passwords.hash(boundary);
        assertTrue(passwords.matches(boundary, hash));
        assertFalse(passwords.matches(boundary + "a", hash));
        assertThrows(IllegalArgumentException.class, () -> passwords.hash(boundary + "a"));
    }

    @Test
    void countsUnicodeCodePoints() {
        String symbol = Character.toString(0x1F340);
        assertThrows(IllegalArgumentException.class, () -> passwords.hash(symbol.repeat(14)));
        String input = symbol.repeat(15);
        assertTrue(passwords.matches(input, passwords.hash(input)));
    }

    @Test
    void missingCredentialsCannotMatch() {
        assertFalse(passwords.matches(null, "anything"));
        assertFalse(passwords.matches("example password", null));
        assertFalse(passwords.matches("example password", ""));
    }
}
