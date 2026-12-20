package io.flowforge.security.account;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class RoleSecurity {
    // Preserve the existing local demo and integration profiles.
    @Bean
    @Profile("!jwt")
    SecurityFilterChain localDemo(HttpSecurity http) throws Exception {
        return http.securityMatcher(request -> false).build();
    }

    @Bean
    @Profile("jwt")
    SecurityFilterChain jwtApi(HttpSecurity http, AccessTokens tokens, UserAccountRepository users)
            throws Exception {
        return http
                .csrf(c -> c.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(c -> c.disable())
                .formLogin(c -> c.disable())
                .httpBasic(c -> c.disable())
                .logout(c -> c.disable())
                .addFilterBefore(new AccountFilter(tokens, users), AnonymousAuthenticationFilter.class)
                .exceptionHandling(e -> e
                    .authenticationEntryPoint((req, res, ex) -> deny(res, 401))
                    .accessDeniedHandler((req, res, ex) -> deny(res, 403)))
                .authorizeHttpRequests(a -> a
                    .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ERROR).permitAll()
                    .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login").permitAll()
                    .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll()
                    .requestMatchers(HttpMethod.GET, "/api/v1/admin/accounts/summary").hasRole("ADMIN")
                    .requestMatchers(HttpMethod.DELETE, "/api/v1/workflows/{id}").hasRole("ADMIN")
                    .requestMatchers(HttpMethod.GET, "/api/v1/auth/me", "/api/v1/workflows",
                            "/api/v1/workflows/{id}", "/api/v1/workflows/{id}/executions",
                            "/api/v1/executions", "/api/v1/executions/{id}").hasAnyRole("USER", "ADMIN")
                    .requestMatchers(HttpMethod.POST, "/api/v1/workflows", "/api/v1/workflows/{id}/execute",
                            "/api/v1/workflows/{id}/execute-async", "/api/v1/executions/{id}/cancel")
                            .hasAnyRole("USER", "ADMIN")
                    .anyRequest().denyAll())
                .build();
    }

    private static void deny(HttpServletResponse response, int status) throws IOException {
        response.setStatus(status);
        response.setHeader("Cache-Control", "no-store");
        response.setContentType("application/json");
        if (status == 401) response.setHeader("WWW-Authenticate", "Bearer");
        String message = status == 401 ? "Authentication required." : "Access denied.";
        response.getWriter().write("{\"status\":" + status + ",\"message\":\"" + message + "\"}");
    }

    private static final class AccountFilter extends OncePerRequestFilter {
        private final AccessTokens tokens;
        private final UserAccountRepository users;

        AccountFilter(AccessTokens tokens, UserAccountRepository users) {
            this.tokens = tokens;
            this.users = users;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                throws IOException, ServletException {
            var headers = Collections.list(req.getHeaders("Authorization"));
            if (headers.isEmpty()) {
                chain.doFilter(req, res);
                return;
            }
            String header = headers.getFirst();
            if (headers.size() != 1 || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
                deny(res, 401);
                return;
            }
            var found = tokens.subject(header.substring(7)).flatMap(users::findById).filter(UserAccount::active);
            if (found.isEmpty()) {
                deny(res, 401);
                return;
            }
            UserAccount account = found.get();
            var auth = UsernamePasswordAuthenticationToken.authenticated(account, null,
                    List.of(new SimpleGrantedAuthority("ROLE_" + account.role().name())));
            var context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(auth);
            SecurityContextHolder.setContext(context);
            try {
                chain.doFilter(req, res);
            } finally {
                SecurityContextHolder.clearContext();
            }
        }
    }
}
