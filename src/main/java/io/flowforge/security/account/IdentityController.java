package io.flowforge.security.account;

import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("postgres & jwt")
public class IdentityController {
    @GetMapping("/api/v1/auth/me")
    public ResponseEntity<AccountAuthController.Identity> me(@AuthenticationPrincipal UserAccount account) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new AccountAuthController.Identity(account.id(), account.email(), account.role()));
    }
}
