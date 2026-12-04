package com.blindcurve.app.remote

import com.blindcurve.app.domain.encounter.BenchClock
import com.blindcurve.app.domain.encounter.SignedBenchPeer
import org.junit.Assert.*
import org.junit.Test

class SyntheticMqttFixtureTest {
    private val scope = "a".repeat(32)
    private val first = "b".repeat(32)
    private val second = "c".repeat(32)
    private val lines = checkNotNull(javaClass.getResourceAsStream("/signed-encounter/phase4b-wire.txt"))
        .bufferedReader().use { it.readLines() }

    @Test fun bothParticipantsSignExistingSamplesAndFencePeerAndReplay() {
        val sender = SyntheticMqttFixture(lines)
        val receiver = SyntheticMqttFixture(lines)
        val clock = BenchClock(1, 0, 0, 6000)
        val atSender = SignedBenchPeer(scope, first, second, receiver.publicKey, sender.road, sender.version, clock, 6000)
        val atReceiver = SignedBenchPeer(scope, second, first, sender.publicKey, receiver.road, receiver.version, clock, 6000)
        val outbound = sender.packet(scope, first, 1, 2000)
        assertTrue(atReceiver.accept(atReceiver.topic, outbound, 2001))
        assertTrue(atSender.accept(atSender.topic, receiver.packet(scope, second, 1, 2000), 2001))
        assertFalse(atSender.accept(atSender.topic, outbound, 2001))
        assertFalse(atReceiver.accept(atReceiver.topic, outbound, 2002))
        atReceiver.disconnected()
        assertNull(atReceiver.observation(2003))
        assertFalse(atReceiver.accept(atReceiver.topic, outbound, 2004))
        assertFalse(atReceiver.accept(atReceiver.topic, sender.packet(scope, first, 2, 2000), 3000))
        assertTrue(atReceiver.accept(atReceiver.topic, sender.packet(scope, first, 3, 3000), 3001))
        assertNull(atReceiver.observation(4000))
    }

    @Test fun cacheKeepsBoundedFreshPeersAndClearsOnDisconnect() {
        val fixture = SyntheticMqttFixture(lines)
        val clock = BenchClock(1, 0, 0, 6000)
        val peer = SignedBenchPeer(scope, first, second, fixture.publicKey, fixture.road, fixture.version, clock, 6000)
        assertTrue(peer.accept(peer.topic, fixture.packet(scope, second, 1, 1000), 1001))
        val sample = checkNotNull(peer.observation(1002))
        val cache = SyntheticPeerCache(2)
        cache.update(sample, 1002)
        cache.update(sample.copy(origin = "d".repeat(32)), 1002)
        cache.update(sample.copy(origin = "e".repeat(32)), 1002)
        assertEquals(2, cache.fresh(1003).size)
        assertTrue(cache.fresh(2000).isEmpty())
        cache.update(sample, 1002)
        cache.clear()
        assertTrue(cache.fresh(1002).isEmpty())
    }
}
