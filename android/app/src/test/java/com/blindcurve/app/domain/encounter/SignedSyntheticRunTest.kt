package com.blindcurve.app.domain.encounter

import com.blindcurve.app.domain.bend.AdvisoryAudio
import com.blindcurve.app.domain.bend.AudioAvailability
import org.junit.Assert.*
import org.junit.Test

class SignedSyntheticRunTest {
    private fun fixture() = checkNotNull(javaClass.getResourceAsStream("/signed-encounter/phase4b-wire.txt"))
        .bufferedReader().use { it.readLines() }

    @Test
    fun signedFixtureStartsAndEndsWithoutRefreshingAcquisition() {
        val run = SignedSyntheticRun(fixture(), 1000)
        assertEquals(EncounterKind.UNKNOWN, run.at(1899).kind)
        assertEquals(EncounterKind.ONCOMING, run.at(1900).kind)
        assertEquals(EncounterKind.ONCOMING, run.at(2900).kind)
        assertEquals(EncounterKind.UNKNOWN, run.at(2901).kind)
        val disconnected = SignedSyntheticRun(fixture(), 1000)
        assertEquals(EncounterKind.ONCOMING, disconnected.at(1900).kind)
        disconnected.disconnect()
        assertEquals(EncounterKind.UNKNOWN, disconnected.at(1901).kind)
    }

    @Test
    fun exactTopicSignatureAndReplayAreRequired() {
        val fixture = fixture()
        val road = EncounterRoad(fixture[3], fixture[1], fixture[4].toDouble(), 120.0, 214.0)
        val peer = SignedBenchPeer("a".repeat(32), "b".repeat(32), "c".repeat(32),
            fixture[0], road, fixture[2], BenchClock(1, 0, 0, 5000), 5000)
        val first = fixture[7].toByteArray()
        val second = fixture[8].toByteArray()
        assertFalse(peer.accept("other", first, 1000))
        assertTrue(peer.accept(peer.topic, first, 1000))
        assertFalse(peer.accept(peer.topic, first, 1000))
        val forged = fixture[8].replaceFirst("\"signature\":\"", "\"signature\":\"A").toByteArray()
        assertFalse(peer.accept(peer.topic, forged, 1900))
        assertTrue(peer.accept(peer.topic, second, 1900))
        assertNotNull(peer.track(1900))
        assertTrue(peer.accept(peer.topic, fixture[9].toByteArray(), 2100))
        assertNull(peer.track(2100))
        peer.disconnected()
        assertFalse(peer.accept(peer.topic, second, 2101))
    }

    @Test
    fun signedStopOrReversalClearsEvidenceAndFreshnessDiagnostics() {
        val lines = fixture()
        val road = EncounterRoad(lines[3], lines[1], lines[4].toDouble(), 120.0, 214.0)
        for ((index, changed) in lines.subList(10, 12).withIndex()) {
            val peer = SignedBenchPeer("a".repeat(32), "b".repeat(32), "c".repeat(32),
                lines[0], road, lines[2], BenchClock(1, -8, 8, 5000), 5000)
            assertTrue(peer.accept(peer.topic, lines[7].toByteArray(), 1000))
            assertTrue(peer.accept(peer.topic, lines[8].toByteArray(), 1900))
            assertNotNull(peer.track(1900))
            assertEquals(8L, peer.diagnostics(1900).upperAgeMs)
            assertEquals(16L, peer.diagnostics(1900).clockWidthMs)
            assertTrue(peer.accept(peer.topic, changed.toByteArray(), 2100))
            assertNull(peer.track(2100))
            // A reversal retains one fresh fix for reacquisition, yet supplies no qualified track.
            if (index == 0) assertNull(peer.diagnostics(2100).upperAgeMs)
            else assertEquals(8L, peer.diagnostics(2100).upperAgeMs)
        }
    }

    @Test
    fun audioRechecksEligibilityAtOnsetAndStopsAfterOneSubmission() {
        val audio = FakeAudio()
        val cue = SyntheticEncounterCue(audio)
        var eligible = true
        audio.beforeOnset = { eligible = false }
        cue.update { eligible }
        assertEquals(0, audio.started)
        eligible = true
        audio.beforeOnset = {}
        audio.availability = AudioAvailability.SILENCED
        cue.update { eligible }
        assertEquals(0, audio.started)
        audio.availability = AudioAvailability.READY
        cue.update { eligible }
        cue.update { eligible }
        assertEquals(1, audio.started)
        eligible = false
        cue.update { eligible }
        assertEquals(1, audio.stopped)
        eligible = true
        cue.update { eligible }
        assertEquals(1, audio.started)
    }

    @Test
    fun expiryCancelsSubmittedAudioWithoutWaitingForPlaybackProgress() {
        val audio = FakeAudio().apply { progresses = false }
        val cue = SyntheticEncounterCue(audio)
        val run = SignedSyntheticRun(fixture(), 1000)
        cue.update { run.at(1900).kind == EncounterKind.ONCOMING }
        assertEquals(SyntheticEncounterCue.State.SUBMITTED, cue.state)
        cue.update { run.at(2901).kind == EncounterKind.ONCOMING }
        assertEquals(SyntheticEncounterCue.State.STOPPED, cue.state)
        assertEquals(1, audio.stopped)
        cue.update { true }
        assertEquals(1, audio.started)
    }

    private class FakeAudio : AdvisoryAudio {
        var beforeOnset: () -> Unit = {}
        var availability = AudioAvailability.READY
        var started = 0
        var stopped = 0
        var progresses = true
        override fun availability() = availability
        override fun play(stillEligible: () -> Boolean): Boolean {
            beforeOnset()
            if (!stillEligible()) return false
            started++
            return true
        }
        override fun playbackStarted() = progresses && started > 0
        override fun stop() { stopped++ }
        override fun close() = Unit
    }
}
