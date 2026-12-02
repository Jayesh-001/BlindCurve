package com.blindcurve.app.domain

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

internal class TripDistance {
    private var previous: LocationFix? = null
    var meters: Double = 0.0
        private set

    fun observe(fix: LocationFix?) {
        val last = previous
        val accuracyMeters = fix?.horizontalAccuracyMeters
        if (fix == null || fix.isMock == true || accuracyMeters == null || accuracyMeters !in 0f..25f ||
            fix.position.latitude !in -90.0..90.0 || fix.position.longitude !in -180.0..180.0
        ) {
            previous = null
            return
        }
        if (last != null && fix.acquiredElapsedRealtimeNanos <= last.acquiredElapsedRealtimeNanos) return
        previous = fix
        if (last == null) return
        val seconds = (fix.acquiredElapsedRealtimeNanos - last.acquiredElapsedRealtimeNanos) / 1_000_000_000.0
        if (seconds > 3 || !moving(last) || !moving(fix)) return
        val delta = displacement(last.position, fix.position)
        val accuracy = minOf(checkNotNull(last.horizontalAccuracyMeters), accuracyMeters)
        val measuredSpeed = maxOf(checkNotNull(last.speedKilometersPerHour), checkNotNull(fix.speedKilometersPerHour)) / 3.6
        if (delta > 60 * seconds || delta > (measuredSpeed + 8) * seconds + 5) {
            previous = null
            return
        }
        if (delta > max(3.0, accuracy * 0.5)) meters += delta
    }

    private fun moving(fix: LocationFix): Boolean {
        val speed = fix.speedKilometersPerHour?.div(3.6) ?: return false
        val uncertainty = fix.speedAccuracyMetersPerSecond?.takeIf { it.isFinite() && it >= 0 } ?: 0f
        return speed >= 1.5 && speed - uncertainty >= 1.0
    }

    private fun displacement(from: GeoPoint, to: GeoPoint): Double {
        val lat1 = Math.toRadians(from.latitude)
        val lat2 = Math.toRadians(to.latitude)
        val latDelta = (lat2 - lat1) / 2
        val lonDelta = Math.toRadians(to.longitude - from.longitude) / 2
        val haversine = sin(latDelta) * sin(latDelta) + cos(lat1) * cos(lat2) * sin(lonDelta) * sin(lonDelta)
        return 12_742_000 * asin(sqrt(haversine.coerceIn(0.0, 1.0)))
    }
}
