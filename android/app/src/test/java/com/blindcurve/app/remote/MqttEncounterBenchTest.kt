package com.blindcurve.app.remote

import com.blindcurve.app.domain.TripState
import com.blindcurve.app.domain.TripStatus
import com.blindcurve.app.domain.encounter.BenchClock
import com.blindcurve.app.domain.encounter.EncounterKind
import com.blindcurve.app.domain.encounter.SignedBenchPeer
import com.blindcurve.app.ui.forTrip
import com.blindcurve.app.ui.showsEncounter
import org.junit.Assert.*
import org.junit.Test

class MqttEncounterBenchTest {
    private val lines = checkNotNull(javaClass.getResourceAsStream("/signed-encounter/phase4b-wire.txt"))
        .bufferedReader().use { it.readLines() }
    private val scope = "a".repeat(32)
    private val first = "b".repeat(32)
    private val second = "c".repeat(32)
    private val creator = SyntheticMqttFixture(lines)
    private val joiner = SyntheticMqttFixture(lines)
    private var now = 0L
    private val deadline = 15_000L

    private fun receiver(local: String, origin: String, sender: SyntheticMqttFixture): MqttEncounterBench =
        MqttEncounterBench(SignedBenchPeer(scope, local, origin, sender.publicKey, sender.road, sender.version,
            BenchClock(1, 0, 0, deadline), deadline), sender.road) { now }

    private fun deliver(receiver: MqttEncounterBench, origin: String, sender: SyntheticMqttFixture,
        slot: FixtureSlot, creatorSide: Boolean): Boolean = receiver.receive(BenchPacket("bc/v1/$scope/$origin",
        sender.packet(scope, origin, slot.sequence, now, slot, creatorSide)))

    @Test
    fun warningBelongsToCurrentTripAndSessionUntilDeadline() {
        val lease = AccountLease("user", 1)
        val trip = TripState(id = "trip", status = TripStatus.ACTIVE)
        val view = MqttBenchView(active = true, tripId = trip.id, lease = lease, encounterUntil = 5000)
        assertTrue(view.forTrip(trip, lease).showsEncounter(4999))
        assertFalse(view.forTrip(trip, lease).showsEncounter(5000))
        assertFalse(view.forTrip(trip.copy(status = TripStatus.STOPPING), lease).showsEncounter(4999))
        assertFalse(view.forTrip(trip.copy(id = "next"), lease).showsEncounter(4999))
        assertFalse(view.forTrip(trip.copy(synthetic = true), lease).showsEncounter(4999))
        assertFalse(view.forTrip(trip, null).showsEncounter(4999))
        assertFalse(view.forTrip(trip, lease.copy(generation = 2)).showsEncounter(4999))
        assertFalse(MqttBenchView().forTrip(trip, lease).showsEncounter(4999))
    }

    @Test
    fun pairedDevicesPredictIndependentlyAndExpireDuringTransportSilence() {
        val a = receiver(first, second, joiner)
        val b = receiver(second, first, creator)
        now = 4000
        for (round in 0..1) {
            val slot = checkNotNull(FixtureSlot.at(now))
            a.published(creator.ownTrack(slot, true, now, deadline))
            b.published(joiner.ownTrack(slot, false, now, deadline))
            assertTrue(deliver(a, second, joiner, slot, false))
            assertTrue(deliver(b, first, creator, slot, true))
            assertEquals(if (round == 0) EncounterKind.UNKNOWN else EncounterKind.ONCOMING, a.at().encounter.kind)
            assertEquals(a.at().encounter.kind, b.at().encounter.kind)
            if (round == 0) now += 1100
        }
        a.interrupted()
        now += 700
        assertEquals(EncounterKind.ONCOMING, a.at().encounter.kind)
        now += 300
        assertEquals(EncounterKind.UNKNOWN, a.at().encounter.kind)
        assertEquals(0L, a.at().freshUntil)
        now = 8000
        val resumed = checkNotNull(FixtureSlot.at(now))
        assertTrue(deliver(a, second, joiner, resumed, false))
        assertEquals(EncounterKind.UNKNOWN, a.at().encounter.kind)
        a.clear()
        assertEquals(0L, a.at().freshUntil)
        assertFalse(deliver(a, second, joiner, resumed, false))
    }

    @Test
    fun firstFreshPacketAfterBreakCannotReuseTheOldMovementBaseline() {
        val a = receiver(first, second, joiner)
        now = 4200
        assertTrue(deliver(a, second, joiner, checkNotNull(FixtureSlot.at(now)), false))
        now = 5110
        val secondSlot = checkNotNull(FixtureSlot.at(now))
        assertTrue(deliver(a, second, joiner, secondSlot, false))
        a.published(creator.ownTrack(secondSlot, true, now, deadline))
        assertEquals(EncounterKind.ONCOMING, a.at().encounter.kind)
        a.interrupted()
        now = 5200
        assertEquals(EncounterKind.ONCOMING, a.at().encounter.kind)
        val newLinkSample = FixtureSlot(secondSlot.sequence + 1, 1200)
        assertTrue(deliver(a, second, joiner, newLinkSample, false))
        a.published(creator.ownTrack(newLinkSample, true, now, deadline))
        assertEquals(EncounterKind.UNKNOWN, a.at().encounter.kind)
    }

    @Test
    fun wrongSignerAndSameDirectionCannotActivateWarning() {
        val a = receiver(first, second, joiner)
        now = 4000
        val firstSlot = checkNotNull(FixtureSlot.at(now))
        assertFalse(deliver(a, second, creator, firstSlot, true))
        assertEquals(0L, a.at().freshUntil)
        assertTrue(deliver(a, second, joiner, firstSlot, false))
        now += 1100
        val secondSlot = checkNotNull(FixtureSlot.at(now))
        assertTrue(deliver(a, second, joiner, secondSlot, false))
        a.published(joiner.ownTrack(secondSlot, false, now, deadline))
        assertEquals(EncounterKind.NO_WITNESS, a.at().encounter.kind)
    }
}
