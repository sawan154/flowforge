package io.flowforge.security.account;

import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

public record UserAccount(UUID id, String email, Role role, boolean active, Instant createdAt) {
    public enum Role { USER, ADMIN }

    public UserAccount {
        Objects.requireNonNull(id);
        Objects.requireNonNull(role);
        Objects.requireNonNull(createdAt);
        email = normalize(email);
    }

    // Printable ASCII except @ on each side. This is a login identifier,
    // not proof of mailbox ownership.
    static String normalize(String raw) {
        if (raw == null) throw new IllegalArgumentException("Email required");
        String email = raw.strip();
        if (email.length() > 254 || !email.matches("[!-?A-~]+@[!-?A-~]+")) {
            throw new IllegalArgumentException("Invalid email");
        }
        return email.toLowerCase(Locale.ROOT);
    }
}
