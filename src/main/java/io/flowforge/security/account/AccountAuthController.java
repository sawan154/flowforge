package io.flowforge.security.account;

import io.flowforge.api.dto.ApiError;
import org.springframework.beans.factory.ObjectProvider;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;


import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@RestController
@Profile("postgres")
@RequestMapping(value = "/api/v1/auth", produces = "application/json")
public class AccountAuthController {
    private final AccountAuthService auth;

    private final ObjectProvider<AccessTokens> tokens;

    public AccountAuthController(AccountAuthService auth, ObjectProvider<AccessTokens> tokens) {
        this.tokens = tokens;
        this.auth = auth;
    }

    @PostMapping(value = "/register", consumes = "application/json")
    public ResponseEntity<?> register(@RequestBody Map<String, Object> body) {
        validate(body);
        auth.register((String) body.get("email"), (String) body.get("password"));
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                .body(Map.of("message", "Registration request received."));
    }

    @PostMapping(value = "/login", consumes = "application/json")
    public ResponseEntity<?> login(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        validate(body);
        var result = auth.verify((String) body.get("email"), (String) body.get("password"));
        if (result.isEmpty()) {
            return error(HttpStatus.UNAUTHORIZED, "Invalid email or password.", request);
        }
        var user = result.get();
        var issuer = tokens.getIfAvailable();
        if (issuer != null) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(Map.of("accessToken", issuer.issue(user.id()), "tokenType", "Bearer",
                            "expiresIn", AccessTokens.LIFETIME_SECONDS,
                            "user", new Identity(user.id(), user.email(), user.role())));
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Identity(user.id(), user.email(), user.role()));
    }

    public record Identity(UUID id, String email, UserAccount.Role role) {}

    private static void validate(Map<String, Object> body) {
        if (body == null || body.size() != 2) throw new IllegalArgumentException();
        for (String key : Set.of("email", "password")) {
            var field = body.get(key);
            if (!(field instanceof String text) || text.isBlank()) {
                throw new IllegalArgumentException();
            }
        }
    }

    @ExceptionHandler({IllegalArgumentException.class, HttpMessageNotReadableException.class})
    public ResponseEntity<ApiError> invalid(HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST, "Provide email and password only. Registration requires "
                + "at least 15 characters and at most 72 UTF-8 bytes.", request);
    }

    private ResponseEntity<ApiError> error(HttpStatus status, String message, HttpServletRequest request) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .body(new ApiError(Instant.now(), status.value(), status.getReasonPhrase(),
                        message, request.getRequestURI(), Map.of()));
    }
}
