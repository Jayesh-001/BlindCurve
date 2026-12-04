package com.blindcurve.app.ui

import android.location.Location
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.blindcurve.app.domain.GeoPoint
import com.blindcurve.app.remote.AccountLease
import com.blindcurve.app.remote.AccountSession
import com.blindcurve.app.remote.BLIND_CURVE_MARKS_PATH
import com.blindcurve.app.remote.BlindCurveCache
import com.blindcurve.app.remote.BlindCurveMark
import com.blindcurve.app.remote.BlindCurveSnapshot
import com.blindcurve.app.remote.decodeBlindCurveMarks
import java.io.IOException

internal const val BLIND_CURVE_ZONE_METERS = 75.0
internal const val NEARBY_CURVE_METERS = 1000f

internal data class BlindCurveLayer(val marks: List<BlindCurveMark>, val cached: Boolean)

@Composable
internal fun blindCurveLayer(
    account: AccountSession,
    lease: AccountLease?,
    permit: String?,
    shown: Boolean,
    refresh: Boolean,
    revision: Long,
    now: Long,
): BlindCurveLayer? {
    if (lease == null || permit == null || !shown) return null
    val context = LocalContext.current
    val cache = remember(context) { BlindCurveCache(context.applicationContext) }
    var snapshot by remember(lease, permit) { mutableStateOf<BlindCurveSnapshot?>(null) }
    var fromCache by remember(lease, permit) { mutableStateOf(true) }
    LaunchedEffect(lease, permit, refresh, revision) {
        if (snapshot == null) snapshot = cache.read(permit)
        if (!refresh || !account.isCurrent(lease)) return@LaunchedEffect
        try {
            val response = account.authorizedRead(lease, BLIND_CURVE_MARKS_PATH)
            if (!account.isCurrent(lease)) return@LaunchedEffect
            if (response.status == 403 || response.status == 404) {
                snapshot = null
                cache.save(permit, BlindCurveSnapshot(0, emptyList()))
                return@LaunchedEffect
            }
            val marks = if (response.status == 200) decodeBlindCurveMarks(response.body) else null
            if (marks != null) {
                val fresh = BlindCurveSnapshot(System.currentTimeMillis(), marks)
                snapshot = fresh
                fromCache = false
                cache.save(permit, fresh)
            } else fromCache = true
        } catch (_: IOException) {
            fromCache = true
        }
    }
    return snapshot?.takeIf { account.isCurrent(lease) && it.usableAt(now) }?.let {
        BlindCurveLayer(it.marks, fromCache || !refresh)
    }
}

internal fun nearbyBlindCurves(marks: List<BlindCurveMark>, origin: GeoPoint): Int {
    val result = FloatArray(1)
    return marks.count { mark ->
        Location.distanceBetween(origin.latitude, origin.longitude, mark.point.latitude, mark.point.longitude, result)
        result[0] <= NEARBY_CURVE_METERS
    }
}
