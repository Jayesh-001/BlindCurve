package com.blindcurve.app.domain

import java.util.UUID
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

enum class TripStatus { IDLE, STARTING, ACTIVE, DEGRADED, STOPPING, ENDED, FAILED }
enum class TripEndReason {
    USER, PERMISSION_REVOKED, LOCATION_DISABLED, START_FAILED, TRACKING_FAILED, SERVICE_STOPPED, CLEANUP_UNCONFIRMED,
}

data class TripState(
    val id: String? = null,
    val status: TripStatus = TripStatus.IDLE,
    val startedAtEpochMillis: Long? = null,
    val startedAtNanos: Long? = null,
    val elapsedMillis: Long = 0,
    val estimatedDistanceMeters: Double = 0.0,
    val gps: GpsDiagnostics = GpsDiagnostics(),
    val endReason: TripEndReason? = null,
    val synthetic: Boolean = false,
) {
    val tracking: Boolean get() = status == TripStatus.ACTIVE || status == TripStatus.DEGRADED
    val ownsLocation: Boolean get() = tracking || status == TripStatus.STARTING || status == TripStatus.STOPPING
}

/** All state transitions run on the main dispatcher in production. */
internal class TripSession(
    private val nowNanos: () -> Long,
    private val wallMillis: () -> Long,
    private val config: DiagnosticsConfig = DiagnosticsConfig(),
) {
    private val mutableState = MutableStateFlow(TripState())
    val state = mutableState.asStateFlow()

    fun requestStart(synthetic: Boolean = false): String? {
        if (state.value.ownsLocation) return null
        val id = UUID.randomUUID().toString()
        mutableState.value = TripState(id = id, status = TripStatus.STARTING, synthetic = synthetic)
        return id
    }

    fun promoted(id: String): Boolean {
        val current = state.value
        if (current.id != id || current.status != TripStatus.STARTING) return false
        mutableState.value = current.copy(
            status = TripStatus.DEGRADED,
            startedAtEpochMillis = wallMillis(),
            startedAtNanos = nowNanos(),
            gps = if (current.synthetic) GpsDiagnostics() else GpsDiagnostics(status = GpsStatus.WAITING, active = true),
        )
        return true
    }

    fun requestStop(id: String, reason: TripEndReason = TripEndReason.USER) {
        val current = state.value
        if (current.id != id || !current.ownsLocation || current.status == TripStatus.STOPPING) return
        mutableState.value = current.copy(
            status = TripStatus.STOPPING,
            elapsedMillis = elapsed(current, nowNanos()),
            gps = GpsDiagnostics(),
            endReason = reason,
        )
    }

    fun finish(id: String, fallback: TripEndReason) {
        val current = state.value
        if (current.id != id || !current.ownsLocation) return
        val reason = current.endReason ?: fallback
        mutableState.value = current.copy(
            status = if (reason == TripEndReason.USER) TripStatus.ENDED else TripStatus.FAILED,
            elapsedMillis = if (current.status == TripStatus.STOPPING) current.elapsedMillis else elapsed(current, nowNanos()),
            gps = GpsDiagnostics(),
            endReason = reason,
        )
    }

    fun markCleanupUnconfirmed(id: String) {
        val current = state.value
        if (current.id == id && current.status == TripStatus.STOPPING) {
            mutableState.value = current.copy(endReason = TripEndReason.CLEANUP_UNCONFIRMED)
        }
    }

    suspend fun track(
        id: String,
        access: LocationAccess,
        tracker: LocationTracker,
        intervalMillis: Long = config.intervalMillis,
        onWarningFix: (LocationFix?) -> Unit = {},
    ) = coroutineScope {
        val current = state.value
        val start = current.startedAtNanos
        if (current.id != id || current.synthetic || !current.tracking || start == null) return@coroutineScope
        val assessment = FixAssessment(start, access, config)
        val distance = TripDistance()
        val ticks = launch {
            while (true) {
                delay(config.refreshMillis)
                val now = nowNanos()
                publish(id, assessment.snapshot(now), distance, now)
            }
        }
        try {
            tracker.observations(access, intervalMillis)
                .takeWhile { observation ->
                    val session = state.value
                    if (session.id != id || !session.tracking) return@takeWhile false
                    if (observation == LocationObservation.Status(ProviderStatus.PERMISSION_CHANGED)) {
                        requestStop(id, TripEndReason.PERMISSION_REVOKED)
                        return@takeWhile false
                    }
                    val now = nowNanos()
                    assessment.ingest(observation, now)
                    val gps = assessment.snapshot(now)
                    publish(id, gps, distance, now)
                    onWarningFix(gps.fix.takeIf { gps.status == GpsStatus.AVAILABLE })
                    true
                }.collect {}
        } finally {
            ticks.cancel()
        }
    }

    private fun publish(id: String, gps: GpsDiagnostics, distance: TripDistance, now: Long) {
        val current = state.value
        if (current.id != id || !current.tracking) return
        val usableFix = gps.fix.takeIf { gps.status == GpsStatus.AVAILABLE }
        distance.observe(usableFix)
        mutableState.value = current.copy(
            status = if (usableFix != null) TripStatus.ACTIVE else TripStatus.DEGRADED,
            elapsedMillis = elapsed(current, now),
            estimatedDistanceMeters = distance.meters,
            gps = gps.copy(fix = usableFix),
        )
    }

    private fun elapsed(trip: TripState, now: Long): Long =
        trip.startedAtNanos?.let { (now - it).coerceAtLeast(0) / 1_000_000 } ?: 0
}
