package com.blindcurve.app.domain

import kotlinx.coroutines.flow.Flow

private const val NANOS_PER_MILLI = 1_000_000L
private const val NANOS_PER_SECOND = 1_000_000_000.0

data class LocationFix(
    val position: GeoPoint,
    val horizontalAccuracyMeters: Float?,
    val acquiredElapsedRealtimeNanos: Long,
    val acquiredAtEpochMillis: Long? = null,
    val altitudeMeters: Double? = null,
    val verticalAccuracyMeters: Float? = null,
    val speedMetersPerSecond: Float? = null,
    val speedAccuracyMetersPerSecond: Float? = null,
    val bearingDegrees: Float? = null,
    val bearingAccuracyDegrees: Float? = null,
    val isMock: Boolean? = null,
) {
    val speedKilometersPerHour: Double?
        get() = speedMetersPerSecond?.takeIf { it.isFinite() && it >= 0 }?.times(3.6)

    val travelBearingDegrees: Float?
        get() = bearingDegrees?.takeIf { it.isFinite() && it >= 0 && it < 360 }

    fun ageMillis(nowNanos: Long): Long? = acquiredElapsedRealtimeNanos
        .takeIf { it > 0 && it <= nowNanos }
        ?.let { (nowNanos - it) / NANOS_PER_MILLI }
}

interface LocationTracker {
    fun observations(access: LocationAccess, intervalMillis: Long): Flow<LocationObservation>
}

sealed interface LocationObservation {
    data class Fix(val value: LocationFix, val receivedAtNanos: Long) : LocationObservation
    data class Status(val value: ProviderStatus) : LocationObservation
}

enum class ProviderStatus { STARTING, READY, UNAVAILABLE, DISABLED, PERMISSION_CHANGED }

data class DiagnosticsConfig(
    val intervalMillis: Long = 1_000,
    val refreshMillis: Long = 1_000,
    val staleAfterMillis: Long = 5_000,
    val missingAfterMillis: Long = 10_000,
    val poorAccuracyAboveMeters: Float = 50f,
)

enum class GpsStatus {
    STOPPED, WAITING, AVAILABLE, APPROXIMATE, POOR_ACCURACY, MOCK,
    CACHED, STALE, MISSING, DISABLED, PROVIDER_UNAVAILABLE, PERMISSION_CHANGED,
}

data class GpsDiagnostics(
    val status: GpsStatus = GpsStatus.STOPPED,
    val active: Boolean = false,
    val fix: LocationFix? = null,
    val fixAgeMillis: Long? = null,
    val updatesPerSecond: Double? = null,
)

internal class FixAssessment(
    startedAtNanos: Long,
    private val access: LocationAccess,
    private val config: DiagnosticsConfig,
) {
    private var latest: LocationFix? = null
    private var cachedAtNanos: Long? = null
    private var staleAtNanos: Long? = null
    private var earliestAcquisition = startedAtNanos
    private var providerStatus = ProviderStatus.STARTING
    private val arrivals = ArrayDeque<Long>()

    fun ingest(observation: LocationObservation, nowNanos: Long) {
        when (observation) {
            is LocationObservation.Status -> updateStatus(observation.value, nowNanos)
            is LocationObservation.Fix -> acceptFix(observation, nowNanos)
        }
    }

    private fun updateStatus(status: ProviderStatus, nowNanos: Long) {
        if (status == ProviderStatus.STARTING || status == ProviderStatus.DISABLED ||
            status == ProviderStatus.PERMISSION_CHANGED ||
            (status == ProviderStatus.UNAVAILABLE && providerStatus != ProviderStatus.UNAVAILABLE)
        ) {
            earliestAcquisition = nowNanos
            latest = null
            cachedAtNanos = null
            staleAtNanos = null
            arrivals.clear()
        }
        providerStatus = status
    }

    private fun acceptFix(observation: LocationObservation.Fix, nowNanos: Long) {
        if (providerStatus == ProviderStatus.DISABLED || providerStatus == ProviderStatus.PERMISSION_CHANGED) return
        val fix = observation.value
        if (fix.position.latitude !in -90.0..90.0 || fix.position.longitude !in -180.0..180.0) return
        val age = fix.ageMillis(nowNanos) ?: return
        val acquired = fix.acquiredElapsedRealtimeNanos
        if (acquired < earliestAcquisition) {
            if (acquired > (cachedAtNanos ?: 0L)) cachedAtNanos = acquired
            return
        }
        if (acquired <= (latest?.acquiredElapsedRealtimeNanos ?: 0L) ||
            observation.receivedAtNanos !in acquired..nowNanos
        ) return
        if (age > config.staleAfterMillis) {
            if (acquired > (staleAtNanos ?: 0L)) staleAtNanos = acquired
            return
        }

        latest = fix
        staleAtNanos = null
        providerStatus = ProviderStatus.READY
        if (arrivals.lastOrNull()?.let { observation.receivedAtNanos < it } == true) arrivals.clear()
        arrivals.addLast(observation.receivedAtNanos)
    }

    fun snapshot(nowNanos: Long): GpsDiagnostics {
        val current = latest
        val age = current?.ageMillis(nowNanos)
        val fresh = age != null && age <= config.staleAfterMillis
        val status = when {
            providerStatus == ProviderStatus.PERMISSION_CHANGED -> GpsStatus.PERMISSION_CHANGED
            providerStatus == ProviderStatus.DISABLED -> GpsStatus.DISABLED
            age != null && !fresh -> GpsStatus.STALE
            providerStatus == ProviderStatus.UNAVAILABLE -> GpsStatus.PROVIDER_UNAVAILABLE
            staleAtNanos != null && !fresh -> GpsStatus.STALE
            current?.isMock == true -> GpsStatus.MOCK
            fresh && access == LocationAccess.APPROXIMATE -> GpsStatus.APPROXIMATE
            fresh && !hasGoodAccuracy(current) -> GpsStatus.POOR_ACCURACY
            fresh -> GpsStatus.AVAILABLE
            (nowNanos - earliestAcquisition) / NANOS_PER_MILLI >= config.missingAfterMillis -> GpsStatus.MISSING
            cachedAtNanos != null -> GpsStatus.CACHED
            else -> GpsStatus.WAITING
        }
        val showFix = fresh && providerStatus == ProviderStatus.READY
        val cutoff = nowNanos - config.staleAfterMillis * NANOS_PER_MILLI
        while (arrivals.isNotEmpty() && arrivals.first() < cutoff) arrivals.removeFirst()
        val spanNanos = (arrivals.lastOrNull() ?: 0L) - (arrivals.firstOrNull() ?: 0L)
        return GpsDiagnostics(
            status = status,
            active = true,
            fix = current.takeIf { showFix },
            fixAgeMillis = age ?: (staleAtNanos ?: cachedAtNanos)?.let { (nowNanos - it) / NANOS_PER_MILLI },
            updatesPerSecond = if (showFix && spanNanos > 0) {
                (arrivals.size - 1) * NANOS_PER_SECOND / spanNanos
            } else null,
        )
    }

    private fun hasGoodAccuracy(fix: LocationFix?): Boolean =
        fix?.horizontalAccuracyMeters?.let { it.isFinite() && it in 0f..config.poorAccuracyAboveMeters } == true
}
