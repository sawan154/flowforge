package io.flowforge.security.account;

import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("postgres & jwt")
public class AccountSummaryController {
    private final JdbcTemplate jdbc;

    public AccountSummaryController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/v1/admin/accounts/summary")
    public ResponseEntity<Summary> summary() {
        var result = jdbc.queryForObject("""
                SELECT count(*), count(*) FILTER (WHERE active),
                       count(*) FILTER (WHERE account_role = 'ADMIN')
                FROM flowforge_users
                """, (rs, i) -> new Summary(rs.getLong(1), rs.getLong(2), rs.getLong(3)));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }

    public record Summary(long total, long active, long admins) {}
}
