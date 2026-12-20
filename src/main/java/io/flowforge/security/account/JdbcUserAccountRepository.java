package io.flowforge.security.account;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
@Profile("postgres")
public class JdbcUserAccountRepository implements UserAccountRepository {
    private static final String FIELDS = "id, email, account_role, active, created_at";
    private static final String SELECT = "SELECT " + FIELDS + " FROM flowforge_users WHERE ";
    private static final RowMapper<UserAccount> ROW = (rs, index) -> new UserAccount(
            rs.getObject("id", UUID.class), rs.getString("email"),
            UserAccount.Role.valueOf(rs.getString("account_role")),
            rs.getBoolean("active"), rs.getTimestamp("created_at").toInstant());

    private final JdbcTemplate jdbc;

    public JdbcUserAccountRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<UserAccount> insertUser(String email, String passwordHash) {
        return jdbc.query("""
                INSERT INTO flowforge_users (id, email, password_hash)
                VALUES (?, ?, ?)
                ON CONFLICT (email) DO NOTHING
                RETURNING
                """ + FIELDS, ROW, UUID.randomUUID(), UserAccount.normalize(email), passwordHash)
                .stream().findFirst();
    }

    @Override
    public Optional<UserAccount> findById(UUID id) {
        return jdbc.query(SELECT + "id = ?", ROW, id).stream().findFirst();
    }

    @Override
    public Optional<UserAccount> findByEmail(String email) {
        return jdbc.query(SELECT + "email = ?", ROW, UserAccount.normalize(email))
                .stream().findFirst();
    }

    @Override
    public boolean setActive(UUID id, boolean active) {
        return jdbc.update("UPDATE flowforge_users SET active = ? WHERE id = ?", active, id) == 1;
    }
}
