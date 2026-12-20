package io.flowforge.security.account;

import io.flowforge.security.PasswordService;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.UUID;

@Service
@Profile("postgres")
public class AccountAuthService {
    private final UserAccountRepository users;
    private final PasswordService passwords;
    private final JdbcTemplate jdbc;
    private final String dummyHash;

    public AccountAuthService(UserAccountRepository users, PasswordService passwords, JdbcTemplate jdbc) {
        this.users = users;
        this.passwords = passwords;
        this.jdbc = jdbc;
        this.dummyHash = passwords.hash(UUID.randomUUID().toString());
    }

    public void register(String email, String password) {
        String canonical = UserAccount.normalize(email);
        // The database handles races. A duplicate must never overwrite the account.
        users.insertUser(canonical, passwords.hash(password));
    }

    public Optional<UserAccount> verify(String email, String password) {
        var row = jdbc.query("""
                SELECT id, email, account_role, active, created_at, password_hash
                FROM flowforge_users WHERE email = ?
                """, (rs, i) -> new Credential(new UserAccount(
                    rs.getObject("id", UUID.class), rs.getString("email"),
                    UserAccount.Role.valueOf(rs.getString("account_role")),
                    rs.getBoolean("active"), rs.getTimestamp("created_at").toInstant()),
                    rs.getString("password_hash")), UserAccount.normalize(email))
                .stream().findFirst();
        // Do the BCrypt work even for unknown and disabled accounts.
        boolean valid = passwords.matches(password, row.map(Credential::hash).orElse(dummyHash));
        return row.map(Credential::account).filter(account -> valid && account.active());
    }

    private record Credential(UserAccount account, String hash) {
        @Override public String toString() { return "Credential[redacted]"; }
    }
}
