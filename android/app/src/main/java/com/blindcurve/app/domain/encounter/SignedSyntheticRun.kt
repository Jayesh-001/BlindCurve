package com.blindcurve.app.domain.encounter

import com.blindcurve.app.domain.bend.AdvisoryAudio
import com.blindcurve.app.domain.bend.AudioAvailability

/** Offline replay of Python-signed bench bytes; no dependency on account, service or device GPS. */
internal class SignedSyntheticRun(lines: List<String>, private val start: Long) {
    init { require(lines.size >= 9) }

    private val road = EncounterRoad(lines[3], lines[1], lines[4].toDouble(), lines[5].toDouble(), lines[6].toDouble())
    private val peer = SignedBenchPeer("a".repeat(32), "b".repeat(32), "c".repeat(32),
        lines[0], road, lines[2], BenchClock(1, start - 1000, start - 1000, start + 3000), start + 3000)
    private val second = lines[8].toByteArray(Charsets.US_ASCII)
    private val ego = StationTrack(road.geometry, road.branch, 100.0, 100.0, 10.0, 10.0, 1,
        start + 900, start + 900, start + 1901)
    private var secondSubmitted = false
    private var closed = false

    init { require(peer.accept(peer.topic, lines[7].toByteArray(Charsets.US_ASCII), start)) }

    fun at(now: Long): Encounter {
        if (closed) return Encounter(EncounterKind.UNKNOWN)
        if (!secondSubmitted && now >= start + 900) {
            secondSubmitted = true
            peer.accept(peer.topic, second, now)
        }
        return EncounterPrediction.predict(ego, peer.track(now), road, now)
    }

    fun disconnect() {
        closed = true
        peer.disconnected()
    }

    fun diagnostics(now: Long): PeerDiagnostics = peer.diagnostics(now)
}

/** One onset per isolated run. A driver trip never creates this controller. */
internal class SyntheticEncounterCue(private val audio: AdvisoryAudio) {
    enum class State { IDLE, SUBMITTED, PROGRESS_OBSERVED, STOPPED }

    var state = State.IDLE
        private set

    fun update(eligible: () -> Boolean) {
        if (!eligible() || audio.availability() != AudioAvailability.READY) {
            stop()
            return
        }
        if (state == State.IDLE && audio.play(eligible)) {
            state = State.SUBMITTED
        }
        if (state == State.SUBMITTED && audio.playbackStarted()) {
            if (eligible()) state = State.PROGRESS_OBSERVED else stop()
        }
    }

    fun stop() {
        if (state == State.SUBMITTED || state == State.PROGRESS_OBSERVED) {
            state = State.STOPPED
            audio.stop()
        }
    }
}
