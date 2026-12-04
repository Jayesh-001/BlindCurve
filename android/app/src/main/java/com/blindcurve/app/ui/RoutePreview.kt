package com.blindcurve.app.ui

import com.blindcurve.app.domain.GeoPoint
import com.blindcurve.app.remote.AccountLease
import com.blindcurve.app.remote.AccountException
import com.blindcurve.app.remote.AccountSession
import com.blindcurve.app.remote.AccountState
import com.blindcurve.app.remote.BackendResponse
import com.blindcurve.app.remote.BackendTransportException
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

internal data class Destination(val title: String, val location: GeoPoint)
internal data class RouteOption(val points: List<GeoPoint>, val meters: Int, val seconds: Long)

internal fun decodePolyline(encoded: String): List<GeoPoint> {
    require(encoded.length in 4..48_000)
    var cursor = 0
    fun delta(): Long {
        var value = 0L
        for (shift in 0..30 step 5) {
            require(cursor < encoded.length)
            val part = encoded[cursor++].code - 63
            require(part in 0..63)
            value = value or ((part and 31).toLong() shl shift)
            if (part < 32) return (value shr 1) xor -(value and 1)
        }
        throw IllegalArgumentException("Invalid polyline")
    }
    var lat = 0L
    var lon = 0L
    return buildList {
        while (cursor < encoded.length) {
            lat += delta()
            lon += delta()
            require(lat in -9_000_000L..9_000_000L && lon in -18_000_000L..18_000_000L)
            add(GeoPoint(lat / 100_000.0, lon / 100_000.0))
        }
        require(size >= 2)
    }
}

internal suspend fun requestRoute(
    account: AccountSession, lease: AccountLease, origin: GeoPoint, destination: GeoPoint,
): List<RouteOption> {
    fun point(value: GeoPoint) = JSONObject().put("latitude", value.latitude).put("longitude", value.longitude)
    val body = JSONObject().put("origin", point(origin)).put("destination", point(destination)).toString()
    val response = account.authorized(lease, "/routes/preview", body)
    routeResponseProblem(response)?.let { throw RouteProblem(it) }
    val options = JSONObject(response.body).getJSONArray("routes")
    require(options.length() <= 3)
    return List(options.length()) { index ->
        val item = options.getJSONObject(index)
        RouteOption(
            decodePolyline(item.getString("encodedPolyline")),
            item.getInt("distanceMeters").also { require(it >= 0) },
            item.getLong("durationSeconds").also { require(it >= 0) },
        )
    }
}

internal class RouteProblem(message: String) : Exception(message)

internal fun routeResponseProblem(response: BackendResponse): String? {
    if (response.status == 200) return null
    val code = runCatching { JSONObject(response.body).optString("code") }.getOrDefault("")
    return when (response.status) {
        401 -> "Your session expired. Sign in again to calculate a route."
        403 -> if (code == "ACCOUNT_AUTHORIZATION_DENIED") {
            "The backend denied access to route preview."
        } else {
            "The backend refused route preview. Check that the updated backend is running."
        }
        429 -> if (code == "ROUTES_PROVIDER_QUOTA") {
            "Google Routes quota reached. Try again later."
        } else {
            "Route request limit reached. Try again later."
        }
        502 -> if (code == "ROUTES_PROVIDER_CREDENTIAL_REJECTED") {
            "Google Routes rejected the server credential. Check the backend's Routes setup."
        } else {
            "Google Routes is unavailable."
        }
        503 -> if (code == "ROUTES_NOT_CONFIGURED") "Routes is not configured on the backend."
            else "Route preview is unavailable."
        504 -> "Route provider timed out."
        else -> "Route could not be calculated."
    }
}

internal fun routeMessage(error: Exception): String = when (error) {
    is CancellationException -> throw error
    is BackendTransportException -> "Could not reach the Phadi Maps backend. Check your connection."
    is AccountException -> when (error.status) {
        401 -> "Your session expired. Sign in again to calculate a route."
        429 -> "Account refresh limit reached. Try again later."
        else -> "Could not verify your account for route preview."
    }
    is RouteProblem -> error.message.orEmpty()
    else -> "Route preview is unavailable."
}

internal fun routeBlockReason(
    account: AccountState, online: Boolean, resumed: Boolean, permission: Boolean,
    hasFix: Boolean, pending: Boolean, cooldown: Boolean,
): String? = when {
    !online -> "Route preview requires an internet connection."
    account.loading -> "Restoring your account session."
    account.expired -> "Your session expired. Sign in again to calculate a route."
    account.profile == null -> "Sign in to calculate a route."
    !resumed -> "Return to Home to calculate a route."
    !permission -> "Allow location access to calculate from your location."
    !hasFix -> "Enable location display and wait for a fresh fix."
    pending -> "Calculating route."
    cooldown -> "Wait before requesting another route."
    else -> null
}
