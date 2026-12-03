package com.blindcurve.backend.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.blindcurve.backend.common.error.ApiFailure;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwords;
    private final JwtEncoder jwt;
    private final Clock clock;
    private final MqttBenchLeases mqttBenchLeases;
    private final SecureRandom random = new SecureRandom();
    private final String dummyHash;

    AccountService(JdbcTemplate jdbc, PasswordEncoder passwords, JwtEncoder jwt, Clock clock,
            MqttBenchLeases mqttBenchLeases) {
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.jwt = jwt;
        this.clock = clock;
        this.mqttBenchLeases = mqttBenchLeases;
        this.dummyHash = passwords.encode(UUID.randomUUID().toString());
    }

    static final String REGISTRATION_PASSWORD_HELP = "Use at least 12 characters and at most 72 UTF-8 bytes for the password.";

    Profile register(String email, String name, String password) {
        if (password.codePointCount(0, password.length()) < 12 || utf8Length(password) > 72) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, REGISTRATION_PASSWORD_HELP);
        }
        if (name.isBlank()) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "Enter a display name (1 to 80 characters).");
        }
        try {
            return jdbc.queryForObject("""
                    INSERT INTO blindcurve.accounts(email, display_name, password_hash) VALUES (?, ?, ?)
                    RETURNING id, email, display_name, role
                    """, (rs, row) -> profile(rs), normalize(email), name.strip(), passwords.encode(password));
        } catch (DuplicateKeyException ex) {
            throw new ApiFailure(HttpStatus.CONFLICT, "Registration could not be completed.");
        }
    }

    @Transactional
    public Tokens login(String email, String password) {
        var account = jdbc.query("SELECT * FROM blindcurve.accounts WHERE email = ?",
                (rs, row) -> account(rs), normalize(email)).stream().findFirst().orElse(null);
        boolean valid = utf8Length(password) <= 72
                && passwords.matches(password, account == null ? dummyHash : account.hash());
        if (!valid || account == null || !account.active()) {
            return null;
        }
        UUID family = UUID.randomUUID();
        Instant now = clock.instant();
        jdbc.update("INSERT INTO blindcurve.refresh_families(id, account_id, expires_at) VALUES (?, ?, ?)",
                family, account.profile().id(), utc(now.plus(Duration.ofDays(14))));
        return issue(account.profile(), family, now);
    }

    @Transactional
    public Tokens refresh(String raw) {
        String hash = digest(raw);
        Family family = lockFamily(hash);
        Instant now = clock.instant();
        if (family == null || family.revoked() || !family.expires().isAfter(now)) {
            return null;
        }
        Boolean rotated = jdbc.queryForObject(
                "SELECT rotated_at IS NOT NULL FROM blindcurve.refresh_tokens WHERE token_hash = ?",
                Boolean.class, hash);
        Account account = byId(family.accountId());
        if (Boolean.TRUE.equals(rotated) || account == null || !account.active()) {
            revoke(family.id(), now);
            return null;
        }
        jdbc.update("UPDATE blindcurve.refresh_tokens SET rotated_at = ? WHERE token_hash = ?", utc(now), hash);
        return issue(account.profile(), family.id(), now);
    }

    @Transactional
    public boolean logout(String raw) {
        Family family = lockFamily(digest(raw));
        if (family == null) {
            return true;
        }
        return family.revoked() ? mqttBenchLeases.revokeFamily(family.id()) : revoke(family.id(), clock.instant());
    }

    Profile me(UUID id) {
        Account account = byId(id);
        if (account == null || !account.active()) {
            throw new ApiFailure(HttpStatus.UNAUTHORIZED, "Authentication required.");
        }
        return account.profile();
    }

    private Family lockFamily(String hash) {
        return jdbc.query("""
                SELECT f.id, f.account_id, f.expires_at, f.revoked_at FROM blindcurve.refresh_families f
                WHERE f.id = (SELECT t.family_id FROM blindcurve.refresh_tokens t WHERE t.token_hash = ?)
                FOR UPDATE
                """, (rs, row) -> new Family(rs.getObject("id", UUID.class),
                rs.getObject("account_id", UUID.class), rs.getObject("expires_at", OffsetDateTime.class).toInstant(),
                rs.getObject("revoked_at") != null), hash).stream().findFirst().orElse(null);
    }

    private boolean revoke(UUID family, Instant now) {
        jdbc.update("UPDATE blindcurve.refresh_families SET revoked_at = ? WHERE id = ?", utc(now), family);
        // Do not roll back authoritative HTTP revocation when the broker volume is unavailable.
        return mqttBenchLeases.revokeFamily(family);
    }

    private Tokens issue(Profile profile, UUID family, Instant now) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.update("INSERT INTO blindcurve.refresh_tokens(token_hash, family_id) VALUES (?, ?)", digest(raw), family);
        var claims = JwtClaimsSet.builder().issuer(SecurityConfiguration.ISSUER)
                .audience(List.of(SecurityConfiguration.AUDIENCE)).subject(profile.id().toString())
                .id(UUID.randomUUID().toString()).issuedAt(now)
                .expiresAt(now.plus(SecurityConfiguration.ACCESS_LIFETIME))
                .claim("sid", family.toString()).claim("roles", List.of(profile.role())).build();
        String access = jwt.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
        return new Tokens(access, raw, "Bearer", SecurityConfiguration.ACCESS_LIFETIME.toSeconds());
    }

    private Account byId(UUID id) {
        return jdbc.query("SELECT * FROM blindcurve.accounts WHERE id = ?",
                (rs, row) -> account(rs), id).stream().findFirst().orElse(null);
    }

    private static Account account(ResultSet rs) throws SQLException {
        return new Account(profile(rs), rs.getString("password_hash"), "ACTIVE".equals(rs.getString("status")));
    }

    private static Profile profile(ResultSet rs) throws SQLException {
        return new Profile(rs.getObject("id", UUID.class), rs.getString("email"),
                rs.getString("display_name"), rs.getString("role"));
    }

    private static String normalize(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    private static int utf8Length(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(
                    value.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    record Profile(UUID id, String email, String displayName, String role) {}
    record Tokens(String accessToken, String refreshToken, String tokenType, long expiresInSeconds) {}
    private record Account(Profile profile, String hash, boolean active) {}
    private record Family(UUID id, UUID accountId, Instant expires, boolean revoked) {}
}
