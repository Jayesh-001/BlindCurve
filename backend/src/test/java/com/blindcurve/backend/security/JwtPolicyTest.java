package com.blindcurve.backend.security;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtPolicyTest {
    private static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");
    private static final SecretKeySpec KEY = new SecretKeySpec(new byte[32], "HmacSHA256");
    private final SecurityConfiguration security = new SecurityConfiguration();
    private final JdbcTemplate activeSession = new JdbcTemplate() {
        @Override
        public <T> T queryForObject(String sql, Class<T> requiredType, Object... args) {
            return requiredType.cast(true);
        }
    };

    @Test
    void validatesSignatureIssuerAudienceAndExpiry() {
        var decoder = security.jwtDecoder(KEY, Clock.fixed(NOW, ZoneOffset.UTC), activeSession);
        var matching = claims(SecurityConfiguration.ISSUER, SecurityConfiguration.AUDIENCE, NOW.minusSeconds(5), NOW.plusSeconds(10));
        assertThat(decoder.decode(encode(KEY, matching)).getClaimAsStringList("roles")).containsExactly("USER");
        byte[] otherBytes = new byte[32];
        otherBytes[0] = 1;
        assertThatThrownBy(() -> decoder.decode(encode(new SecretKeySpec(otherBytes, "HmacSHA256"), matching)))
                .isInstanceOf(JwtException.class);
        var badIssuer = claims("https://other.example", SecurityConfiguration.AUDIENCE, NOW.minusSeconds(5), NOW.plusSeconds(10));
        var badAudience = claims(SecurityConfiguration.ISSUER, "other-api", NOW.minusSeconds(5), NOW.plusSeconds(10));
        var expired = claims(SecurityConfiguration.ISSUER, SecurityConfiguration.AUDIENCE, NOW.minusSeconds(30), NOW.minusSeconds(1));
        for (var wrong : List.of(badIssuer, badAudience, expired)) {
            assertThatThrownBy(() -> decoder.decode(encode(KEY, wrong))).isInstanceOf(JwtException.class);
        }
    }

    private String encode(SecretKeySpec key, JwtClaimsSet claims) {
        return security.jwtEncoder(key).encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    private static JwtClaimsSet claims(String issuer, String audience, Instant issued, Instant expiry) {
        return JwtClaimsSet.builder().issuer(issuer).audience(List.of(audience)).issuedAt(issued).expiresAt(expiry)
                .subject(UUID.randomUUID().toString()).id(UUID.randomUUID().toString())
                .claim("sid", UUID.randomUUID().toString()).claim("roles", List.of("USER")).build();
    }
}
