package io.flowforge.security.account;

import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@Profile("postgres & jwt")
public class IdentityController {
    private final AccessTokens tokens;
    private final UserAccountRepository users;

    public IdentityController(AccessTokens tokens, UserAccountRepository users) {
        this.tokens = tokens;
        this.users = users;
    }

    @GetMapping("/api/v1/auth/me")
    public ResponseEntity<?> me(@RequestHeader(value = "Authorization", required = false) String header) {
        String token = header != null && header.regionMatches(true, 0, "Bearer ", 0, 7)
                ? header.substring(7) : null;
        var user = tokens.subject(token).flatMap(users::findById).filter(UserAccount::active);
        if (user.isEmpty()) {
            return ResponseEntity.status(401).header("WWW-Authenticate", "Bearer")
                    .cacheControl(CacheControl.noStore()).body(Map.of("message", "Authentication required."));
        }
        var account = user.get();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new AccountAuthController.Identity(account.id(), account.email(), account.role()));
    }
}
