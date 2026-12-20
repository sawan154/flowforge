package io.flowforge.security.account;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
@Profile("postgres & jwt & stack")
public class ScrapeSecurity {
    @Bean
    @Order(1)
    SecurityFilterChain prometheusOnly(HttpSecurity http,
            @Value("${FLOWFORGE_SCRAPE_KEY:}") String key) throws Exception {
        if (!key.matches("[a-f0-9]{64}")) {
            throw new IllegalStateException("Set FLOWFORGE_SCRAPE_KEY to 32 random bytes in lowercase hex");
        }
        byte[] expected = ("Bearer " + key).getBytes(StandardCharsets.US_ASCII);
        return http.securityMatcher(request -> "GET".equals(request.getMethod())
                    && "/actuator/prometheus".equals(request.getRequestURI()))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(c -> c.disable())
                .exceptionHandling(e -> e.authenticationEntryPoint((req, res, ex) -> {
                    res.setHeader("WWW-Authenticate", "Bearer");
                    res.setStatus(401);
                }))
                .authorizeHttpRequests(a -> a.anyRequest().access((auth, context) -> {
                    var headers = Collections.list(context.getRequest().getHeaders("Authorization"));
                    return new AuthorizationDecision(headers.size() == 1 &&
                            MessageDigest.isEqual(expected, headers.getFirst().getBytes(StandardCharsets.UTF_8)));
                })).build();
    }
}
