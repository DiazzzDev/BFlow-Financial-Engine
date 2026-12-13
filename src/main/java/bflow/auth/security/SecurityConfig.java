package bflow.auth.security;

import bflow.auth.services.CurrentUserService;
import bflow.common.audit.filter.AuditFilter;
import bflow.common.audit.service.ServiceAudit;
import bflow.common.idempotency.config.IdempotencyProperties;
import bflow.common.idempotency.filter.IdempotencyFilter;
import bflow.common.idempotency.service.IdempotencyService;
import bflow.rate_limit.filter.RateLimitFilter;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import java.util.Set;

/**
 * Main security configuration for the application.
 */
@Configuration
@EnableWebSecurity
@RequiredArgsConstructor
@EnableMethodSecurity
@SuppressWarnings("java:S4502") // All non-bearer exemptions are signed webhooks or exact-Origin-checked session endpoints.
public class SecurityConfig {
    private static final String BEARER_PREFIX = "Bearer ";
    private static final Set<String> CSRF_EXEMPT_PATHS = Set.of(
            "/api/v1/webhooks/wompi",
            "/api/v1/webhooks/polar",
            "/webhooks/polar",
            "/api/v1/auth/session/restore",
            "/api/v1/auth/session/logout"
    );

    /** Filter responsible for applying request rate limiting. */
    private final RateLimitFilter rateLimitFilter;

    /** Service responsible for idempotency operations. */
    private final IdempotencyService idempotencyService;

    /** Configuration properties for idempotency handling. */
    private final IdempotencyProperties idempotencyProperties;

    /** Service used to resolve the authenticated application user. */
    private final CurrentUserService currentUserService;

    /** JSON serializer used by the idempotency filter. */
    private final ObjectMapper objectMapper;

    /** Entry point invoked for unauthenticated/rejected requests. */
    private final RestAuthenticationEntryPoint restAuthenticationEntryPoint;

    /** Service that persists audit records (ADR-0010 §9). */
    private final ServiceAudit serviceAudit;

    /**
     * Configures the security filter chain.
     * @param http the security object to configure.
     * @return the built filter chain.
     * @throws Exception if configuration fails.
     */
    @Bean
    public SecurityFilterChain filterChain(final HttpSecurity http)
            throws Exception {
        IdempotencyFilter idempotencyFilter = new IdempotencyFilter(
                idempotencyService, idempotencyProperties,
                currentUserService, objectMapper
        );

        AuditFilter auditFilter = new AuditFilter(
                serviceAudit, currentUserService
        );

        return http
                .csrf(csrf -> csrf.ignoringRequestMatchers(
                        SecurityConfig::isCsrfExempt
                ))
                .cors(Customizer.withDefaults())
                .sessionManagement(sess ->
                        sess.sessionCreationPolicy(
                                SessionCreationPolicy.STATELESS
                        ))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(
                                restAuthenticationEntryPoint
                        )
                )
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                "/swagger-ui/**",
                                "/actuator/health",
                                "/v3/api-docs/**",
                                "/actuator/info",
                                "/actuator/startup",
                                "/actuator/metrics",
                                "/actuator/metrics/**"
                        ).permitAll()
                        .requestMatchers("/api/v1/legal/**").permitAll()
                        .requestMatchers("/api/v1/auth/session/restore",
                                "/api/v1/auth/session/logout").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/plans/**").permitAll()
                        .requestMatchers("/api/v1/webhooks/wompi").permitAll()
                        .requestMatchers("/api/v1/webhooks/polar").permitAll()
                        .requestMatchers("/webhooks/polar").permitAll()
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/integrations/gmail/callback").permitAll()
                        .requestMatchers(
                                "/api/auth/verify-email"
                        ).permitAll()
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/users/*/picture"
                        ).permitAll()
                        .requestMatchers("/api/test")
                        .authenticated()
                        .anyRequest().authenticated()
                )
                .oauth2ResourceServer(oauth2 ->
                        oauth2.jwt(Customizer.withDefaults())
                )
                .addFilterAfter(rateLimitFilter,
                        UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(idempotencyFilter,
                        BearerTokenAuthenticationFilter.class)
                .addFilterAfter(auditFilter, IdempotencyFilter.class)
                .build();
    }

    /** Exempts explicit Bearer credentials and signed provider webhooks. */
    static boolean isCsrfExempt(final HttpServletRequest request) {
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        boolean usesBearerToken = authorization != null
                && authorization.length() > BEARER_PREFIX.length()
                && authorization.regionMatches(
                        true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length()
                );
        return usesBearerToken
                || CSRF_EXEMPT_PATHS.contains(request.getServletPath());
    }
}
