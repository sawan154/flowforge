package io.flowforge.security.account;

import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;

@Service
@Profile("postgres & jwt")
public final class AccessTokens {
    static final long LIFETIME_SECONDS = 900;
    static final String ISSUER = "https://flowforge.invalid/auth";
    static final String AUDIENCE = "flowforge-api";
    private final JwtEncoder encoder;
    private final JwtDecoder decoder;

    public AccessTokens(@Value("${FLOWFORGE_JWT_SECRET:}") String secret) {
        byte[] key;
        try {
            key = Base64.getDecoder().decode(secret);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("FLOWFORGE_JWT_SECRET must be Base64");
        }
        if (key.length != 32) {
            throw new IllegalStateException("Set FLOWFORGE_JWT_SECRET to 32 random bytes encoded as Base64");
        }
        var signingKey = new SecretKeySpec(key, "HmacSHA256");
        this.encoder = NimbusJwtEncoder.withSecretKey(signingKey).algorithm(MacAlgorithm.HS256).build();
        this.decoder = NimbusJwtDecoder.withSecretKey(signingKey).macAlgorithm(MacAlgorithm.HS256).build();
    }

    public String issue(UUID id) {
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer(ISSUER).subject(id.toString())
                .audience(List.of(AUDIENCE)).issuedAt(now).expiresAt(now.plusSeconds(LIFETIME_SECONDS))
                .id(UUID.randomUUID().toString()).claim("token_use", "access").build();
        var header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    public Optional<UUID> subject(String token) {
        if (token == null || token.isBlank() || token.length() > 4096) return Optional.empty();
        try {
            Jwt jwt = decoder.decode(token);
            Instant now = Instant.now();
            Instant start = jwt.getIssuedAt(), end = jwt.getExpiresAt();
            if (!ISSUER.equals(String.valueOf(jwt.getClaims().get("iss")))
                    || !List.of(AUDIENCE).equals(jwt.getAudience())
                    || !"access".equals(jwt.getClaims().get("token_use"))
                    || start == null || end == null || start.isAfter(now) || !end.isAfter(now)
                    || !end.isAfter(start) || end.isAfter(start.plusSeconds(LIFETIME_SECONDS))
                    || jwt.getSubject() == null) return Optional.empty();
            UUID id = UUID.fromString(jwt.getSubject());
            return id.toString().equals(jwt.getSubject()) ? Optional.of(id) : Optional.empty();
        } catch (JwtException | IllegalArgumentException | java.time.DateTimeException invalid) {
            return Optional.empty();
        }
    }
}
