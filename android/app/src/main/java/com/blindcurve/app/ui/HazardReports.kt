package com.blindcurve.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blindcurve.app.domain.GpsDiagnostics
import com.blindcurve.app.domain.GpsStatus
import com.blindcurve.app.domain.LocationAccess
import com.blindcurve.app.domain.LocationFix
import com.blindcurve.app.domain.TripState
import com.blindcurve.app.remote.AccountLease
import com.blindcurve.app.remote.AccountSession
import com.blindcurve.app.remote.LocalReport
import com.blindcurve.app.remote.ReportRepository
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val MAX_REPORT_DESCRIPTION = 500
private const val MAX_REPORT_FIX_AGE_NANOS = 5_000_000_000L

private enum class ReportAttestation { PARKED, PASSENGER }

private data class ReportCapture(
    val attestation: ReportAttestation,
    val tripId: String?,
    val startedAtNanos: Long,
    val id: String,
) {
    fun matchesSource(trip: TripState): Boolean =
        if (tripId == null) !trip.ownsLocation else trip.tracking && !trip.synthetic && trip.id == tripId
}

internal fun reportHasLocationSource(trip: TripState): Boolean =
    !trip.ownsLocation || (!trip.synthetic && trip.tracking && trip.id != null)

internal fun reportLocationSource(diagnostics: GpsDiagnostics, trip: TripState): GpsDiagnostics =
    if (!trip.ownsLocation) diagnostics else if (reportHasLocationSource(trip)) trip.gps else GpsDiagnostics()

private data class ReportDraft(val fix: LocationFix, val description: String)

@Composable
internal fun HazardReports(
    reports: ReportRepository,
    account: AccountSession,
    gps: GpsDiagnostics,
    trip: TripState,
    locationAccess: LocationAccess,
    startCapture: () -> Unit,
    stopCapture: () -> Unit,
    openAccount: () -> Unit,
) {
    val accountState by account.state.collectAsStateWithLifecycle()
    // Derive the lease from the same account snapshot that makes the screen signed in.
    val lease = accountState.profile?.let { AccountLease(it.id, accountState.generation) }
    if (lease == null) {
        Column(
            modifier = Modifier.fillMaxSize().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                if (accountState.loading) "Restoring account"
                else "Sign in to report a blind turn or view your previous reports.",
            )
            if (!accountState.loading) {
                Button(onClick = openAccount) { Text("Open account") }
            }
        }
    } else {
        key(lease) {
            SignedInHazardReports(
                reports, account, lease, gps, trip, locationAccess, startCapture, stopCapture,
            )
        }
    }
}

@Composable
private fun SignedInHazardReports(
    reports: ReportRepository,
    account: AccountSession,
    lease: AccountLease,
    gps: GpsDiagnostics,
    trip: TripState,
    locationAccess: LocationAccess,
    startCapture: () -> Unit,
    stopCapture: () -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val stopDiagnostics by rememberUpdatedState(stopCapture)
    val latestGps by rememberUpdatedState(gps)
    val latestTrip by rememberUpdatedState(trip)
    val latestAccess by rememberUpdatedState(locationAccess)
    val history by remember(reports, lease) { reports.observe(lease) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    var resumed by remember(lifecycle) {
        mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    var capture by remember { mutableStateOf<ReportCapture?>(null) }
    var description by remember { mutableStateOf("") }
    var attemptedDraft by remember { mutableStateOf<ReportDraft?>(null) }
    var saving by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var captureMessage by remember { mutableStateOf<String?>(null) }
    var refreshMessage by remember { mutableStateOf<String?>(null) }

    fun refreshStatus(clientId: String? = null) {
        if (refreshing || !account.isCurrent(lease)) return
        refreshing = true
        refreshMessage = null
        scope.launch {
            try {
                if (clientId == null) reports.refresh(lease) else reports.refreshDetails(lease, clientId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                refreshMessage = "Could not refresh report status. Showing reports on this device."
            } finally {
                refreshing = false
            }
        }
    }

    fun closeCapture() {
        val previous = capture
        capture = null
        attemptedDraft = null
        if (previous != null && previous.tripId == null) stopDiagnostics()
    }

    fun hasCaptureAuthority(): Boolean =
        lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && account.isCurrent(lease) &&
            latestAccess == LocationAccess.PRECISE &&
            context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    fun currentReportSource(active: ReportCapture, nowNanos: Long): GpsDiagnostics? {
        val currentTrip = latestTrip
        val source = reportLocationSource(latestGps, currentTrip)
        return source.takeIf {
            capture === active && hasCaptureAuthority() && active.matchesSource(currentTrip) &&
                source.status != GpsStatus.PERMISSION_CHANGED && source.status != GpsStatus.DISABLED &&
                (active.attestation != ReportAttestation.PARKED || !source.fix.crediblyMoving(nowNanos))
        }
    }

    fun beginCapture(attestation: ReportAttestation) {
        if (capture != null || saving || !hasCaptureAuthority()) return
        val currentTrip = latestTrip
        if (!reportHasLocationSource(currentTrip)) {
            captureMessage = "Wait for live trip location or end the synthetic demonstration."
            return
        }
        if (attestation == ReportAttestation.PARKED &&
            (if (currentTrip.tracking) currentTrip.gps else latestGps).fix.crediblyMoving(SystemClock.elapsedRealtimeNanos())
        ) {
            captureMessage = "Movement detected. Report only when safely parked or as a passenger."
            return
        }
        val next = ReportCapture(
            attestation, currentTrip.id.takeIf { currentTrip.tracking },
            currentTrip.startedAtNanos?.takeIf { currentTrip.tracking } ?: SystemClock.elapsedRealtimeNanos(),
            UUID.randomUUID().toString(),
        )
        captureMessage = null
        capture = next
        if (next.tripId == null) startCapture()
    }

    fun saveReport() {
        if (saving) return
        val active = capture ?: return
        val now = SystemClock.elapsedRealtimeNanos()
        val source = currentReportSource(active, now)
        if (source == null) {
            closeCapture()
            captureMessage = "Location capture stopped. Confirm your situation again to report."
            return
        }
        val fix = source.reportFix(active.startedAtNanos, now)
        if (fix == null) {
            captureMessage = "Waiting for a fresh, precise location. Try again when it is available."
            return
        }
        val draft = attemptedDraft ?: ReportDraft(fix, description.trim())
        if (!draft.fix.isFreshReportFix(now)) {
            closeCapture()
            captureMessage = "Location expired. Check My reports before starting a new report."
            return
        }
        attemptedDraft = draft
        focusManager.clearFocus()
        saving = true
        captureMessage = null
        scope.launch {
            try {
                val saveTime = SystemClock.elapsedRealtimeNanos()
                if (currentReportSource(active, saveTime)?.reportFix(active.startedAtNanos, saveTime) == null ||
                    !draft.fix.isFreshReportFix(saveTime)
                ) {
                    captureMessage = "Location capture changed. Try again with a fresh location."
                    return@launch
                }
                reports.enqueue(
                    lease, active.id, draft.fix.position.latitude, draft.fix.position.longitude,
                    checkNotNull(draft.fix.horizontalAccuracyMeters).toDouble(),
                    checkNotNull(draft.fix.acquiredAtEpochMillis), draft.description,
                    allowDemoPublication = true,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                captureMessage = "The save could not be confirmed. Check My reports or retry while the location is fresh."
                return@launch
            } finally {
                saving = false
            }
            description = ""
            closeCapture()
            captureMessage = "Report saved. It will sync when the service is reachable."
            reports.schedule(lease)
        }
    }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP ||
                event == Lifecycle.Event.ON_DESTROY
            ) {
                closeCapture()
                captureMessage = null
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            closeCapture()
        }
    }

    val currentCapture = capture
    val currentGps = reportLocationSource(gps, trip)
    val motionDetected = currentCapture?.attestation == ReportAttestation.PARKED &&
        currentGps.fix.crediblyMoving(SystemClock.elapsedRealtimeNanos())
    val nowNanos = SystemClock.elapsedRealtimeNanos()
    val draftExpired = attemptedDraft?.fix?.isFreshReportFix(nowNanos) == false
    val gateOpen = currentCapture != null && resumed && locationAccess == LocationAccess.PRECISE &&
        currentCapture.matchesSource(trip) && !motionDetected && !draftExpired &&
        currentGps.status != GpsStatus.PERMISSION_CHANGED && currentGps.status != GpsStatus.DISABLED
    LaunchedEffect(currentCapture, gateOpen) {
        if (currentCapture != null && !gateOpen) {
            focusManager.clearFocus()
            closeCapture()
            captureMessage = when {
                draftExpired -> "Location expired. Check My reports before starting a new capture."
                motionDetected -> "Movement detected. Report only when safely parked or as a passenger."
                else -> "Location capture stopped. Confirm your situation again to report."
            }
        }
    }
    val canSave = gateOpen && currentCapture?.let { currentGps.reportFix(it.startedAtNanos, nowNanos) } != null

    LazyColumn(
        modifier = Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Report a blind turn", style = MaterialTheme.typography.titleLarge)
                when {
                    saving -> ReportMessage("Saving report on this device…")
                    !gateOpen -> {
                        Text("Report a blind turn you personally observed. Confirm your situation before using your location.")
                        if (locationAccess != LocationAccess.PRECISE) {
                            Text("Enable precise location in Settings to capture a report.")
                        }
                        if (trip.ownsLocation && !trip.tracking) Text("Wait for the trip location service to be ready.")
                        if (trip.synthetic && trip.ownsLocation) Text("End the synthetic demonstration before reporting.")
                        Button(
                            onClick = { beginCapture(ReportAttestation.PARKED) },
                            enabled = resumed && locationAccess == LocationAccess.PRECISE &&
                                reportHasLocationSource(trip),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("I’m safely parked") }
                        OutlinedButton(
                            onClick = { beginCapture(ReportAttestation.PASSENGER) },
                            enabled = resumed && locationAccess == LocationAccess.PRECISE &&
                                reportHasLocationSource(trip),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("I’m a passenger") }
                    }
                    else -> {
                        Text("When University Demo Mode is enabled, submitting shares these coordinates as an unverified marker for seven days. Your account and description stay private.")
                        ReportMessage(
                            if (canSave) "Fresh location available."
                            else if (currentGps.status == GpsStatus.AVAILABLE && currentCapture?.tripId != null)
                                "Waiting for a fresh, precise trip location."
                            else if (currentGps.status == GpsStatus.AVAILABLE) "Waiting for a fresh report location."
                            else currentGps.status.label(),
                        )
                        OutlinedTextField(
                            value = description,
                            onValueChange = {
                                val active = capture ?: return@OutlinedTextField
                                if (attemptedDraft == null && it.length <= MAX_REPORT_DESCRIPTION &&
                                    currentReportSource(active, SystemClock.elapsedRealtimeNanos()) != null
                                ) description = it
                            },
                            label = { Text("Description (optional)") },
                            supportingText = { Text("${description.length} / $MAX_REPORT_DESCRIPTION") },
                            minLines = 2,
                            maxLines = 4,
                            enabled = attemptedDraft == null,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = ::saveReport,
                            enabled = canSave,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (attemptedDraft == null) "Save report with my current location" else "Retry save")
                        }
                        TextButton(onClick = {
                            focusManager.clearFocus()
                            closeCapture()
                            captureMessage = null
                        }) { Text("Stop location capture") }
                    }
                }
                captureMessage?.let { ReportMessage(it) }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HorizontalDivider()
                Text("My reports", style = MaterialTheme.typography.titleLarge)
                TextButton(
                    onClick = { refreshStatus() },
                    enabled = !refreshing,
                ) { Text(if (refreshing) "Refreshing report status…" else "Refresh report status") }
                refreshMessage?.let { ReportMessage(it) }
                if (history.isEmpty()) Text("No reports yet.")
            }
        }
        items(history, key = LocalReport::clientId) { report ->
            ReportHistoryEntry(report, !refreshing) { refreshStatus(report.clientId) }
        }
    }
}

private fun LocationFix?.crediblyMoving(nowNanos: Long): Boolean {
    if (this == null || isMock != false || !isFreshReportFix(nowNanos)) return false
    val speed = speedMetersPerSecond?.takeIf { it.isFinite() && it >= 1.5f } ?: return false
    val uncertainty = speedAccuracyMetersPerSecond?.takeIf { it.isFinite() && it >= 0 } ?: 0f
    return speed - uncertainty >= 1f
}

private fun LocationFix.isFreshReportFix(nowNanos: Long): Boolean =
    acquiredElapsedRealtimeNanos in 1..nowNanos &&
        nowNanos - acquiredElapsedRealtimeNanos <= MAX_REPORT_FIX_AGE_NANOS

internal fun GpsDiagnostics.reportFix(earliestNanos: Long, nowNanos: Long): LocationFix? =
    fix?.takeIf {
        status == GpsStatus.AVAILABLE && active && it.isMock == false &&
            it.isFreshReportFix(nowNanos) && it.acquiredElapsedRealtimeNanos >= earliestNanos &&
            it.position.latitude in -90.0..90.0 && it.position.longitude in -180.0..180.0 &&
            it.horizontalAccuracyMeters?.let { accuracy -> accuracy in 0.001f..50f } == true &&
            it.acquiredAtEpochMillis?.let { epochMillis -> epochMillis > 0 } == true
    }

@Composable
private fun ReportMessage(message: String) {
    Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

@Composable
private fun ReportHistoryEntry(report: LocalReport, refreshEnabled: Boolean, refresh: () -> Unit) {
    val time = remember(report.observedAtMillis) {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            .format(Date(report.observedAtMillis))
    }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Blind turn", style = MaterialTheme.typography.titleMedium)
            Text(time)
            Text(
                when (report.state) {
                    "PENDING" -> "Waiting to sync"
                    "RETRY_PAUSED" -> "Sync paused. Refresh report status to retry."
                    "FAILED" -> "Submission failed"
                    "SUBMITTED" -> when (report.moderation) {
                        "PENDING" -> "Submitted · Awaiting review"
                        "DEMO_SUBMITTED" -> "Submitted · Unverified demo report"
                        "UNDER_REVIEW" -> "Submitted · Under review"
                        "NEEDS_EVIDENCE" -> "Submitted · Needs evidence"
                        "REVIEWED" -> "Submitted · Reviewed"
                        "REJECTED" -> "Submitted · Rejected"
                        "WITHDRAWN" -> "Submitted · Withdrawn"
                        else -> "Submitted"
                    }
                    else -> "Status unavailable"
                },
            )
            report.failure?.let { Text(it) }
            if (report.serverId != null) {
                TextButton(onClick = refresh, enabled = refreshEnabled) { Text("Refresh this report") }
            }
        }
    }
}
