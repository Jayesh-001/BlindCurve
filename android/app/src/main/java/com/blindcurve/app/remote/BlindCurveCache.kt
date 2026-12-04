package com.blindcurve.app.remote

import android.content.Context
import com.blindcurve.app.domain.GeoPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal const val BLIND_CURVE_MARKS_PATH = "/blind-curve-marks"
internal const val BLIND_CURVE_CACHE_MILLIS = 24 * 60 * 60 * 1000L

internal data class BlindCurveMark(val id: String, val point: GeoPoint)

internal data class BlindCurveSnapshot(val savedAt: Long, val marks: List<BlindCurveMark>) {
    fun usableAt(now: Long) = savedAt > 0 && now >= savedAt && now - savedAt < BLIND_CURVE_CACHE_MILLIS
}

internal fun decodeBlindCurveMarks(body: String): List<BlindCurveMark>? = try {
    parseBlindCurveMarks(JSONArray(body))
} catch (_: JSONException) {
    null
}

private fun parseBlindCurveMarks(rows: JSONArray): List<BlindCurveMark>? {
    if (rows.length() > 100) return null
    val ids = HashSet<String>()
    return List(rows.length()) { index ->
        val row = rows.getJSONObject(index)
        val id = row.get("id") as? String ?: return null
        val lat = (row.get("latitude") as? Number)?.toDouble() ?: return null
        val lng = (row.get("longitude") as? Number)?.toDouble() ?: return null
        if (!isUuid(id) || !ids.add(id) || lat !in -90.0..90.0 || lng !in -180.0..180.0) return null
        BlindCurveMark(id, GeoPoint(lat, lng))
    }
}

internal fun encodeBlindCurveSnapshot(permit: String, snapshot: BlindCurveSnapshot): String =
    JSONObject().put("permit", permit).put("savedAt", snapshot.savedAt)
        .put("marks", JSONArray().apply {
            for (mark in snapshot.marks) put(JSONObject().put("id", mark.id)
                .put("latitude", mark.point.latitude).put("longitude", mark.point.longitude))
        }).toString()

internal fun decodeBlindCurveSnapshot(
    body: String,
    permit: String,
    now: Long,
): BlindCurveSnapshot? = try {
    val data = JSONObject(body)
    if (data.optString("permit") != permit) null
    else parseBlindCurveMarks(data.getJSONArray("marks"))?.let {
        BlindCurveSnapshot(data.getLong("savedAt"), it).takeIf { snapshot -> snapshot.usableAt(now) }
    }
} catch (_: JSONException) {
    null
}

internal class BlindCurveCache(context: Context) {
    private val storage = context.getSharedPreferences("blind_curve_presentation", Context.MODE_PRIVATE)

    // The permit belongs to one signed-in session and comes from the backend-origin-bound account vault.
    suspend fun read(permit: String): BlindCurveSnapshot? = withContext(Dispatchers.IO) {
        storage.getString("snapshot", null)?.let {
            decodeBlindCurveSnapshot(it, permit, System.currentTimeMillis())
        }
    }

    suspend fun save(permit: String, snapshot: BlindCurveSnapshot) = withContext(Dispatchers.IO) {
        storage.edit().putString("snapshot", encodeBlindCurveSnapshot(permit, snapshot)).apply()
    }
}
