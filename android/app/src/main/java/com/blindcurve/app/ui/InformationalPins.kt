package com.blindcurve.app.ui

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.blindcurve.app.domain.GeoPoint
import com.blindcurve.app.remote.AccountLease
import com.blindcurve.app.remote.AccountSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

private const val PIN_REFRESH_MS = 15_000L
private const val PIN_FETCH_INTERVAL_MS = 10_000L
internal const val INFORMATIONAL_FEED_PATH = "/informational-pins"
internal const val ADMIN_PINS_PATH = "/admin/informational-pins"
internal const val ADMIN_PIN_PAGE = 20

internal data class InformationalMarker(val pin: ContextPin, val deadline: Long)

internal fun independentPoint(latitude: String, longitude: String): GeoPoint? {
    val lat = latitude.trim().toDoubleOrNull() ?: return null
    val lng = longitude.trim().toDoubleOrNull() ?: return null
    return if (lat in -90.0..90.0 && lng in -180.0..180.0) GeoPoint(lat, lng) else null
}

internal enum class InformationalCategory(val label: String) {
    SHARP_BEND("Sharp bend"), HAIRPIN("Hairpin"), BLIND_TURN("Reported blind turn"),
    LANDSLIDE("Landslide"), FALLEN_ROCK("Fallen rock"), POTHOLE("Pothole"),
    ROAD_DAMAGE("Road damage"), OBSTRUCTION("Obstruction"), POOR_VISIBILITY("Poor visibility"),
}

internal fun decodeInformationalMarkers(body: String, requestTime: Long): List<InformationalMarker> {
    val rows = JSONArray(body)
    require(rows.length() <= 60)
    return List(rows.length()) { i ->
        val row = rows.getJSONObject(i)
        val point = requireNotNull(independentPoint(row.getDouble("latitude").toString(), row.getDouble("longitude").toString()))
        val category = InformationalCategory.valueOf(row.getString("category"))
        val seconds = row.getLong("remainingSeconds")
        require(seconds in 0..2_592_000)
        InformationalMarker(
            ContextPin(point, PinKind.INFORMATIONAL,
                when {
                    row.optBoolean("unverifiedDemo") -> "${category.label} · Unverified community report"
                    row.optBoolean("communityReported") -> "${category.label} · Community report"
                    else -> category.label
                },
                row.getString("description")),
            requestTime + minOf(PIN_REFRESH_MS, seconds * 1000),
        )
    }
}

@Composable
internal fun informationalPins(
    account: AccountSession, lease: AccountLease?, available: Boolean, now: Long,
): List<ContextPin> {
    var rows by remember(lease, available) { mutableStateOf(emptyList<InformationalMarker>()) }
    LaunchedEffect(lease, available) {
        if (lease == null || !available) return@LaunchedEffect
        while (account.isCurrent(lease)) {
            val started = SystemClock.elapsedRealtime()
            rows = try {
                val response = account.authorizedRead(lease, INFORMATIONAL_FEED_PATH)
                if (response.status == 200) decodeInformationalMarkers(response.body, started) else emptyList()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            delay((started + PIN_FETCH_INTERVAL_MS - SystemClock.elapsedRealtime()).coerceAtLeast(1_000))
        }
    }
    return if (lease != null && available && account.isCurrent(lease)) {
        rows.filter { now < it.deadline }.map { it.pin }
    } else emptyList()
}

internal data class InformationalDraft(
    val latitude: String = "",
    val longitude: String = "",
    val category: InformationalCategory = InformationalCategory.SHARP_BEND,
    val description: String = "",
    val source: String = "",
    val evidence: String = "",
    val expiry: String = "",
) {
    fun body(point: GeoPoint, expiryValue: String?, independent: Boolean) = JSONObject()
        .put("latitude", point.latitude).put("longitude", point.longitude).put("category", category.name)
        .put("description", description.trim()).put("source", source.trim()).put("evidence", evidence.trim())
        .put("validUntil", expiryValue ?: JSONObject.NULL).put("independentSource", independent)
}

internal data class AdminPin(
    val id: String, val revision: Int, val state: String, val draft: InformationalDraft,
    val reportId: String? = null, val demoReportId: String? = null, val createdAt: String = "",
) {
    val linkedReport: String? get() = reportId ?: demoReportId
    val position: GeoPoint get() = requireNotNull(independentPoint(draft.latitude, draft.longitude))
    fun status(now: java.time.Instant): HazardDisplayStatus = when (state) {
        "PUBLISHED" -> if (java.time.Instant.parse(draft.expiry).isAfter(now)) HazardDisplayStatus.PUBLISHED
            else HazardDisplayStatus.EXPIRED
        "WITHDRAWN" -> HazardDisplayStatus.WITHDRAWN
        else -> HazardDisplayStatus.DRAFT
    }
    companion object {
        fun decode(row: JSONObject): AdminPin = AdminPin(
            java.util.UUID.fromString(row.getString("id")).toString(), row.getInt("revision"), row.getString("state"),
            InformationalDraft(
                row.getDouble("latitude").toString(), row.getDouble("longitude").toString(),
                InformationalCategory.valueOf(row.getString("category")), row.getString("description"),
                row.getString("source"), row.getString("evidence"),
                if (row.isNull("validUntil")) "" else row.getString("validUntil"),
            ),
            row.optionalUuid("reportId"), row.optionalUuid("demoReportId"), row.optString("createdAt"),
        ).also { pin ->
            require(pin.state in setOf("DRAFT", "PUBLISHED", "WITHDRAWN"))
            pin.position
            if (pin.state == "PUBLISHED") java.time.Instant.parse(pin.draft.expiry)
        }

        private fun JSONObject.optionalUuid(name: String): String? =
            if (isNull(name)) null else java.util.UUID.fromString(getString(name)).toString()
    }
}
