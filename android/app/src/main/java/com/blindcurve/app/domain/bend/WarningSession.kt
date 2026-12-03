package com.blindcurve.app.domain.bend

import com.blindcurve.app.domain.LocationFix
import kotlinx.coroutines.flow.MutableStateFlow

internal enum class AudioAvailability { IDLE, INITIALIZING, READY, SILENCED, UNAVAILABLE, FOCUS_DENIED, PLAYBACK_ERROR }
internal interface AdvisoryAudio : AutoCloseable {
    fun availability(): AudioAvailability
    fun play(stillEligible: () -> Boolean): Boolean
    fun playbackStarted(): Boolean
    fun stop()
}

internal data class WarningView(
    val context: BendContext = BendContext.NO_DATA,
    val hazardDataAvailable: Boolean = false,
    val advisory: Approach? = null,
    val expiresAtNanos: Long? = null,
    val audio: AudioAvailability = AudioAvailability.IDLE,
)

internal class WarningSession(
    bundle: HazardBundle?,
    audio: AdvisoryAudio?,
    private val nowNanos: () -> Long,
    private val output: MutableStateFlow<WarningView>,
    private val operational: () -> Boolean = { true },
) : AutoCloseable {
    private var matcher = BendMatcher(bundle)
    private var hasData = bundle != null
    private var audio = audio
    private var datasetDeadline: Long? = null
    private var datasetEligible: () -> Boolean = { true }
    private val sounded = mutableSetOf<BendKey>()
    private var playback: BendKey? = null
    private var submittedAt = 0L
    private var nextAttempt = 0L
    private var decision = BendDecision(if (hasData) BendContext.LOCATION_UNCERTAIN else BendContext.NO_DATA)
    private var lastFixNanos: Long? = null
    private var closed = false

    init { publish() }

    fun useDataset(
        bundle: HazardBundle?,
        deadline: Long?,
        contentsChanged: Boolean,
        stillEligible: () -> Boolean,
        createAudio: () -> AdvisoryAudio,
        unchangedZones: Set<String> = emptySet(),
    ) {
        if (closed) return
        if (contentsChanged || hasData != (bundle != null)) {
            playback?.let { if (audio?.playbackStarted() == true) sounded += it }
            stopPlayback()
            matcher = BendMatcher(bundle)
            hasData = bundle != null
            sounded.removeAll { it.zoneId !in unchangedZones }
            lastFixNanos = null
            decision = unknownDecision()
        }
        datasetDeadline = deadline
        datasetEligible = stillEligible
        if (hasData && audio == null) audio = createAudio()
        tick()
    }

    fun observe(fix: LocationFix?) {
        if (closed || !operational() || !dataCurrent(nowNanos())) return
        if (fix != null && fix.acquiredElapsedRealtimeNanos == lastFixNanos) return
        if (fix != null) lastFixNanos = fix.acquiredElapsedRealtimeNanos
        decision = matcher.evaluate(fix, nowNanos())
        sounded.removeAll(decision.rearm)
        tick()
    }

    fun tick() {
        if (closed) return
        val now = nowNanos()
        if (!dataCurrent(now)) {
            if (hasData) {
                matcher = BendMatcher(null)
                hasData = false
                lastFixNanos = null
                sounded.clear()
            }
            decision = unknownDecision()
        } else if (!operational()) {
            decision = matcher.evaluate(null, now)
        } else if (decision.expiresAtNanos?.let { now >= it } == true) {
            decision = unknownDecision()
        }
        val eligible = decision.approach?.takeIf { it.context == BendContext.AHEAD }
        val audio = audio
        val available = audio?.availability() == AudioAvailability.READY
        playback?.let { key -> if (key !in decision.rearm && audio?.playbackStarted() == true) sounded += key }
        // A cue initiated on approach may finish inside the same bend if fresh evidence continues.
        val pending = playback != null && playback !in sounded
        if (playback != null && (decision.approach?.key != playback || !available ||
                (pending && (eligible?.key != playback || now - submittedAt >= 500_000_000)))
        ) stopPlayback()
        if (eligible != null && playback == null && eligible.key !in sounded && available && now >= nextAttempt) {
            nextAttempt = now + 500_000_000
            val submitted = audio.play {
                !closed && operational() && dataCurrent(nowNanos()) && decision.approach == eligible &&
                    decision.expiresAtNanos?.let { nowNanos() < it } == true
            }
            if (submitted) {
                playback = eligible.key
                submittedAt = now
            }
        }
        publish()
    }

    private fun publish() {
        val cueDeadline = decision.expiresAtNanos?.let { fixDeadline ->
            datasetDeadline?.let { minOf(fixDeadline, it) } ?: fixDeadline
        }
        output.value = WarningView(
            decision.context, hasData, decision.approach, cueDeadline,
            audio?.availability() ?: AudioAvailability.IDLE,
        )
    }

    private fun dataCurrent(now: Long) = (datasetDeadline?.let { now < it } ?: true) && datasetEligible()

    private fun unknownDecision() = BendDecision(if (hasData) BendContext.LOCATION_UNCERTAIN else BendContext.NO_DATA)

    private fun stopPlayback() {
        playback = null
        audio?.stop()
    }

    override fun close() {
        if (closed) return
        closed = true
        sounded.clear()
        stopPlayback()
        audio?.close()
        output.value = WarningView()
    }
}
