package com.blindcurve.backend.security;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import com.blindcurve.backend.common.error.ApiFailure;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Single development issuer. Files carry broker authorization without exposing accounts or tokens. */
@Component
final class MqttBenchLeases {
    private static final Logger LOG = LoggerFactory.getLogger(MqttBenchLeases.class);
    private static final int MAX_SCOPES = 64;
    private static final long LIFETIME_SECONDS = 120;
    static final String IDENTIFIER = "[0-9a-f]{32}";
    static final String SECRET = "[0-9a-f]{64}";
    private final Clock clock;
    private final Path dir;
    private final FileLock writer;
    private final ScheduledExecutorService cleanup;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Scope> scopes = new HashMap<>();
    private final Set<String> pendingRevocations = new HashSet<>();

    MqttBenchLeases(Clock clock, Environment environment, @Value("${BC_MQTT_LEASE_DIR:}") String configuredDir) {
        this.clock = clock;
        if (configuredDir.isBlank()) {
            dir = null;
            writer = null;
            cleanup = null;
            return;
        }
        if (environment.matchesProfiles("prod") || !environment.matchesProfiles("local", "test")) {
            throw new IllegalStateException("MQTT bench enrollment requires a local or test profile.");
        }
        Path requested = Path.of(configuredDir);
        if (!requested.isAbsolute() || !Files.isDirectory(requested, NOFOLLOW_LINKS)) {
            throw new IllegalStateException("Configure an existing absolute MQTT bench lease directory.");
        }
        dir = requested.normalize();
        writer = initializeDirectory(dir);
        cleanup = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().daemon().name("mqtt-bench-expiry").factory());
        cleanup.scheduleWithFixedDelay(this::expire, 1, 1, TimeUnit.SECONDS);
    }

    void requireEnabled() {
        if (dir == null) {
            throw new ApiFailure(HttpStatus.NOT_FOUND, "MQTT bench enrollment is unavailable.");
        }
    }

    private final long telemetryStart = System.nanoTime();

    private long telemetryMillis() {
        return 1000 + java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - telemetryStart);
    }

    synchronized Invitation create(Authority owner, String publicKey) {
        var now = clock.instant();
        pruneExpired(now);
        requireAvailableSession(owner);
        if (scopes.size() >= MAX_SCOPES) {
            throw unavailable();
        }
        String scope = randomHex(16);
        if (scopes.containsKey(scope) || Files.exists(leasePath(scope), NOFOLLOW_LINKS)) {
            throw unavailable();
        }
        String invitation = randomHex(32);
        Instant expiry = expiresAt(now, owner.expiresAt());
        scopes.put(scope, new Scope(scope, new Member(owner, randomHex(16), publicKey, null),
                null, digest(invitation), expiry));
        return new Invitation(scope, invitation, expiry.toEpochMilli());
    }

    synchronized Credential join(String scope, Authority authority, String invitation, String publicKey,
            Predicate<Authority> creatorStillActive) {
        var now = clock.instant();
        pruneExpired(now);
        Scope pending = scopes.get(scope);
        if (pending == null || pending.peer != null || !MessageDigest.isEqual(pending.invitation, digest(invitation))) {
            throw notFound();
        }
        if (pending.creator.authority.accountId().equals(authority.accountId())
                || pending.creator.publicKey.equals(publicKey)) {
            throw new ApiFailure(HttpStatus.CONFLICT, "The bench requires two independent participants.");
        }
        requireAvailableSession(authority);
        if (!creatorStillActive.test(pending.creator.authority)) {
            revoke(pending);
            throw notFound();
        }
        Instant expiry = expiresAt(clock.instant(), pending.expiry, authority.expiresAt());
        var peer = new Member(authority, randomHex(16), publicKey, randomHex(32));
        if (pending.creator.origin.equals(peer.origin)) {
            throw unavailable();
        }
        var creator = new Member(pending.creator.authority, pending.creator.origin, pending.creator.publicKey,
                randomHex(32));
        Scope active = new Scope(scope, creator, peer, null, expiry);
        publish(active);
        scopes.put(scope, active);
        return active.credentialsFor(peer, telemetryMillis(), clock.millis());
    }

    synchronized Credential credentials(String scope, Authority authority) {
        pruneExpired(clock.instant());
        Scope enrollment = scopes.get(scope);
        Member member = enrollment == null ? null : enrollment.member(authority.familyId());
        if (member == null || pendingRevocations.contains(scope)) {
            throw notFound();
        }
        if (enrollment.peer == null) {
            throw new ApiFailure(HttpStatus.CONFLICT, "Waiting for the other bench participant.");
        }
        return enrollment.credentialsFor(member, telemetryMillis(), clock.millis());
    }

    synchronized void abandon(Authority authority, String publicKey) {
        var pending = scopes.values().stream().filter(scope -> scope.peer == null
                && scope.creator.authority.familyId().equals(authority.familyId())
                && scope.creator.publicKey.equals(publicKey)).findFirst();
        pending.ifPresent(this::revoke);
    }

    synchronized void revoke(String scope, Authority authority) {
        Scope enrollment = scopes.get(scope);
        if (enrollment == null || enrollment.member(authority.familyId()) == null) {
            throw notFound();
        }
        if (!revoke(enrollment)) {
            throw unavailable();
        }
    }

    synchronized boolean revokeFamily(UUID familyId) {
        // Create/join permits one scope per authenticated family. Snapshot avoids mutating during iteration.
        for (Scope scope : new ArrayList<>(scopes.values())) {
            if (scope.member(familyId) != null) {
                return revoke(scope);
            }
        }
        return true;
    }

    private void requireAvailableSession(Authority authority) {
        if (scopes.values().stream().anyMatch(scope -> scope.member(authority.familyId()) != null)) {
            throw new ApiFailure(HttpStatus.CONFLICT, "This session already belongs to a bench scope.");
        }
    }

    private void publish(Scope scope) {
        Path temp = null;
        try {
            temp = Files.getFileAttributeView(dir, PosixFileAttributeView.class) == null
                    ? Files.createTempFile(dir, ".mqtt-lease-", ".tmp")
                    : Files.createTempFile(dir, ".mqtt-lease-", ".tmp",
                            PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-r--r--")));
            Files.writeString(temp, scope.expiry.getEpochSecond() + " " + scope.creator.grant() + " "
                    + scope.peer.grant() + "\n", US_ASCII);
            Files.move(temp, leasePath(scope.id), StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ex) {
            LOG.warn("Could not publish MQTT bench authorization ({})", ex.getClass().getSimpleName());
            throw unavailable();
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ex) {
                    LOG.warn("Could not clean temporary MQTT bench authorization");
                }
            }
        }
    }

    private boolean revoke(Scope scope) {
        pendingRevocations.add(scope.id);
        if (scope.peer != null) {
            try {
                Files.deleteIfExists(leasePath(scope.id));
            } catch (IOException ex) {
                LOG.warn("Could not revoke MQTT bench authorization ({})", ex.getClass().getSimpleName());
                return false;
            }
        }
        scopes.remove(scope.id);
        pendingRevocations.remove(scope.id);
        return true;
    }

    private synchronized void expire() {
        pruneExpired(clock.instant());
    }

    private void pruneExpired(Instant now) {
        for (Scope scope : new ArrayList<>(scopes.values())) {
            if (!scope.expiry.isAfter(now) || pendingRevocations.contains(scope.id)) {
                revoke(scope);
            }
        }
    }

    @PreDestroy
    synchronized void close() throws IOException {
        if (writer == null) {
            return;
        }
        cleanup.shutdownNow();
        try {
            for (Scope scope : new ArrayList<>(scopes.values())) {
                revoke(scope);
            }
        } finally {
            scopes.clear();
            pendingRevocations.clear();
            writer.channel().close();
        }
    }

    private static FileLock initializeDirectory(Path dir) {
        FileChannel owner = null;
        try {
            owner = FileChannel.open(dir.resolve(".issuer.lock"), StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE, NOFOLLOW_LINKS);
            FileLock lock = owner.tryLock();
            if (lock == null) {
                throw new IllegalStateException("MQTT lease directory already has an issuer.");
            }
            try (var files = Files.newDirectoryStream(dir)) {
                for (Path file : files) {
                    String name = file.getFileName().toString();
                    if (name.matches(IDENTIFIER + "\\.lease") || name.matches("\\.mqtt-lease-[0-9]+\\.tmp")) {
                        Files.delete(file);
                    }
                }
            }
            return lock;
        } catch (IOException | RuntimeException ex) {
            if (owner != null) {
                try {
                    owner.close();
                } catch (IOException suppressed) {
                    ex.addSuppressed(suppressed);
                }
            }
            throw new IllegalStateException("Cannot initialize MQTT bench lease directory.", ex);
        }
    }

    private Path leasePath(String scope) {
        return dir.resolve(scope + ".lease");
    }

    private String randomHex(int byteCount) {
        byte[] bytes = new byte[byteCount];
        random.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private static Instant expiresAt(Instant now, Instant... limits) {
        Instant expires = now.plusSeconds(LIFETIME_SECONDS);
        for (Instant limit : limits) {
            if (limit.isBefore(expires)) {
                expires = limit;
            }
        }
        expires = expires.truncatedTo(ChronoUnit.SECONDS);
        if (!expires.isAfter(now)) {
            throw new ApiFailure(HttpStatus.UNAUTHORIZED, "The HTTP session must be renewed.");
        }
        return expires;
    }

    private static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(US_ASCII));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static ApiFailure unavailable() {
        return new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE, "MQTT bench enrollment is temporarily unavailable.");
    }

    private static ApiFailure notFound() {
        return new ApiFailure(HttpStatus.NOT_FOUND, "MQTT bench scope unavailable.");
    }

    record Authority(UUID accountId, UUID familyId, String role, Instant expiresAt) {}
    record Invitation(String scope, String invitation, long expiresAt) {
        @Override public String toString() { return "MQTT bench invitation"; }
    }
    record Credential(String scope, String origin, String peerOrigin, String username, String password,
            long expiresAt, String peerPublicKey, long serverTime, long remainingMillis) {
        @Override public String toString() { return "MQTT bench credential"; }
    }

    private record Member(Authority authority, String origin, String publicKey, String password) {
        String grant() {
            return origin + " " + HexFormat.of().formatHex(digest(password));
        }
    }

    private record Scope(String id, Member creator, Member peer, byte[] invitation, Instant expiry) {
        Member member(UUID familyId) {
            if (creator.authority.familyId().equals(familyId)) {
                return creator;
            }
            return peer != null && peer.authority.familyId().equals(familyId) ? peer : null;
        }

        Credential credentialsFor(Member member, long serverTime, long unixNow) {
            Member other = member == creator ? peer : creator;
            return new Credential(id, member.origin, other.origin, id + "." + member.origin,
                    member.password, expiry.toEpochMilli(), other.publicKey, serverTime, expiry.toEpochMilli() - unixNow);
        }
    }
}
