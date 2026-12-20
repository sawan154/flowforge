package io.flowforge.security.account;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import static org.junit.jupiter.api.Assertions.*;

class AccessTokensTest {
    static String randomSecret() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }
    final String secret = randomSecret();
    final AccessTokens tokens = new AccessTokens(secret);
    final UUID id = UUID.randomUUID();

    String sample(String issuer, String audience, Instant start, Instant end) {
        var key = new SecretKeySpec(Base64.getDecoder().decode(secret), "HmacSHA256");
        var encoder = NimbusJwtEncoder.withSecretKey(key).algorithm(MacAlgorithm.HS256).build();
        var claims = JwtClaimsSet.builder().issuer(issuer).subject(id.toString())
                .audience(List.of(audience)).issuedAt(start).claim("token_use", "access");
        if (end != null) claims.expiresAt(end);
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),
                claims.build())).getTokenValue();
    }

    @Test void roundTrip() {
        String first = tokens.issue(id);
        assertEquals(id, tokens.subject(first).orElseThrow());
        assertNotEquals(first, tokens.issue(id));
    }
    @Test void requiresConfiguredKey() {
        for (String s : List.of("", "!", "YWJj")) {
            assertThrows(IllegalStateException.class, () -> new AccessTokens(s));
        }
    }
    @Test void rejectsOtherSigningKey() {
        assertTrue(tokens.subject(new AccessTokens(randomSecret()).issue(id)).isEmpty());
    }
    @Test void rejectsMalformed() {
        for (String s : List.of("", "not-a-token", "bad.jwt.input", "a".repeat(4097))) {
            assertTrue(tokens.subject(s).isEmpty());
        }
    }
    @Test void rejectsExpiredEvenWithinClockSkew() {
        Instant now = Instant.now();
        assertTrue(tokens.subject(sample(AccessTokens.ISSUER, AccessTokens.AUDIENCE,
                now.minusSeconds(100), now.minusSeconds(2))).isEmpty());
    }
    @Test void requiresExpiration() {
        assertTrue(tokens.subject(sample(AccessTokens.ISSUER, AccessTokens.AUDIENCE,
                Instant.now(), null)).isEmpty());
    }
    @Test void wrongAudienceOrIssuer() {
        Instant now = Instant.now();
        assertTrue(tokens.subject(sample("https://other.invalid", AccessTokens.AUDIENCE,
                now, now.plusSeconds(60))).isEmpty());
        assertTrue(tokens.subject(sample(AccessTokens.ISSUER, "other", now, now.plusSeconds(60))).isEmpty());
    }
    @Test void rejectsFutureAndExcessiveLifetime() {
        Instant now = Instant.now();
        assertTrue(tokens.subject(sample(AccessTokens.ISSUER, AccessTokens.AUDIENCE,
                now.plusSeconds(30), now.plusSeconds(60))).isEmpty());
        assertTrue(tokens.subject(sample(AccessTokens.ISSUER, AccessTokens.AUDIENCE,
                now, now.plusSeconds(901))).isEmpty());
    }
}
