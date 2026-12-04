package com.blindcurve.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.blindcurve.app.BuildConfig
import com.blindcurve.app.domain.GeoPoint
import com.blindcurve.app.domain.InternetStatus
import com.blindcurve.app.remote.AccountException
import com.blindcurve.app.remote.AccountLease
import com.blindcurve.app.remote.AccountSession
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.maps.model.CameraPosition
import com.google.maps.android.compose.CameraPositionState
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapUiSettings
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val MARKS_PATH = "/blind-curve-marks"

@Composable
internal fun blindCurvePins(account: AccountSession, lease: AccountLease?, show: Boolean): List<ContextPin> {
    if (lease == null || !show) return emptyList()
    var pins by remember(lease) { mutableStateOf(emptyList<ContextPin>()) }
    LaunchedEffect(lease) {
        try {
            val response = account.authorizedRead(lease, MARKS_PATH)
            if (response.status != 200 || !account.isCurrent(lease)) return@LaunchedEffect
            val rows = JSONArray(response.body)
            if (rows.length() <= 100) pins = (0 until rows.length()).mapNotNull { index ->
                val row = rows.getJSONObject(index)
                val latitude = row.getDouble("latitude")
                val longitude = row.getDouble("longitude")
                if (latitude in -90.0..90.0 && longitude in -180.0..180.0) {
                    ContextPin(GeoPoint(latitude, longitude), PinKind.BLIND_CURVE)
                } else null
            }
        } catch (_: IOException) {
            // The map and route preview remain available when the optional community layer fails.
        } catch (_: JSONException) {
            // Ignore a malformed feed.
        }
    }
    return pins
}

@Composable
internal fun MarkBlindCurveScreen(
    account: AccountSession,
    lease: AccountLease,
    internet: InternetStatus,
    enabled: Boolean,
    initialCamera: CameraPosition,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val camera = remember { CameraPositionState(initialCamera) }
    val sdkAvailable = remember(context) {
        BuildConfig.BC_MAPS_CONFIGURED &&
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
    }
    var mapRequested by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<AdminMapPreview?>(null) }
    var latitude by remember { mutableStateOf("") }
    var longitude by remember { mutableStateOf("") }
    var reference by remember { mutableStateOf("") }
    var confirmed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    val lat = latitude.trim().toDoubleOrNull()?.takeIf { it in -90.0..90.0 }
    val lng = longitude.trim().toDoubleOrNull()?.takeIf { it in -180.0..180.0 }
    val online = internet == InternetStatus.ONLINE

    Column(
        modifier = Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Add a community marker while safely parked or as a passenger.")
        if (mapRequested && online && sdkAvailable) {
            Text("Tap the map to place or move a temporary pin.")
            GoogleMap(
                modifier = Modifier.fillMaxWidth().height(250.dp),
                contentDescription = "Blind curve pin placement map",
                cameraPositionState = camera,
                uiSettings = MapUiSettings(mapToolbarEnabled = false, zoomControlsEnabled = true),
                onMapClick = { location ->
                    if (enabled) {
                        val point = GeoPoint(location.latitude, location.longitude)
                        preview = preview?.reposition(point) ?: AdminMapPreview(point)
                    }
                },
            ) { TemporaryMapPin(preview) }
            preview?.point?.let { point ->
                Text("Map preview Â· ${point.latitude.display(6)}, ${point.longitude.display(6)}")
            }
        } else if (online && sdkAvailable) {
            Text("Google receives the map area you view.")
            OutlinedButton(enabled = enabled, onClick = { mapRequested = true }) { Text("Open map preview") }
        }

        Text("Coordinates to share", style = MaterialTheme.typography.titleMedium)
        Text("Enter coordinates from an independent survey or permitted dataset. Map selections stay temporary.")
        OutlinedTextField(latitude, { latitude = it.take(32); confirmed = false; result = "" },
            enabled = enabled && !busy, singleLine = true, label = { Text("Latitude") })
        OutlinedTextField(longitude, { longitude = it.take(32); confirmed = false; result = "" },
            enabled = enabled && !busy, singleLine = true, label = { Text("Longitude") })
        OutlinedTextField(reference, { reference = it.take(250); confirmed = false; result = "" },
            enabled = enabled && !busy, label = { Text("Independent source reference") })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = confirmed, onCheckedChange = { confirmed = it }, enabled = enabled && !busy)
            Text("I can share these independently sourced coordinates with signed-in prototype users.")
        }
        Button(
            enabled = enabled && online && confirmed && !busy && lat != null && lng != null && reference.isNotBlank(),
            onClick = {
                if (busy || !enabled || !account.isCurrent(lease)) return@Button
                val body = JSONObject().put("latitude", lat).put("longitude", lng)
                    .put("sourceReference", reference.trim()).put("independentSource", true).toString()
                busy = true
                result = ""
                scope.launch {
                    try {
                        val response = account.authorized(lease, MARKS_PATH, body)
                        currentCoroutineContext().ensureActive()
                        if (!account.isCurrent(lease)) return@launch
                        result = when (response.status) {
                            201 -> "Blind curve saved."
                            200 -> "This blind curve is already marked."
                            400 -> "Check the coordinates and independent source reference."
                            404 -> "Curve marking is unavailable on this backend."
                            429 -> "Too many requests. Try again shortly."
                            else -> "Could not save the marker. Try again."
                        }
                        if (response.status == 200 || response.status == 201) confirmed = false
                    } catch (error: AccountException) {
                        result = error.message ?: "Sign in again to save a marker."
                    } catch (_: IOException) {
                        result = "Save could not be confirmed. You can retry with the same coordinates."
                    } finally {
                        busy = false
                    }
                }
            },
        ) { Text(if (busy) "Saving" else "Confirm blind curve") }
        if (!online) Text("Connect to save a marker.")
        if (result.isNotEmpty()) Text(result)
    }
}
