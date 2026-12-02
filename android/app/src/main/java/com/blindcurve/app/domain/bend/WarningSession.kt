package com.blindcurve.app.domain.bend

import com.blindcurve.app.domain.LocationFix
import kotlinx.coroutines.flow.MutableStateFlow

internal enum class AudioAvailability { IDLE, INITIALIZING, READY, SILENCED, UNAVAILABLE, FOCUS_DENIED, PLAYBACK_ERROR }
internal interface AdvisoryAudio : AutoCloseable {
    fun availability(): AudioAvailability
    fun play(stillEligible: () -> Boolean): Boolean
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
    private val audio: AdvisoryAudio?,
    private val nowNanos: () -> Long,
    private val output: MutableStateFlow<WarningView>,
    private val operational: () -> Boolean = { true },
) : AutoCloseable {
    private val matcher = BendMatcher(bundle)
    private val hasData = bundle != null
    private val sounded = mutableSetOf<BendKey>()
    private var playback: BendKey? = null
    private var nextAttempt = 0L
    private var decision = BendDecision(if (hasData) BendContext.LOCATION_UNCERTAIN else BendContext.NO_DATA)
    private var lastFixNanos: Long? = null
    private var closed = false

    init { publish() }

    fun observe(fix: LocationFix?) {
        if (closed || !operational()) return
        if (fix != null && fix.acquiredElapsedRealtimeNanos == lastFixNanos) return
        if (fix != null) lastFixNanos = fix.acquiredElapsedRealtimeNanos
        decision = matcher.evaluate(fix, nowNanos())
        sounded.removeAll(decision.rearm)
        tick()
    }

    fun tick() {
        if (closed) return
        val now = nowNanos()
        if (!operational()) {
            decision = matcher.evaluate(null, now)
        } else if (decision.expiresAtNanos?.let { now >= it } == true) {
            decision = BendDecision(if (hasData) BendContext.LOCATION_UNCERTAIN else BendContext.NO_DATA)
        }
        val eligible = decision.approach?.takeIf { it.context == BendContext.AHEAD }
        val available = audio?.availability() == AudioAvailability.READY
        // A cue initiated on approach may finish inside the same bend if fresh evidence continues.
        if (playback != null && (decision.approach?.key != playback || !available)) stopPlayback()
        if (eligible != null && eligible.key !in sounded && available && now >= nextAttempt) {
            nextAttempt = now + 500_000_000
            val submitted = audio?.play {
                !closed && operational() && decision.approach == eligible &&
                    decision.expiresAtNanos?.let { nowNanos() < it } == true
            } == true
            if (submitted) {
                sounded += eligible.key
                playback = eligible.key
            }
        }
        publish()
    }

    private fun publish() {
        output.value = WarningView(
            decision.context, hasData, decision.approach, decision.expiresAtNanos,
            audio?.availability() ?: AudioAvailability.IDLE,
        )
    }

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
