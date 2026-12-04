package com.blindcurve.app.ui

import java.math.BigDecimal
import com.blindcurve.app.domain.GeoPoint
import com.blindcurve.app.domain.GpsDiagnostics
import com.blindcurve.app.domain.GpsStatus
import com.blindcurve.app.domain.LocationAccess
import com.blindcurve.app.domain.TripState

internal enum class CurveCoordinateSource { INDEPENDENT, GOOGLE_MAP, GOOGLE_PREVIEW, DEVICE_GPS }

internal const val GOOGLE_PIN_SOURCE = "google-maps-pin"
private const val GOOGLE_PREVIEW_SUFFIX = " [Google Maps preview]"
private const val MAX_COORDINATE_INPUT = 128
private val pairSeparator = Regex("""\s*[,;]\s*|\s+""")

internal data class CurveCoordinates(
    val input: String = "",
    val source: CurveCoordinateSource = CurveCoordinateSource.INDEPENDENT,
) {
    val googleDerived: Boolean
        get() = source == CurveCoordinateSource.GOOGLE_MAP || source == CurveCoordinateSource.GOOGLE_PREVIEW

    val point: GeoPoint?
        get() {
            if (input.length > MAX_COORDINATE_INPUT) return null
            val values = input.trim().removeSuffix(GOOGLE_PREVIEW_SUFFIX).split(pairSeparator)
            if (values.size != 2) return null
            val lat = values[0].toDoubleOrNull()?.takeIf { it in -90.0..90.0 } ?: return null
            val lng = values[1].toDoubleOrNull()?.takeIf { it in -180.0..180.0 } ?: return null
            return GeoPoint(lat, lng)
        }

    fun clipboardText(): String? = point?.let(::format)

    fun saveReference(independentReference: String, deviceGpsReference: String): String? {
        if (point == null || googleDerived) return null
        val reference = if (source == CurveCoordinateSource.DEVICE_GPS) deviceGpsReference else independentReference
        return reference.trim().takeIf { it.isNotEmpty() }
    }

    fun canSaveMapPin(providerAuthorized: Boolean): Boolean =
        providerAuthorized && source == CurveCoordinateSource.GOOGLE_MAP && point != null

    fun edit(text: String): CurveCoordinates {
        if (text == input) return this
        val next = copy(input = text.take(MAX_COORDINATE_INPUT + 1))
        return when {
            googleDerived || text.trimEnd().endsWith(GOOGLE_PREVIEW_SUFFIX) ->
                next.copy(source = CurveCoordinateSource.GOOGLE_PREVIEW)
            source == CurveCoordinateSource.DEVICE_GPS && next.point != point ->
                next.copy(source = CurveCoordinateSource.INDEPENDENT)
            else -> next
        }
    }

    companion object {
        fun from(point: GeoPoint, source: CurveCoordinateSource) = CurveCoordinates(format(point), source)

        private fun format(point: GeoPoint) =
            "${BigDecimal.valueOf(point.latitude).toPlainString()}, ${BigDecimal.valueOf(point.longitude).toPlainString()}"
    }
}

internal fun curveGpsPoint(
    access: LocationAccess,
    diagnostics: GpsDiagnostics,
    trip: TripState,
    nowNanos: Long,
): GeoPoint? {
    if (access != LocationAccess.PRECISE || (trip.synthetic && trip.ownsLocation)) return null
    val location = mapLocation(access, diagnostics, trip, nowNanos)
    val fix = location.fix ?: return null
    val accuracy = location.accuracyMeters ?: return null
    return fix.position.takeIf { location.status == GpsStatus.AVAILABLE && fix.isMock == false && accuracy <= 50f }
}
