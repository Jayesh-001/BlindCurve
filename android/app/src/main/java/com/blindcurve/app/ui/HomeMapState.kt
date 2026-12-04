package com.blindcurve.app.ui

import com.blindcurve.app.domain.DiagnosticsConfig
import com.blindcurve.app.domain.GeoPoint
import com.blindcurve.app.domain.GpsDiagnostics
import com.blindcurve.app.domain.GpsStatus
import com.blindcurve.app.domain.InternetStatus
import com.blindcurve.app.domain.LocationAccess
import com.blindcurve.app.domain.LocationFix
import com.blindcurve.app.domain.TripState
import kotlin.math.log2

internal enum class MapAvailability {
    DISABLED, UNCONFIGURED, CHECKING, OFFLINE, AVAILABLE;

    fun canRender(hasCachedMarks: Boolean): Boolean = when (this) {
        AVAILABLE -> true
        CHECKING, OFFLINE -> hasCachedMarks
        DISABLED, UNCONFIGURED -> false
    }
}

internal fun mapAvailability(configured: Boolean, internet: InternetStatus, synthetic: Boolean): MapAvailability =
    when {
        synthetic -> MapAvailability.DISABLED
        !configured -> MapAvailability.UNCONFIGURED
        internet == InternetStatus.CHECKING -> MapAvailability.CHECKING
        internet != InternetStatus.ONLINE -> MapAvailability.OFFLINE
        else -> MapAvailability.AVAILABLE
    }

internal enum class MapLoad {
    LOADING, READY, UNAVAILABLE;

    fun update(rendered: Boolean): MapLoad = when {
        this != LOADING -> this
        rendered -> READY
        else -> UNAVAILABLE
    }
}

internal data class MapLocation(val status: GpsStatus, val fix: LocationFix? = null) {
    val accuracyMeters: Float? get() = fix?.horizontalAccuracyMeters?.takeIf { it.isFinite() && it > 0f }

    // Keep a neighborhood in view for coarse fixes, instead of implying street-level precision.
    val recenterZoom: Float
        get() = accuracyMeters?.let { (17.0 - log2((it / 50.0).coerceAtLeast(1.0))).toFloat() }
            ?.coerceIn(3f, 17f) ?: 12f
}

private val mapFreshnessMillis = DiagnosticsConfig().staleAfterMillis

internal fun mapLocation(access: LocationAccess, diagnostics: GpsDiagnostics, trip: TripState, nowNanos: Long): MapLocation {
    if (!access.canTrack) return MapLocation(GpsStatus.PERMISSION_CHANGED)
    if (trip.synthetic && trip.ownsLocation) return MapLocation(GpsStatus.STOPPED)
    val gps = if (trip.ownsLocation) trip.gps else diagnostics
    if (!gps.active) return MapLocation(gps.status)
    val fix = gps.fix ?: return MapLocation(gps.status)
    if (fix.isMock == true) return MapLocation(GpsStatus.MOCK)
    if (fix.position.latitude !in -90.0..90.0 || fix.position.longitude !in -180.0..180.0) {
        return MapLocation(GpsStatus.MISSING)
    }
    val matchingAccess = when (gps.status) {
        GpsStatus.AVAILABLE, GpsStatus.POOR_ACCURACY -> access == LocationAccess.PRECISE
        GpsStatus.APPROXIMATE -> access == LocationAccess.APPROXIMATE
        else -> return MapLocation(gps.status)
    }
    if (!matchingAccess) return MapLocation(GpsStatus.PERMISSION_CHANGED)
    val age = fix.ageMillis(nowNanos)
    if (age == null || age > mapFreshnessMillis) return MapLocation(GpsStatus.STALE)
    return MapLocation(gps.status, fix)
}

internal fun showMapStudy(selected: Boolean, trip: TripState): Boolean =
    selected && !(trip.synthetic && trip.ownsLocation)

internal fun ordinaryMapInteraction(trip: TripState): Boolean = !(trip.synthetic && trip.ownsLocation)

internal enum class LocationCameraAction { HOLD, INITIALIZE, FOLLOW }

internal class MapCameraPolicy(private val followChanged: (Boolean) -> Unit = {}) {
    private var positioned = false
    private var following = false
    private var frame: Any? = null

    fun acceptFrame(target: Any?, activeTrip: Boolean): Boolean {
        if (target == frame) return false
        frame = target
        if (activeTrip || target == null) return false
        browse()
        return true
    }

    fun browse() {
        positioned = true
        following = false
        followChanged(false)
    }

    fun recenter(point: GeoPoint?): Boolean {
        if (point == null) return false
        positioned = true
        following = true
        followChanged(true)
        return true
    }

    fun location(point: GeoPoint?, keepInView: Boolean): LocationCameraAction {
        if (point == null) return LocationCameraAction.HOLD
        if (!positioned) {
            positioned = true
            return LocationCameraAction.INITIALIZE
        }
        return if (following || keepInView) LocationCameraAction.FOLLOW else LocationCameraAction.HOLD
    }
}
