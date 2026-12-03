package com.blindcurve.app.domain

import com.blindcurve.app.domain.bend.*
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class BendWarningSessionTest {
    private val bundle = straightBundle()
    private val output = MutableStateFlow(WarningView())
    private val audio = FakeAudio()
    private var time = ns(1)
    private var operational = true
    private val session = WarningSession(bundle, audio, { time }, output) { operational }

    @Test fun expiresAtAcquisitionDeadlineAndRejectsDuplicateReplay() {
        sample(105.0, 1)
        val fix = sample(125.0, 2)
        assertEquals(1, audio.plays)
        time = ns(3)
        session.tick()
        assertNull(output.value.advisory)
        assertFalse(audio.playing)
        session.observe(fix)
        assertNull(output.value.advisory)
        assertEquals(1, audio.plays)
    }

    @Test fun mutedVisualRemainsAndEligibleUnmutePlaysOnce() {
        audio.status = AudioAvailability.SILENCED
        sample(105.0, 1)
        sample(125.0, 2)
        assertEquals(BendContext.AHEAD, output.value.context)
        assertEquals(0, audio.plays)
        audio.status = AudioAvailability.READY
        time += 100_000_000
        session.tick()
        session.tick()
        sample(145.0, 3)
        assertEquals(1, audio.plays)
        operational = false
        session.tick()
        assertNull(output.value.advisory)
        assertFalse(audio.playing)
    }

    @Test fun confirmedRetreatRearmsOneCue() {
        sample(105.0, 1)
        sample(125.0, 2)
        sample(105.0, 3)
        sample(85.0, 4)
        sample(65.0, 5)
        sample(85.0, 6)
        sample(105.0, 7)
        sample(125.0, 8)
        assertEquals(2, audio.plays)
    }

    @Test fun deadlineCrossedDuringPlaybackPreparationDisallowsSubmissionAndCloseClearsState() {
        audio.beforePlay = { time = ns(3) }
        sample(105.0, 1)
        sample(125.0, 2)
        assertEquals(0, audio.plays)
        session.tick()
        assertNull(output.value.advisory)
        session.close()
        assertTrue(audio.closed)
        assertEquals(WarningView(), output.value)
    }

    @Test fun missingHazardDataDoesNotCreateAdvisory() {
        WarningSession(null, null, { time }, output).use {
            it.observe(location(bundle, 130.0, 1))
            assertEquals(BendContext.NO_DATA, output.value.context)
            assertFalse(output.value.hazardDataAvailable)
            assertNull(output.value.advisory)
        }
    }

    @Test fun downloadDuringEmptyTripWaitsForNewFixesAndWithdrawalStopsAudio() {
        var admitted = true
        WarningSession(null, null, { time }, output).use { trip ->
            trip.observe(location(bundle, 105.0, 1))
            trip.useDataset(bundle, ns(10), true, { admitted }, { audio })
            assertNull(output.value.advisory)
            time = ns(2)
            trip.observe(location(bundle, 105.0, 2))
            assertEquals(0, audio.plays)
            time = ns(3)
            trip.observe(location(bundle, 125.0, 3))
            assertTrue(audio.playing)
            admitted = false
            trip.tick()
            assertFalse(audio.playing)
            assertEquals(BendContext.NO_DATA, output.value.context)
        }
    }

    @Test fun datasetExpiryDuringAudioOnsetBlocksPlaybackEvenWithFreshFix() {
        session.useDataset(bundle, ns(2) + 5, true, { true }, { audio })
        audio.beforePlay = { time = ns(2) + 5 }
        sample(105.0, 1)
        sample(125.0, 2)
        assertEquals(0, audio.plays)
        session.tick()
        assertEquals(BendContext.NO_DATA, output.value.context)
    }

    @Test fun periodicDownloadWithUnchangedContentsDoesNotRearmCue() {
        session.useDataset(bundle, ns(6), true, { true }, { audio })
        sample(105.0, 1)
        sample(125.0, 2)
        assertEquals(1, audio.plays)
        session.useDataset(bundle, ns(12), false, { true }, { audio })
        sample(145.0, 3)
        assertEquals(1, audio.plays)
    }

    @Test fun unrelatedPublicationDoesNotRepeatAnAlreadySpokenCue() {
        session.useDataset(bundle, ns(10), true, { true }, { audio })
        sample(105.0, 1)
        sample(125.0, 2)
        val key = RoadKey("distant-fixture", "1")
        val distant = Road(key, LocalFrame(GeoPoint(0.01, 0.0)), listOf(PointM(0.0, 0.0), PointM(400.0, 0.0)), null, 1.0)
        val more = bundle.copy(roads = bundle.roads + distant,
            turns = bundle.turns + BlindTurn(BendKey(key, "distant-bend"), StationInterval(180.0, 210.0), setOf(1)))
        session.useDataset(more, ns(12), true, { true }, { audio }, unchangedZones = setOf("test-bend"))
        sample(135.0, 3)
        sample(155.0, 4)
        assertEquals(BendContext.AHEAD, output.value.context)
        assertEquals(1, audio.plays)
    }

    @Test fun cancellingBeforePlaybackProgressDoesNotConsumeTraversal() {
        audio.hasProgress = false
        sample(105.0, 1)
        sample(125.0, 2)
        assertEquals(1, audio.plays)
        audio.status = AudioAvailability.SILENCED
        time += 100_000_000
        session.tick()
        assertFalse(audio.playing)
        audio.status = AudioAvailability.READY
        time = ns(2) + 600_000_000
        session.tick()
        assertEquals(2, audio.plays)
        audio.hasProgress = true
        session.tick()
        audio.status = AudioAvailability.SILENCED
        session.tick()
        audio.status = AudioAvailability.READY
        sample(145.0, 3)
        assertEquals(2, audio.plays)
    }

    @Test fun tripProviderHookDeliversEligibleFixesAndTripStopCancelsAudio() = runBlocking {
        withTimeout(3_000) {
            val events = Channel<LocationObservation>()
            val tracker = object : LocationTracker {
                override fun observations(access: LocationAccess, intervalMillis: Long) = flow {
                    for (event in events) emit(event)
                }
            }
            val trip = TripSession({ time }, { 0L })
            val id = checkNotNull(trip.requestStart())
            trip.promoted(id)
            val warning = WarningSession(bundle, audio, { time }, output) { trip.state.value.tracking }
            val tracking = launch { trip.track(id, LocationAccess.PRECISE, tracker, onWarningFix = warning::observe) }
            for ((station, t) in listOf(105.0 to 1L, 125.0 to 2L)) {
                time = ns(t)
                events.send(LocationObservation.Fix(location(bundle, station, t), time))
                trip.state.first { it.gps.fix?.acquiredElapsedRealtimeNanos == ns(t) }
            }
            assertEquals(BendContext.AHEAD, output.value.context)
            assertTrue(audio.playing)
            trip.requestStop(id)
            warning.tick()
            assertNull(output.value.advisory)
            assertFalse(audio.playing)
            warning.close()
            tracking.cancelAndJoin()
        }
    }

    private fun sample(station: Double, seconds: Long): LocationFix {
        time = ns(seconds)
        val fix = location(bundle, station, seconds)
        session.observe(fix)
        return fix
    }

    private class FakeAudio : AdvisoryAudio {
        var status = AudioAvailability.READY
        var plays = 0
        var playing = false
        var hasProgress = true
        var closed = false
        var beforePlay: () -> Unit = {}
        override fun availability() = status
        override fun playbackStarted() = playing && hasProgress
        override fun play(stillEligible: () -> Boolean): Boolean {
            beforePlay()
            if (!stillEligible()) return false
            plays++
            playing = true
            return true
        }
        override fun stop() { playing = false }
        override fun close() { closed = true }
    }
}
