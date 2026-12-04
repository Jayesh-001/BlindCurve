package com.blindcurve.backend.security;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;

import com.blindcurve.backend.common.error.ApiFailure;
import com.blindcurve.backend.security.MqttBenchLeases.Authority;
import com.blindcurve.backend.security.MqttBenchLeases.Credential;
import com.blindcurve.backend.security.MqttBenchLeases.Invitation;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class MqttBenchEnrollment {
    private static final String ACTIVE_FAMILY = """
            SELECT f.expires_at FROM blindcurve.refresh_families f
            JOIN blindcurve.accounts a ON a.id = f.account_id
            WHERE f.id = ? AND a.id = ? AND a.role = ? AND a.status = 'ACTIVE'
              AND f.revoked_at IS NULL AND f.expires_at > clock_timestamp()
            """;
    private final MqttBenchLeases leases;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    MqttBenchEnrollment(MqttBenchLeases leases, JdbcTemplate jdbc, Clock clock) {
        this.leases = leases;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional
    public Invitation create(Jwt jwt, String publicKey) {
        return leases.create(lockAuthority(jwt), publicKey);
    }

    @Transactional
    public Credential join(String scope, Jwt jwt, String invitation, String publicKey) {
        return leases.join(scope, lockAuthority(jwt), invitation, publicKey, creator -> {
            // Logout uses the family lock followed by the lease monitor. We already hold the
            // joiner's family lock and the monitor. Read the creator without taking its lock.
            var expiry = jdbc.query(ACTIVE_FAMILY, (rs, row) -> expiry(rs),
                    creator.familyId(), creator.accountId(), creator.role());
            return !expiry.isEmpty() && creator.expiresAt().isAfter(clock.instant());
        });
    }

    @Transactional
    public Credential credentials(String scope, Jwt jwt) {
        return leases.credentials(scope, lockAuthority(jwt));
    }

    @Transactional
    public void abandon(Jwt jwt, String publicKey) {
        leases.abandon(lockAuthority(jwt), publicKey);
    }

    @Transactional
    public void revoke(String scope, Jwt jwt) {
        leases.revoke(scope, lockAuthority(jwt));
    }

    private Authority lockAuthority(Jwt jwt) {
        leases.requireEnabled();
        UUID familyId = UUID.fromString(jwt.getClaimAsString("sid"));
        UUID accountId = UUID.fromString(jwt.getSubject());
        String role = jwt.getClaimAsStringList("roles").getFirst();
        // The token filter's earlier read cannot serialize a concurrent logout.
        var family = jdbc.query(ACTIVE_FAMILY + "FOR UPDATE OF f", (rs, row) -> expiry(rs),
                familyId, accountId, role);
        if (family.isEmpty()) {
            throw unauthorized();
        }
        Instant expires = family.getFirst().isBefore(jwt.getExpiresAt()) ? family.getFirst() : jwt.getExpiresAt();
        if (!expires.isAfter(clock.instant())) {
            throw unauthorized();
        }
        return new Authority(accountId, familyId, role, expires);
    }

    private static Instant expiry(ResultSet rs) throws SQLException {
        return rs.getObject("expires_at", OffsetDateTime.class).toInstant();
    }

    private static ApiFailure unauthorized() {
        return new ApiFailure(HttpStatus.UNAUTHORIZED, "Authentication required.");
    }
}
