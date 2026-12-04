package com.blindcurve.app.ui

import com.blindcurve.app.domain.GeoPoint
import com.blindcurve.app.domain.bend.HazardSource
import com.blindcurve.app.remote.AdmittedRegion
import com.blindcurve.app.remote.LocalReport
import org.json.JSONObject

internal enum class PinKind(val title: String) {
    BLIND_CURVE("Blind curve (community marker)"),
    PUBLISHED("Published verified hazard · informational"),
    OWN_REPORT("Your report · unverified"),
    INFORMATIONAL("Informational hazard"),
}

internal data class ContextPin(
    val position: GeoPoint, val kind: PinKind, val label: String? = null, val detail: String? = null,
) {
    val title: String get() = label?.let { "${kind.title}: $it" } ?: kind.title
}

internal fun publishedPins(region: AdmittedRegion?, owner: String?, permit: String?, nowNanos: Long): List<ContextPin> {
    val usable = region?.takeIf {
        it.owner == owner && it.permit == permit && nowNanos < it.deadlineNanos
    } ?: return emptyList()
    val bundle = usable.snapshot.bundle?.takeIf { it.source == HazardSource.VERIFIED_REMOTE } ?: return emptyList()
    return bundle.turns.mapNotNull { turn ->
        val road = bundle.roads.firstOrNull { it.key == turn.key.road } ?: return@mapNotNull null
        ContextPin(road.geographicAt((turn.zone.lo + turn.zone.hi) / 2), PinKind.PUBLISHED)
    }
}

internal fun ownReportPins(rows: List<LocalReport>, nowMillis: Long): List<ContextPin> =
    rows.asSequence().filter {
        nowMillis - it.observedAtMillis in 0 until 86_400_000L &&
            it.moderation != "REJECTED" && it.moderation != "WITHDRAWN"
    }.mapNotNull { row ->
        runCatching {
            val body = JSONObject(requireNotNull(row.body))
            val latitude = body.getDouble("latitude")
            val longitude = body.getDouble("longitude")
            require(latitude in -90.0..90.0 && longitude in -180.0..180.0)
            ContextPin(GeoPoint(latitude, longitude), PinKind.OWN_REPORT)
        }.getOrNull()
    }.take(20).toList()


