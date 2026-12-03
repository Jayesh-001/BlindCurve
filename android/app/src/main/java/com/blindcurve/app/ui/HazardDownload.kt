package com.blindcurve.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blindcurve.app.domain.GpsDiagnostics
import com.blindcurve.app.domain.GpsStatus
import com.blindcurve.app.domain.LocationAccess
import com.blindcurve.app.remote.AccountSession
import com.blindcurve.app.remote.AccountLease
import com.blindcurve.app.remote.HazardSync
import com.blindcurve.app.remote.HazardSyncStatus
import com.blindcurve.app.remote.RegionScope
import kotlin.math.round
import kotlinx.coroutines.launch

@Composable
internal fun HazardDownload(
    hazards: HazardSync,
    account: AccountSession,
    gps: GpsDiagnostics,
    access: LocationAccess,
    tripActive: Boolean,
    startCapture: () -> Unit,
    stopCapture: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val status by hazards.status.collectAsStateWithLifecycle()
    val cached by hazards.updates.collectAsStateWithLifecycle()
    val session by account.state.collectAsStateWithLifecycle()
    val ownCache = cached?.takeIf { it.permit == session.cachePermit }
    val displayedStatus = if (ownCache == null && status in setOf(HazardSyncStatus.CACHED, HazardSyncStatus.EMPTY)) {
        HazardSyncStatus.UNKNOWN
    } else status
    var capture by remember { mutableStateOf<Pair<AccountLease, Long>?>(null) }
    var checking by remember { mutableStateOf(false) }

    fun stop() {
        if (capture != null) stopCapture()
        capture = null
    }
    LifecycleResumeEffect(Unit) { onPauseOrDispose { stop() } }
    LaunchedEffect(tripActive, access, session.generation) {
        if (tripActive || access != LocationAccess.PRECISE || session.profile == null) stop()
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Offline hazards", style = MaterialTheme.typography.titleMedium)
        Text(displayedStatus.label)
        if (ownCache?.snapshot?.bundle != null && !ownCache.snapshot.includesVerifiedMatchingContext) {
            Text("Downloaded hazards need verified road-matching coverage before they can trigger live advisories.")
        }
        if (ownCache?.snapshot?.bundle != null && displayedStatus != HazardSyncStatus.CACHED &&
            hazards.eligible(SystemClock.elapsedRealtimeNanos()) != null
        ) Text("Previously verified hazards are still cached for the selected region.")
        when {
            session.profile == null -> Text("Sign in to download or update a region.")
            tripActive -> Text("Select a region while safely parked, before starting a trip.")
            access != LocationAccess.PRECISE -> Text("Grant precise location access to select a region.")
            capture == null -> {
                Text("Downloading shares a rounded location with the backend. The app reuses that location for regional updates.")
                Button(enabled = !checking, onClick = {
                    val lease = account.lease()
                    if (lease != null && lifecycle.currentState == Lifecycle.State.RESUMED) {
                        capture = lease to SystemClock.elapsedRealtimeNanos()
                        startCapture()
                    }
                }) { Text("I'm parked. Find my region") }
            }
            else -> {
                Text(if (gps.status == GpsStatus.AVAILABLE) "Current location available" else "Waiting for precise location")
                Button(enabled = gps.status == GpsStatus.AVAILABLE && !checking, onClick = {
                    val (lease, started) = capture ?: return@Button
                    val fix = gps.fix ?: return@Button
                    val now = SystemClock.elapsedRealtimeNanos()
                    val accuracy = fix.horizontalAccuracyMeters ?: return@Button
                    val speed = fix.speedMetersPerSecond
                    if (lifecycle.currentState != Lifecycle.State.RESUMED || !account.isCurrent(lease) ||
                        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED ||
                        fix.isMock != false || fix.acquiredElapsedRealtimeNanos !in started..now ||
                        now - fix.acquiredElapsedRealtimeNanos > 5_000_000_000 || accuracy !in 0.001f..50f ||
                        (speed != null && speed > 1f)
                    ) return@Button
                    val center = RegionScope(
                        round(fix.position.latitude * 1_000) / 1_000,
                        round(fix.position.longitude * 1_000) / 1_000,
                        5_000.0,
                    )
                    stop()
                    checking = true
                    scope.launch {
                        try { hazards.select(lease, center) } finally { checking = false }
                    }
                }) { Text("Download around this location") }
                OutlinedButton(onClick = { stop() }) { Text("Cancel") }
            }
        }
    }
}
