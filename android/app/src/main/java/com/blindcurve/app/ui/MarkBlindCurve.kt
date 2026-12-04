package com.blindcurve.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.blindcurve.app.BuildConfig
import com.blindcurve.app.R
import com.blindcurve.app.domain.GeoPoint
import com.blindcurve.app.domain.GpsDiagnostics
import com.blindcurve.app.domain.LocationAccess
import com.blindcurve.app.domain.TripState
import com.blindcurve.app.remote.AccountException
import com.blindcurve.app.remote.AccountLease
import com.blindcurve.app.remote.AccountSession
import com.blindcurve.app.remote.BLIND_CURVE_MARKS_PATH
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

@Stable
internal class CurveMarkDraft {
    var coordinates by mutableStateOf(CurveCoordinates())
        private set
    var busy by mutableStateOf(false)
    var revealPoint by mutableStateOf<GeoPoint?>(null)
        private set

    fun select(point: GeoPoint) {
        if (busy) return
        coordinates = CurveCoordinates.from(point, CurveCoordinateSource.GOOGLE_MAP)
        revealPoint = null
    }

    fun replace(next: CurveCoordinates) {
        coordinates = next
        revealPoint = next.point
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MarkBlindCurveControls(
    draft: CurveMarkDraft,
    account: AccountSession,
    lease: AccountLease,
    online: Boolean,
    enabled: Boolean,
    access: LocationAccess,
    gps: GpsDiagnostics,
    trip: TripState,
    enableLocation: () -> Unit,
    requestLocation: () -> Unit,
    openPermissionSettings: () -> Unit,
    onCancel: () -> Unit,
    onSaved: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = remember(context) { context.getSystemService(ClipboardManager::class.java) }
    val focusManager = LocalFocusManager.current
    val coordinates = draft.coordinates
    var reference by remember(coordinates.source) { mutableStateOf("") }
    var confirming by remember(coordinates) { mutableStateOf(false) }
    var result by remember(coordinates) { mutableStateOf("") }
    var gpsRequested by remember { mutableStateOf(false) }
    val currentGps by rememberUpdatedState(gps)
    val currentTrip by rememberUpdatedState(trip)
    val point = coordinates.point
    val mapSource = coordinates.googleDerived
    val canSaveMap = coordinates.canSaveMapPin(BuildConfig.BC_GOOGLE_MAP_PIN_PERSISTENCE)
    val gpsSource = coordinates.source == CurveCoordinateSource.DEVICE_GPS
    val gpsReference = stringResource(R.string.mark_curve_gps_reference)
    val gpsUnavailable = stringResource(R.string.mark_curve_gps_unavailable)
    val precisePermission = stringResource(R.string.mark_curve_gps_permission)
    val sourceReference = coordinates.saveReference(reference, gpsReference)
    val canSave = enabled && online && !draft.busy && !gpsRequested && (sourceReference != null || canSaveMap)

    fun updateCoordinates(next: CurveCoordinates) {
        draft.replace(next)
        gpsRequested = false
    }

    LaunchedEffect(gpsRequested, enabled) {
        if (!enabled) {
            confirming = false
            gpsRequested = false
            return@LaunchedEffect
        }
        if (!gpsRequested) return@LaunchedEffect
        val selected = withTimeoutOrNull(12_000L) {
            snapshotFlow {
                curveGpsPoint(access, currentGps, currentTrip, SystemClock.elapsedRealtimeNanos())
            }.filterNotNull().first()
        }
        if (draft.coordinates != coordinates) {
            gpsRequested = false
            return@LaunchedEffect
        }
        if (selected == null) {
            gpsRequested = false
            result = gpsUnavailable
        } else {
            updateCoordinates(CurveCoordinates.from(selected, CurveCoordinateSource.DEVICE_GPS))
        }
    }

    LaunchedEffect(coordinates) { gpsRequested = false }

    Text("Tap the map to place or move the pin.", style = MaterialTheme.typography.bodySmall)
    OutlinedTextField(
        value = coordinates.input,
        onValueChange = { updateCoordinates(coordinates.edit(it)) },
        enabled = enabled && !draft.busy,
        modifier = Modifier.fillMaxWidth().keepFocusedFieldVisible(),
        minLines = 1,
        maxLines = 2,
        label = { Text("Latitude and longitude") },
        placeholder = { Text("30.1234, 78.5678") },
        isError = coordinates.input.isNotBlank() && point == null,
        supportingText = {
            Text(if (coordinates.input.isNotBlank() && point == null) "Enter a valid latitude and longitude."
                else "Paste latitude first, then longitude.")
        },
    )
    if (point != null && !mapSource && !gpsSource) {
        OutlinedTextField(reference, {
            reference = it.take(250)
            result = ""
        }, enabled = enabled && !draft.busy, modifier = Modifier.fillMaxWidth().keepFocusedFieldVisible(),
            singleLine = true, label = { Text("Independent source reference") })
    }

    if (mapSource && !canSaveMap) Text(
        "Map taps are preview-only. Use GPS to save a mark.",
        style = MaterialTheme.typography.bodySmall,
    )
    if (!online) Text("Connect to save a marker.", style = MaterialTheme.typography.bodySmall)
    if (gpsRequested) Text(stringResource(R.string.mark_curve_gps_wait))
    if (result.isNotEmpty()) Text(result)

    if (confirming) Text(
        when {
            canSaveMap -> "Share this Google Maps pin with signed-in users?"
            gpsSource -> "Share this GPS point with signed-in users?"
            else -> "Confirm the coordinates came from the independent source entered. Share with signed-in users?"
        },
        style = MaterialTheme.typography.bodySmall,
    )

    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(enabled = !draft.busy, onClick = {
            if (confirming) confirming = false else onCancel()
        }) { Text("Cancel") }
        if (!confirming && !draft.busy) {
            TextButton(enabled = enabled && !gpsRequested, onClick = {
                when (access) {
                    LocationAccess.PRECISE -> {
                        enableLocation()
                        result = ""
                        gpsRequested = true
                    }
                    LocationAccess.BLOCKED -> openPermissionSettings()
                    else -> {
                        result = precisePermission
                        requestLocation()
                    }
                }
            }) { Text(stringResource(R.string.mark_curve_use_gps)) }
            if (point != null) TextButton(enabled = enabled, onClick = {
                val text = coordinates.clipboardText() ?: return@TextButton
                clipboard?.setPrimaryClip(ClipData.newPlainText("Blind curve coordinates", text))
            }) { Text("Copy coordinates") }
            if (mapSource) TextButton(enabled = enabled, onClick = {
                updateCoordinates(CurveCoordinates())
            }) { Text(stringResource(R.string.mark_curve_independent_entry)) }
        }
        if ((!mapSource || canSaveMap) && point != null) {
            Button(enabled = canSave, onClick = {
                if (!confirming) {
                    focusManager.clearFocus()
                    confirming = true
                    return@Button
                }
                if (draft.busy || !canSave || !account.isCurrent(lease)) return@Button
                val accepted = coordinates.point ?: return@Button
                val body = JSONObject().put("latitude", accepted.latitude).put("longitude", accepted.longitude)
                if (canSaveMap) {
                    body.put("coordinateSource", GOOGLE_PIN_SOURCE).put("independentSource", false)
                } else {
                    body.put("sourceReference", sourceReference ?: return@Button).put("independentSource", true)
                }
                confirming = false
                draft.busy = true
                result = ""
                scope.launch {
                    try {
                        val response = account.authorized(lease, BLIND_CURVE_MARKS_PATH, body.toString())
                        currentCoroutineContext().ensureActive()
                        if (!account.isCurrent(lease)) return@launch
                        when (response.status) {
                            201 -> onSaved("Blind curve saved.")
                            200 -> onSaved("This blind curve is already marked.")
                            400 -> result = "Check the coordinates and independent source."
                            403 -> result = "This server does not allow saving Google Maps pins."
                            404 -> result = "Curve marking is unavailable on this backend."
                            429 -> result = "Too many requests. Try again shortly."
                            else -> result = "Could not save the marker. Try again."
                        }
                    } catch (error: AccountException) {
                        result = error.message ?: "Sign in again to save a marker."
                    } catch (_: IOException) {
                        result = "Save could not be confirmed. You can retry with the same coordinates."
                    } finally {
                        draft.busy = false
                    }
                }
            }) {
                Text(if (draft.busy) "Saving" else if (confirming) "Save and share" else "Save blind curve")
            }
        }
    }
}
