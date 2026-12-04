package com.blindcurve.backend.security;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.UUID;

import com.blindcurve.backend.common.error.ApiFailure;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MqttBenchLeasesTest {
    private static final Instant NOW = Instant.parse("2026-12-03T00:00:00.200Z");
    private static final String CREATOR_KEY = "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a";
    private static final String PEER_KEY = "3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c";

    @TempDir
    Path directory;

    @Test
    void writesOnlyScopedDigestsAndUsesTheEarliestAuthorizationExpiry() throws Exception {
        var clock = new MutableClock();
        var leases = open(clock);
        try {
            var creator = authority(NOW.plusSeconds(68));
            var peer = authority(NOW.plusSeconds(21));
            var pending = leases.create(creator, CREATOR_KEY);
            assertThat(directory.resolve(pending.scope() + ".lease")).doesNotExist();
            var b = leases.join(pending.scope(), peer, pending.invitation(), PEER_KEY, ignored -> true);
            var a = leases.credentials(pending.scope(), creator);
            long expiresSecond = peer.expiresAt().getEpochSecond();
            assertThat(a.expiresAt()).isEqualTo(expiresSecond * 1000);
            assertThat(a.username()).isEqualTo(pending.scope() + "." + a.origin());
            var file = directory.resolve(pending.scope() + ".lease");
            assertThat(Files.readString(file, StandardCharsets.US_ASCII)).isEqualTo(
                    expiresSecond + " " + a.origin() + " " + digest(a.password()) + " "
                    + b.origin() + " " + digest(b.password()) + "\n");

            clock.now = Instant.ofEpochSecond(expiresSecond);
            assertThatThrownBy(() -> leases.credentials(pending.scope(), creator))
                    .isInstanceOfSatisfying(ApiFailure.class, failure -> assertThat(failure.status())
                            .isEqualTo(HttpStatus.NOT_FOUND));
            assertThat(file).doesNotExist();
        } finally {
            leases.close();
        }
    }

    @Test
    void issuerStartupClearsOldGrantsAndRejectsConcurrentWriters() throws Exception {
        var stale = Files.writeString(directory.resolve("a".repeat(32) + ".lease"), "stale grant");
        var unrelated = Files.writeString(directory.resolve("unrelated.txt"), "unrelated");
        var clock = new MutableClock();
        var leases = open(clock);
        try {
            assertThat(stale).doesNotExist();
            assertThat(unrelated).exists();
            assertThatThrownBy(() -> open(clock)).isInstanceOf(IllegalStateException.class);
            var a = authority(NOW.plusSeconds(200));
            var pending = leases.create(a, CREATOR_KEY);
            var b = leases.join(pending.scope(), authority(NOW.plusSeconds(199)), pending.invitation(), PEER_KEY,
                    ignored -> true);
            assertThat(b.expiresAt()).isEqualTo((NOW.getEpochSecond() + 120) * 1000);
            leases.revokeFamily(a.familyId());
            assertThat(directory.resolve(pending.scope() + ".lease")).doesNotExist();
            assertThat(leases.create(a, CREATOR_KEY).scope()).isNotEqualTo(pending.scope());
        } finally {
            leases.close();
        }
    }

    @Test
    void onlyPendingCreatorAndExactKeyCanAbandonAnUnconfirmedCreate() throws Exception {
        var leases = open(new MutableClock());
        try {
            var creator = authority(NOW.plusSeconds(100));
            var peer = authority(NOW.plusSeconds(100));
            var pending = leases.create(creator, CREATOR_KEY);
            leases.abandon(peer, CREATOR_KEY);
            leases.abandon(creator, PEER_KEY);
            assertThatThrownBy(() -> leases.create(creator, CREATOR_KEY)).isInstanceOf(ApiFailure.class);
            leases.abandon(creator, CREATOR_KEY);
            var next = leases.create(creator, CREATOR_KEY);
            assertThat(next.scope()).isNotEqualTo(pending.scope());
            var joined = leases.join(next.scope(), peer, next.invitation(), PEER_KEY, ignored -> true);
            leases.abandon(creator, CREATOR_KEY);
            var active = leases.credentials(next.scope(), creator);
            assertThat(active.serverTime()).isGreaterThanOrEqualTo(joined.serverTime());
            assertThat(active.remainingMillis()).isBetween(1L, 120_000L);
        } finally {
            leases.close();
        }
    }

    @Test
    void enrollmentIsOptInAndProductionCannotEnableIt() {
        var disabled = new MqttBenchLeases(new MutableClock(), new MockEnvironment(), "");
        assertThatThrownBy(disabled::requireEnabled).isInstanceOfSatisfying(ApiFailure.class,
                failure -> assertThat(failure.status()).isEqualTo(HttpStatus.NOT_FOUND));
        var production = new MockEnvironment();
        production.setActiveProfiles("local", "prod");
        assertThatThrownBy(() -> new MqttBenchLeases(new MutableClock(), production, directory.toString()))
                .isInstanceOf(IllegalStateException.class);
    }

    private MqttBenchLeases open(Clock clock) {
        var test = new MockEnvironment();
        test.setActiveProfiles("test");
        return new MqttBenchLeases(clock, test, directory.toAbsolutePath().toString());
    }

    private static MqttBenchLeases.Authority authority(Instant until) {
        return new MqttBenchLeases.Authority(UUID.randomUUID(), UUID.randomUUID(), "USER", until);
    }

    private static String digest(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.US_ASCII)));
    }

    private static final class MutableClock extends Clock {
        private volatile Instant now = NOW;

        @Override public Instant instant() { return now; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
    }
}
