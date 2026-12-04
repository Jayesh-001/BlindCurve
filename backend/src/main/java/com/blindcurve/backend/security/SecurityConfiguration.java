package com.blindcurve.backend.security;

import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Set;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;

@Configuration
public class SecurityConfiguration {
    static final String ISSUER = "https://blindcurve.local";
    static final String AUDIENCE = "blindcurve-api";
    static final Duration ACCESS_LIFETIME = Duration.ofMinutes(5);

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    SecretKeySpec jwtSigningKey(@Value("${BC_JWT_SECRET:}") String encoded) {
        try {
            byte[] bytes = Base64.getDecoder().decode(encoded);
            if (bytes.length < 32) {
                throw new IllegalArgumentException();
            }
            return new SecretKeySpec(bytes, "HmacSHA256");
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("Set BC_JWT_SECRET to at least 32 random bytes encoded in Base64.");
        }
    }

    @Bean
    JwtEncoder jwtEncoder(SecretKeySpec key) {
        return NimbusJwtEncoder.withSecretKey(key).algorithm(MacAlgorithm.HS256).build();
    }

    @Bean
    JwtDecoder jwtDecoder(SecretKeySpec key, Clock clock, JdbcTemplate jdbc) {
        var decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        var timestamp = new JwtTimestampValidator(Duration.ZERO);
        timestamp.setClock(clock);
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                timestamp, new JwtIssuerValidator(ISSUER),
                token -> validClaims(token, clock, jdbc) ? OAuth2TokenValidatorResult.success()
                        : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"))));
        return decoder;
    }

    private boolean validClaims(Jwt token, Clock clock, JdbcTemplate jdbc) {
        try {
            UUID account = UUID.fromString(token.getSubject());
            UUID family = UUID.fromString(token.getClaimAsString("sid"));
            UUID.fromString(token.getId());
            var roles = token.getClaimAsStringList("roles");
            return token.getAudience().contains(AUDIENCE) && token.getIssuedAt() != null
                    && !token.getIssuedAt().isAfter(clock.instant())
                    && token.getExpiresAt() != null
                    && token.getExpiresAt().isAfter(clock.instant())
                    && token.getExpiresAt().isAfter(token.getIssuedAt())
                    && !token.getExpiresAt().isAfter(token.getIssuedAt().plus(ACCESS_LIFETIME))
                    && roles != null && roles.size() == 1
                    && Set.of("USER", "MODERATOR", "ADMIN").contains(roles.getFirst())
                    && Boolean.TRUE.equals(jdbc.queryForObject("""
                            SELECT EXISTS(SELECT FROM blindcurve.refresh_families f
                                JOIN blindcurve.accounts a ON a.id = f.account_id
                                WHERE f.id = ? AND a.id = ? AND a.role = ? AND a.status = 'ACTIVE'
                                  AND f.revoked_at IS NULL AND f.expires_at > CURRENT_TIMESTAMP)
                            """, Boolean.class, family, account, roles.getFirst()));
        } catch (RuntimeException ex) {
            return false;
        }
    }

    @Bean
    SecurityFilterChain api(HttpSecurity http,
            @Value("${BC_ROUTES_PER_ACCOUNT_PER_MINUTE:4}") int routeAccountLimit,
            @Value("${BC_ROUTES_PER_MINUTE:30}") int routeGlobalLimit) throws Exception {
        var authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName("roles");
        authorities.setAuthorityPrefix("ROLE_");
        var converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .cors(cors -> cors.disable())
                .authorizeHttpRequests(routes -> routes
                        .requestMatchers(HttpMethod.GET, "/api/v1/health", "/actuator/health").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login",
                                "/api/v1/auth/refresh", "/api/v1/auth/logout").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/users/me", "/api/v1/hazard-reports/me",
                                "/api/v1/hazard-reports/{id}", "/api/v1/hazards", "/api/v1/hazards/{id}",
                                "/api/v1/road-geometries/{id}", "/api/v1/hazard-datasets/current",
                                "/api/v1/hazard-datasets/changes")
                            .hasAnyRole("USER", "MODERATOR", "ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/v1/hazard-reports", "/api/v1/routes/preview",
                                "/api/v1/blind-curve-marks")
                            .hasAnyRole("USER", "MODERATOR", "ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/v1/mqtt/bench/scopes",
                                "/api/v1/mqtt/bench/scopes/{scope}/join", "/api/v1/mqtt/bench/scopes/abandon")
                            .hasAnyRole("USER", "MODERATOR", "ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/v1/mqtt/bench/scopes/{scope}/credentials")
                            .hasAnyRole("USER", "MODERATOR", "ADMIN")
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/mqtt/bench/scopes/{scope}")
                            .hasAnyRole("USER", "MODERATOR", "ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/v1/moderation/reports",
                                "/api/v1/moderation/reports/{id}", "/api/v1/moderation/reports/{id}/candidates")
                            .hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/v1/moderation/reports/{id}/decisions")
                            .hasRole("ADMIN")
                        .requestMatchers("/api/v1/admin/informational-pins/**", "/api/v1/admin/informational-pins")
                            .hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/v1/informational-pins", "/api/v1/blind-curve-marks")
                            .hasAnyRole("USER", "MODERATOR", "ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/v1/admin/road-geometries",
                                "/api/v1/admin/hazards", "/api/v1/admin/hazards/{id}/withdraw")
                            .hasRole("ADMIN")
                        .anyRequest().denyAll())
                .addFilterAfter(new RequestLimits(routeAccountLimit, routeGlobalLimit), AuthorizationFilter.class)
                .oauth2ResourceServer(oauth -> oauth.jwt(jwt -> jwt.jwtAuthenticationConverter(converter))
                        .authenticationEntryPoint((req, res, ex) -> unauthorized(res)))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((req, res, ex) -> unauthorized(res))
                        .accessDeniedHandler((req, res, ex) ->
                                RequestLimits.problem(res, 403, "ACCOUNT_AUTHORIZATION_DENIED", "Access denied.")))
                .build();
    }

    private static void unauthorized(HttpServletResponse response) throws java.io.IOException {
        response.setHeader("WWW-Authenticate", "Bearer");
        RequestLimits.problem(response, 401, "AUTHENTICATION_REQUIRED", "Authentication required.");
    }
}
