package com.blindcurve.app.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.blindcurve.app.remote.BackendResponse
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.launch
import org.json.JSONObject
import com.blindcurve.app.BuildConfig
import com.blindcurve.app.domain.GeoPoint
import com.blindcurve.app.domain.GpsDiagnostics
import com.blindcurve.app.domain.InternetStatus
import com.blindcurve.app.domain.LocationAccess
import com.blindcurve.app.domain.TripState
import com.blindcurve.app.remote.AccountLease
import com.blindcurve.app.remote.AccountException
import com.blindcurve.app.remote.AccountSession
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.Dash
import com.google.android.gms.maps.model.Gap
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal data class AdminMapPreview(val point: GeoPoint) {
    fun reposition(next: GeoPoint): AdminMapPreview = AdminMapPreview(next)
}

internal fun newAdminViewport(): CameraPositionState =
    CameraPositionState(CameraPosition.fromLatLngZoom(LatLng(30.4375, 78.0795), 13f))

internal fun MapLocation.adminRecenterPosition(): CameraPosition? =
    fix?.let { CameraPosition.fromLatLngZoom(it.position.latLng(), recenterZoom) }

@Composable
internal fun HazardAdministration(
    account: AccountSession, lease: AccountLease, internet: InternetStatus, access: LocationAccess,
    gps: GpsDiagnostics, trip: TripState, verifiedPins: List<ContextPin>, showLocation: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    var mapsRequested by remember { mutableStateOf(false) }
    var rendererReady by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf(HazardListSource.ALL) }
    var status by remember { mutableStateOf<HazardDisplayStatus?>(null) }
    var category by remember { mutableStateOf<InformationalCategory?>(null) }
    var reportPage by remember(source, status, category) { mutableIntStateOf(0) }
    var pinPage by remember(source, status, category) { mutableIntStateOf(0) }
    var reports by remember(lease, source, status, category, reportPage) { mutableStateOf(HazardPage<ModerationReport>()) }
    var pins by remember(lease, source, status, category, pinPage) { mutableStateOf(HazardPage<AdminPin>()) }
    var selected by remember(lease) { mutableStateOf(HazardSelection()) }
    var detail by remember(lease) { mutableStateOf<ModerationReport?>(null) }
    var editor by remember(lease) { mutableStateOf<HazardEditor?>(null) }
    var previews by remember(lease) { mutableStateOf(emptyList<HazardEditor>()) }
    var inspected by remember { mutableStateOf<ContextPin?>(null) }
    var focus by remember(access) { mutableStateOf<Pair<GeoPoint, Int>?>(null) }
    var focusNumber by remember { mutableIntStateOf(0) }
    var reload by remember { mutableIntStateOf(0) }
    var mapReload by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var withdrawal by remember { mutableStateOf(false) }
    var staffDenied by remember(lease) { mutableStateOf(false) }
    var reason by remember(detail?.id, detail?.revision) { mutableStateOf("") }
    var publicCopy by remember(detail?.id) { mutableStateOf("") }
    var publicExpiry by remember(detail?.id) { mutableStateOf("") }
    val ctx = LocalContext.current
    val study by produceState<StudyArea?>(null, ctx) {
        value = withContext(Dispatchers.IO) {
            runCatching { ctx.assets.open(STUDY_ASSET).bufferedReader().use { StudyArea.decode(it.readText()) } }.getOrNull()
        }
    }
    elapsedTick()
    val now = Instant.now()
    val online = internet == InternetStatus.ONLINE
    val camera = remember(access) { newAdminViewport() }
    val activeLocation = mapLocation(access, gps, trip, SystemClock.elapsedRealtimeNanos())
    val reportFilter = when (status) {
        null -> "ALL"
        HazardDisplayStatus.PENDING -> "OPEN"
        HazardDisplayStatus.REJECTED, HazardDisplayStatus.WITHDRAWN -> status!!.name
        else -> null
    }
    val readReports = source != HazardListSource.ADMIN && reportFilter != null &&
        (category == null || category == InformationalCategory.BLIND_TURN)
    val readPins = status != HazardDisplayStatus.PENDING && status != HazardDisplayStatus.REJECTED
    val stillAuthorized = account.isCurrent(lease) && !staffDenied
    val livePreviews = previews.filter { Instant.parse(it.draft.expiry).isAfter(now) }
    val shownPreviews = livePreviews.filter {
        source != HazardListSource.COMMUNITY && (status == null || status == HazardDisplayStatus.DRAFT) &&
            (category == null || category == it.draft.category)
    }
    val reportRows = if (readReports && stillAuthorized) reports.rows else emptyList()
    val pinRows = if (readPins && stillAuthorized) pins.rows else emptyList()

    fun locate(point: GeoPoint) { focus = point to ++focusNumber }
    fun clearStaffAccess() {
        staffDenied = true
        reports = HazardPage()
        pins = HazardPage()
        selected = HazardSelection()
        detail = null
        editor = null
        previews = emptyList()
        inspected = null
        focus = null
        withdrawal = false
        mapsRequested = false
    }
    fun openReport(report: ModerationReport) {
        selected = HazardSelection(reportId = report.id)
        detail = report
        editor = null
        inspected = null
        message = ""
        locate(report.position)
        scope.launch { scroll.scrollTo(0) }
    }
    fun openPin(pin: AdminPin) {
        selected = HazardSelection(pinId = pin.id)
        editor = editorFor(pin)
        detail = null
        inspected = null
        message = ""
        locate(pin.position)
        scope.launch { scroll.scrollTo(0) }
    }

    LaunchedEffect(lease, online, reload, reportPage, readReports, reportFilter, category, staffDenied) {
        if (online && readReports && !staffDenied) {
            val result = loadHazardPage(reports, {
                account.authorizedRead(lease, moderationPath(requireNotNull(reportFilter), category, reportPage))
            }, ModerationReport::decode)
            if (result.accessDenied) clearStaffAccess() else if (!staffDenied) reports = result
        }
    }
    LaunchedEffect(lease, online, reload, pinPage, readPins, status, source, category, staffDenied) {
        if (online && readPins && !staffDenied) {
            val query = "?offset=$pinPage&status=${status?.name ?: "ALL"}&source=${source.name}" +
                category?.let { "&category=${it.name}" }.orEmpty()
            val result = loadHazardPage(pins, { account.authorizedRead(lease, ADMIN_PINS_PATH + query) }, AdminPin::decode)
            if (result.accessDenied) clearStaffAccess() else if (!staffDenied) pins = result
        }
    }
    var inspectedRevision by remember(lease) { mutableStateOf<Pair<String, Int>?>(null) }
    LaunchedEffect(lease, selected.reportId, reload, online) {
        inspectedRevision = null
        val id = selected.reportId ?: return@LaunchedEffect
        if (!online) return@LaunchedEffect
        try {
            val response = account.authorizedRead(lease, "/moderation/reports/$id")
            if (response.status == 401 || response.status == 403) clearStaffAccess()
            else if (response.status == 200 && account.isCurrent(lease) && !staffDenied) {
                detail = ModerationReport.decode(JSONObject(response.body)).also { check(it.id == id) }
                inspectedRevision = detail?.let { it.id to it.revision }
            } else message = "Could not reload the private report (HTTP ${response.status})."
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: AccountException) {
            if (failure.status == 401 || failure.status == 403) clearStaffAccess()
            else message = "Could not reload the private report."
        } catch (_: Exception) {
            message = "Could not reload the private report."
        }
    }

    fun send(path: String, body: JSONObject, success: (BackendResponse) -> Unit) {
        if (busy || !online || !stillAuthorized) return
        busy = true
        scope.launch {
            try {
                val response = account.authorized(lease, path, body.toString())
                if (!account.isCurrent(lease) || staffDenied) return@launch
                if (response.status == 401 || response.status == 403) {
                    clearStaffAccess()
                    return@launch
                }
                if (response.status == 200) {
                    success(response)
                    reload++
                } else {
                    message = when (response.status) {
                        400 -> "Check the evidence, coordinates and expiry."
                        409 -> "This record changed or this action is ineligible. Refresh before retrying."
                        else -> "Could not save (HTTP ${response.status})."
                    }
                    if (response.status == 409) reload++
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: AccountException) {
                if (failure.status == 401 || failure.status == 403) clearStaffAccess()
                else message = "Could not confirm the change. Refresh before retrying."
            } catch (_: Exception) {
                message = "Could not confirm the change. Refresh before retrying."
            } finally {
                busy = false
            }
        }
    }

    fun updated(response: BackendResponse) {
        val saved = AdminPin.decode(JSONObject(response.body))
        openPin(saved)
        message = saved.status(Instant.now()).label
    }

    val currentPin = editor?.revision
    if (withdrawal && currentPin != null) AlertDialog(
        onDismissRequest = { withdrawal = false }, title = { Text("Withdraw this hazard?") },
        text = { Text("Withdrawal removes the marker from the informational feed and preserves the audit history.") },
        confirmButton = { TextButton(onClick = {
            withdrawal = false
            send("$ADMIN_PINS_PATH/${currentPin.id}/withdraw",
                JSONObject().put("expectedRevision", currentPin.revision), ::updated)
        }) { Text("Withdraw") } },
        dismissButton = { TextButton(onClick = { withdrawal = false }) { Text("Cancel") } },
    )
    if (!stillAuthorized) {
        Text("Administrator access is no longer available. Sign in again to manage hazards.", Modifier.padding(16.dp))
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(scroll).imePadding().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!mapsRequested) {
            Text("Google receives the viewed map area, including when you locate a private report or recenter.")
            TextButton(onClick = { mapsRequested = true }) { Text("Open Google Maps") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { search = !search }, enabled = mapsRequested && !busy) {
                Text(if (search) "Close search" else "Search location")
            }
            TextButton(onClick = { reload++; mapReload++ }, enabled = !busy) { Text("Refresh") }
            TextButton(onClick = {
                detail = null; selected = HazardSelection(); editor = HazardEditor(); inspected = null; message = ""
            }, enabled = !busy) { Text("Add hazard") }
        }
        if (search) Box(Modifier.fillMaxWidth().height(220.dp)) {
            DestinationSearchScreen(online, "Places search requires internet.") {
                locate(it.location)
                search = false
            }
        }
        val ready = mapsRequested && mapAvailability(BuildConfig.BC_MAPS_CONFIGURED, internet, false) == MapAvailability.AVAILABLE
        if (ready) key(mapReload) {
            val selectionPoint = editor?.takeIf { it.revision == null }?.point
            AdminGoogleMap(camera, focus, activeLocation, study, reportRows, verifiedPins, pinRows, shownPreviews,
                selectionPoint?.let(::AdminMapPreview),
                onFocused = { if (focus?.second == it) focus = null }, onReady = { rendererReady = it },
                onSelect = { point ->
                    if (!busy) {
                        editor = (editor?.takeIf { it.revision == null } ?: HazardEditor()).move(point)
                        selected = HazardSelection(); detail = null; inspected = null; message = ""
                    }
                },
                onReport = { if (!busy) openReport(it) }, onAdminPin = { if (!busy) openPin(it) },
                onPreview = { if (!busy) {
                    editor = it; detail = null; inspected = null; selected = HazardSelection(); message = ""
                    it.point?.let(::locate)
                } },
                onPin = { inspected = it },
            )
        } else if (mapsRequested) Text("Google Maps unavailable. The hazard list remains available.")
        if (mapsRequested) {
            TextButton(onClick = {
                val latest = mapLocation(access, gps, trip, SystemClock.elapsedRealtimeNanos())
                val position = latest.adminRecenterPosition()
                if (position != null) { focus = null; camera.position = position }
                else if (!trip.ownsLocation) showLocation()
            }, enabled = ready && rendererReady && (activeLocation.fix != null || !trip.ownsLocation)) {
                Text(if (activeLocation.fix == null) "Enable location" else "Recenter")
            }
            Text("Gold · Pending review   Green · Approved private review   Violet · Informational   Pink · Closed")
            Text("Teal · Bend candidate   Magenta · Hairpin   Grey · Withheld   Blue · Demo preview")
            Text("Coverage incomplete · © OpenStreetMap contributors · ODbL", style = MaterialTheme.typography.bodySmall)
        }
        inspected?.let { Text(it.title); it.detail?.let { value -> Text(value) } }
        if (message.isNotEmpty()) Text(message)
        val canWrite = online && !busy
        editor?.let { draft ->
            HazardPinForm(draft, { editor = it }, ::locate, busy,
                save = save@ {
                    val point = draft.point
                    if (!draft.persistable || point == null || draft.draft.description.isBlank() ||
                        draft.draft.source.isBlank() || draft.draft.evidence.isBlank()) {
                        message = "Enter a description and confirm independent coordinates and evidence."
                        return@save
                    }
                    val expiry = draft.draft.expiry.ifBlank { Instant.now().plus(7, ChronoUnit.DAYS).toString() }
                    send("$ADMIN_PINS_PATH/${draft.id}", JSONObject().put("expectedRevision", draft.revision?.revision ?: 0)
                        .put("pin", draft.draft.body(point, expiry, true)), ::updated)
                },
                publish = {
                    draft.revision?.let {
                        send("$ADMIN_PINS_PATH/${it.id}/publish", JSONObject().put("expectedRevision", it.revision), ::updated)
                    }
                },
                withdraw = { withdrawal = true },
                keepPreview = {
                    val expiry = draft.draft.expiry.ifBlank { Instant.now().plus(7, ChronoUnit.DAYS).toString() }
                    previews = (listOf(draft.copy(draft = draft.draft.copy(expiry = expiry))) +
                        livePreviews.filterNot { it.id == draft.id }).take(20)
                    editor = null
                    message = "Demo preview kept on this screen only."
                },
            )
            if (draft.temporary && livePreviews.any { it.id == draft.id }) TextButton(
                onClick = { previews = previews.filterNot { it.id == draft.id }; editor = null },
            ) { Text("Remove demo preview") }
            TextButton(onClick = { editor = null; selected = HazardSelection() }, enabled = !busy) { Text("Close details") }
        }
        detail?.let { report ->
            ReportDetails(report)
            val editable = canWrite && inspectedRevision == (report.id to report.revision)
            if (report.demoReport) Text("Original private report. Manage the unverified marker from its publication.")
            else {
                val decisions = report.status.decisions()
                if (decisions.isNotEmpty()) {
                    OutlinedTextField(reason, { reason = it.take(500) }, label = { Text("Review reason") }, enabled = !busy)
                    Row {
                        decisions.forEach { decision ->
                            TextButton(enabled = editable && reason.isNotBlank(), onClick = {
                                send("/moderation/reports/${report.id}/decisions", JSONObject()
                                    .put("revision", report.revision).put("status", decision.name).put("reason", reason.trim())) {
                                    detail = ModerationReport.decode(JSONObject(it.body))
                                    inspectedRevision = null
                                    message = "Decision recorded."
                                }
                            }) { Text(when (decision) {
                                ReviewStatus.REVIEWED -> "Approve"
                                ReviewStatus.REJECTED -> "Reject"
                                else -> "Withdraw review"
                            }) }
                        }
                    }
                }
                if (report.status == ReviewStatus.REVIEWED) {
                    Text("Approved private review")
                    OutlinedTextField(publicCopy, { publicCopy = it.take(500) }, label = { Text("Public description") }, enabled = !busy)
                    HazardExpiry(publicExpiry, { publicExpiry = it }, !busy)
                    Button(enabled = editable && publicCopy.isNotBlank(), onClick = {
                        val expiry = publicExpiry.ifBlank { Instant.now().plus(7, ChronoUnit.DAYS).toString() }
                        send("$ADMIN_PINS_PATH/from-report/${report.id}", JSONObject().put("expectedRevision", report.revision)
                            .put("description", publicCopy.trim()).put("validUntil", expiry), ::updated)
                    }) { Text("Publish informational hazard") }
                }
            }
            TextButton(onClick = { detail = null; selected = HazardSelection() }, enabled = !busy) { Text("Close details") }
        }
        HorizontalDivider()
        Text("Hazards", style = MaterialTheme.typography.titleMedium)
        Row {
            HazardFilter(source.label, HazardListSource.entries, { it.label }) { source = it }
            HazardFilter(status?.label ?: "All statuses", listOf(null) + HazardDisplayStatus.entries,
                { it?.label ?: "All statuses" }) { status = it }
        }
        HazardFilter(category?.label ?: "All categories", listOf(null) + InformationalCategory.entries,
            { it?.label ?: "All categories" }) { category = it }
        if (!online) Text("Offline. Previously loaded records may be out of date.")
        reports.issue?.takeIf { readReports }?.let { Text("Community reports: $it") }
        pins.issue?.takeIf { readPins }?.let { Text("Informational pins: $it") }
        val entries = reportRows.map { it.submittedAt to it } + pinRows.map { it.createdAt to it }
        for ((timestamp, entry) in entries.sortedByDescending { it.first }) when (entry) {
            is ModerationReport -> HazardListRow(entry.category, HazardListSource.COMMUNITY, entry.displayStatus,
                entry.description, timestamp, when (entry.status) {
                    ReviewStatus.REVIEWED -> "Approved private review"
                    ReviewStatus.VERIFIED -> "Legacy verified review"
                    else -> "Private report"
                },
                selected.reportId == entry.id, !busy) { openReport(entry) }
            is AdminPin -> HazardListRow(entry.draft.category, if (entry.linkedReport == null) HazardListSource.ADMIN
                else HazardListSource.COMMUNITY, entry.status(now), entry.draft.description, timestamp,
                if (entry.demoReportId != null) "Unverified community report" else "Informational pin",
                selected.pinId == entry.id, !busy) { openPin(entry) }
        }
        for (preview in shownPreviews) HazardListRow(preview.draft.category, HazardListSource.ADMIN,
            HazardDisplayStatus.DRAFT, preview.draft.description, preview.createdAt, "Demo preview · this screen only",
            editor?.id == preview.id, !busy) {
            editor = preview; detail = null; selected = HazardSelection(); inspected = null
            preview.point?.let(::locate)
            scope.launch { scroll.scrollTo(0) }
        }
        if (entries.isEmpty() && shownPreviews.isEmpty() && online && reports.issue == null && pins.issue == null) {
            Text("No hazards in this view.")
        }
        if (readReports && (reportPage > 0 || reports.hasNext)) Row {
            TextButton(onClick = { reportPage -= ADMIN_PIN_PAGE }, enabled = online && reportPage > 0) { Text("Previous reports") }
            TextButton(onClick = { reportPage += ADMIN_PIN_PAGE }, enabled = online && reports.hasNext && reportPage < 10_000) {
                Text("More reports")
            }
        }
        if (readPins && (pinPage > 0 || pins.hasNext)) Row {
            TextButton(onClick = { pinPage -= ADMIN_PIN_PAGE }, enabled = online && pinPage > 0) { Text("Previous pins") }
            TextButton(onClick = { pinPage += ADMIN_PIN_PAGE }, enabled = online && pins.hasNext && pinPage < 100_000) {
                Text("More pins")
            }
        }
    }
}

@Composable
private fun HazardListRow(
    category: InformationalCategory, source: HazardListSource, status: HazardDisplayStatus, description: String,
    timestamp: String, detail: String, selected: Boolean, enabled: Boolean, open: () -> Unit,
) {
    OutlinedCard(onClick = open, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("${category.label} · ${status.label}", style = MaterialTheme.typography.titleSmall)
            Text("${source.label} · $detail" + if (selected) " · Selected" else "")
            if (description.isNotBlank()) Text(description, maxLines = 2)
            if (timestamp.isNotBlank()) Text(localReportTime(timestamp), style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun GeoPoint.latLng() = LatLng(latitude, longitude)

internal fun adminFocusPosition(point: GeoPoint): CameraPosition =
    CameraPosition.fromLatLngZoom(point.latLng(), 15f)

@Composable
private fun AdminGoogleMap(
    camera: CameraPositionState, focus: Pair<GeoPoint, Int>?, location: MapLocation, study: StudyArea?,
    reports: List<ModerationReport>, pins: List<ContextPin>, adminPins: List<AdminPin>,
    demoPreviews: List<HazardEditor>, preview: AdminMapPreview?,
    onFocused: (Int) -> Unit,
    onReady: (Boolean) -> Unit,
    onSelect: (GeoPoint) -> Unit, onReport: (ModerationReport) -> Unit, onPin: (ContextPin) -> Unit,
    onAdminPin: (AdminPin) -> Unit, onPreview: (HazardEditor) -> Unit,
) {
    val context = LocalContext.current
    val supported = remember(context) {
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
    }
    var loaded by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    if (!supported || failed) {
        Text("Google Maps tiles unavailable. Refresh to retry, or use the hazard list.")
        return
    }
    val notifyReady by rememberUpdatedState(onReady)
    DisposableEffect(Unit) { onDispose { notifyReady(false) } }
    LaunchedEffect(loaded) { notifyReady(loaded) }
    LaunchedEffect(Unit) { delay(15_000); failed = !loaded }
    LaunchedEffect(focus, loaded) {
        if (loaded && focus != null) {
            camera.position = adminFocusPosition(focus.first)
            onFocused(focus.second)
        }
    }
    val locationColor = MaterialTheme.colorScheme.primary
    GoogleMap(
        modifier = Modifier.fillMaxWidth().height(350.dp),
        cameraPositionState = camera,
        contentDescription = "Administrator hazard map",
        uiSettings = MapUiSettings(mapToolbarEnabled = false, zoomControlsEnabled = true),
        onMapLoaded = { loaded = true },
        onMapClick = { onSelect(GeoPoint(it.latitude, it.longitude)) },
        onMapLongClick = { onSelect(GeoPoint(it.latitude, it.longitude)) },
    ) {
        if (loaded) {
            StudyMapLines(study)
            reports.forEach { report -> key(report.id) {
                Marker(
                    state = rememberUpdatedMarkerState(report.position.latLng()), title = report.displayStatus.label,
                    icon = BitmapDescriptorFactory.defaultMarker(
                        when (report.status) {
                            ReviewStatus.REVIEWED, ReviewStatus.VERIFIED -> BitmapDescriptorFactory.HUE_GREEN
                            ReviewStatus.REJECTED, ReviewStatus.WITHDRAWN -> BitmapDescriptorFactory.HUE_ROSE
                            else -> BitmapDescriptorFactory.HUE_YELLOW
                        },
                    ),
                    onClick = { onReport(report); true },
                )
            } }
            adminPins.forEach { pin -> key(pin.id) {
                Marker(state = rememberUpdatedMarkerState(pin.position.latLng()),
                    title = pin.draft.category.label,
                    icon = BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_VIOLET),
                    onClick = { onAdminPin(pin); true })
            } }
            demoPreviews.forEach { demo -> key(demo.id) {
                demo.point?.let { location ->
                    Marker(state = rememberUpdatedMarkerState(location.latLng()), title = "Demo preview",
                        icon = BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_AZURE),
                        onClick = { onPreview(demo); true })
                }
            } }
            pins.forEach { pin -> key(pin) {
                Marker(
                    state = rememberUpdatedMarkerState(pin.position.latLng()), title = pin.title,
                    icon = BitmapDescriptorFactory.defaultMarker(
                        if (pin.kind == PinKind.INFORMATIONAL) BitmapDescriptorFactory.HUE_VIOLET
                        else BitmapDescriptorFactory.HUE_ORANGE,
                    ),
                    onClick = { onPin(pin); true },
                )
            } }
            location.fix?.position?.let {
                val center = it.latLng()
                location.accuracyMeters?.let { accuracy ->
                    Circle(center = center, radius = accuracy.toDouble(), strokeColor = locationColor,
                        fillColor = locationColor.copy(alpha = 0.20f))
                }
                Marker(state = rememberUpdatedMarkerState(center),
                    title = if (location.status == com.blindcurve.app.domain.GpsStatus.APPROXIMATE)
                        "Approximate location" else "Current location")
            }
            TemporaryMapPin(preview)
        }
    }
}

@Composable
@GoogleMapComposable
internal fun StudyMapLines(study: StudyArea?) {
    val lines = remember(study) {
        study?.lines.orEmpty().map { line -> line.kind to line.points.map { it.latLng() } }
    }
    lines.forEach { (kind, points) ->
        Polyline(points, color = kind.color,
            width = if (kind == StudyKind.WITHHELD) 4f else 7f,
            pattern = if (kind == StudyKind.WITHHELD) listOf(Dash(12f), Gap(8f)) else null,
            zIndex = kind.ordinal + 2f)
    }
}

@Composable
@GoogleMapComposable
internal fun TemporaryMapPin(preview: AdminMapPreview?) {
    preview?.let {
        Marker(state = rememberUpdatedMarkerState(it.point.latLng()), title = "Temporary selection",
            icon = BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_AZURE))
    }
}
