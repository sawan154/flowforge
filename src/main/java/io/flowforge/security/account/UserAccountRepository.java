package io.flowforge.security.account;

import java.util.Optional;
import java.util.UUID;

public interface UserAccountRepository {
    // Empty means that the canonical email is already registered.
    Optional<UserAccount> insertUser(String email, String passwordHash);
    Optional<UserAccount> findById(UUID id);
    Optional<UserAccount> findByEmail(String email);
    boolean setActive(UUID id, boolean active);
}
