package com.blindcurve.app.domain

import com.blindcurve.app.domain.bend.*
import kotlinx.coroutines.flow.MutableStateFlow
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
        var closed = false
        var beforePlay: () -> Unit = {}
        override fun availability() = status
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
