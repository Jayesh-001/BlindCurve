package com.blindcurve.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import android.os.SystemClock
import androidx.compose.runtime.key
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import com.blindcurve.app.domain.GeoPoint
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.blindcurve.app.R
import com.blindcurve.app.domain.GpsDiagnostics
import com.blindcurve.app.domain.GpsStatus
import com.blindcurve.app.domain.InternetStatus
import com.blindcurve.app.domain.LocationAccess
import com.blindcurve.app.domain.TripState
import com.blindcurve.app.remote.AccountLease
import com.blindcurve.app.remote.AccountSession
import com.blindcurve.app.remote.BackendStatus

private enum class Screen(val titleRes: Int) {
    HOME(R.string.app_name),
    SEARCH(R.string.screen_search),
    MARK_CURVE(R.string.screen_mark_curve),
    ACCOUNT(R.string.screen_account),
    SETTINGS(R.string.screen_settings),
}

private val blindCurveColors = lightColorScheme(
    primary = Color(0xFF245647),
    onPrimary = Color.White,
    surface = Color(0xFFFAFAF3),
    onSurface = Color(0xFF182923),
    background = Color(0xFFFAFAF3),
    onBackground = Color(0xFF182923),
    surfaceVariant = Color(0xFFE6ECE2),
    onSurfaceVariant = Color(0xFF3F5147),
    outline = Color(0xFF64756A),
)

private val blindCurveDarkColors = darkColorScheme(
    primary = Color(0xFF9ED5BE),
    onPrimary = Color(0xFF10382C),
    surface = Color(0xFF14211C),
    onSurface = Color(0xFFE1ECE4),
    background = Color(0xFF14211C),
    onBackground = Color(0xFFE1ECE4),
    surfaceVariant = Color(0xFF293D33),
    onSurfaceVariant = Color(0xFFC2D3C7),
    outline = Color(0xFF869B8E),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BlindCurveApp(
    internet: InternetStatus,
    locationAccess: LocationAccess,
    gps: GpsDiagnostics,
    trip: TripState,
    backendStatus: BackendStatus,
    account: AccountSession,
    audioEnabled: Boolean,
    setAudioEnabled: (Boolean) -> Unit,
    debugDemoEnabled: Boolean,
    tripNotificationsVisible: Boolean,
    startTrip: () -> Unit,
    startSyntheticTrip: () -> Unit,
    endTrip: () -> Unit,
    startDiagnostics: () -> Unit,
    stopDiagnostics: () -> Unit,
    requestLocation: () -> Unit,
    openPermissionSettings: () -> Unit,
    openDeviceLocationSettings: () -> Unit,
) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) blindCurveDarkColors else blindCurveColors) {
        // Older saved stacks may contain retired report or administration destinations.
        val navigation = key("phase-one-navigation") { rememberNavController() }
        var mapRequested by rememberSaveable { mutableStateOf(false) }
        var destination by remember { mutableStateOf<Destination?>(null) }
        var lastRouteRequest by remember { mutableLongStateOf(-10_000) }
        val currentInternet by rememberUpdatedState(internet)
        val currentAccess by rememberUpdatedState(locationAccess)
        val currentGps by rememberUpdatedState(gps)
        val currentTrip by rememberUpdatedState(trip)
        val currentBackend by rememberUpdatedState(backendStatus)
        val currentAudio by rememberUpdatedState(audioEnabled)
        val currentNotifications by rememberUpdatedState(tripNotificationsVisible)
        val currentAccount by account.state.collectAsStateWithLifecycle()
        val syntheticActive by rememberUpdatedState(currentTrip.synthetic && currentTrip.ownsLocation)
        val nextPreviewState = remember(destination, currentAccount.profile?.id, currentAccount.generation,
            currentAccess, syntheticActive) { mutableStateOf<RouteDisplay?>(null) }
        val previewState by rememberUpdatedState(nextPreviewState)
        LaunchedEffect(currentInternet, previewState) {
            if (currentInternet != InternetStatus.ONLINE) previewState.value = null
        }

        val currentViewport by rememberUpdatedState(
            remember(locationAccess, trip.synthetic && trip.ownsLocation) { HomeViewport() },
        )
        val entry by navigation.currentBackStackEntryAsState()
        val route = entry?.destination?.route
        val screen = Screen.entries.firstOrNull { it.name == route } ?: Screen.HOME
        var previousScreen by remember { mutableStateOf(Screen.HOME) }
        LaunchedEffect(screen) {
            if (previousScreen == Screen.SETTINGS || screen != Screen.HOME && screen != Screen.SEARCH) stopDiagnostics()
            previousScreen = screen
        }

        Scaffold(
            bottomBar = {
                if (currentTrip.ownsLocation && !syntheticActive) {
                    Text("Do not operate the app while driving.", Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(screen.titleRes), fontWeight = FontWeight.SemiBold) },
                    navigationIcon = {
                        if (screen != Screen.HOME) {
                            TextButton(onClick = { navigation.popBackStack() }) { Text("Back") }
                        }
                    },
                    actions = {
                        if (screen == Screen.HOME) {
                            TextButton(onClick = { navigation.navigate(Screen.ACCOUNT.name) }) { Text("Account") }
                            TextButton(onClick = { navigation.navigate(Screen.SETTINGS.name) }) {
                                Text("Settings")
                            }
                        }
                    },
                )
            },
        ) { padding ->
            NavHost(
                navController = navigation,
                startDestination = Screen.HOME.name,
                modifier = Modifier.padding(padding),
            ) {
                composable(Screen.HOME.name) { homeEntry ->
                    val lifecycle by homeEntry.lifecycle.currentStateAsState()
                    HomeScreen(
                        accountState = currentAccount,
                        viewport = currentViewport,
                        internet = currentInternet,
                        locationAccess = currentAccess,
                        trip = currentTrip,
                        tripNotificationsVisible = currentNotifications,
                        gps = currentGps,
                        account = account,
                        destination = destination,
                        previewState = previewState,
                        clearDestination = { destination = null },
                        resumed = lifecycle == Lifecycle.State.RESUMED,
                        entryIsCurrent = { navigation.currentBackStackEntry === homeEntry },
                        lastRequest = lastRouteRequest,
                        markRequest = { lastRouteRequest = SystemClock.elapsedRealtime() },
                        mapRequested = mapRequested,
                        requestMap = { mapRequested = true },
                        openSearch = { navigation.navigate(Screen.SEARCH.name) },
                        openMarkCurve = { navigation.navigate(Screen.MARK_CURVE.name) },
                        startDiagnostics = startDiagnostics,
                        stopDiagnostics = stopDiagnostics,
                        openPermissionSettings = openPermissionSettings,
                        openDeviceLocationSettings = openDeviceLocationSettings,
                        startTrip = startTrip,
                        endTrip = endTrip,
                    )
                }
                composable(Screen.SEARCH.name) { searchEntry ->
                    val lifecycle by searchEntry.lifecycle.currentStateAsState()
                    DestinationSearchScreen(
                        available = lifecycle == Lifecycle.State.RESUMED && !syntheticActive &&
                            currentInternet == InternetStatus.ONLINE,
                        unavailable = if (syntheticActive) "Search is paused during the synthetic demonstration." else
                            "Destination search requires an internet connection.",
                    ) { selection ->
                        if (navigation.currentBackStackEntry === searchEntry) {
                            destination = selection
                            navigation.popBackStack()
                        }
                    }
                }
                composable(Screen.MARK_CURVE.name) { markEntry ->
                    val lifecycle by markEntry.lifecycle.currentStateAsState()
                    val lease = currentAccount.profile?.let { AccountLease(it.id, currentAccount.generation) }
                    if (lease != null && !syntheticActive) key(lease, currentAccess) {
                        MarkBlindCurveScreen(
                            account, lease, currentInternet,
                            enabled = lifecycle == Lifecycle.State.RESUMED &&
                                navigation.currentBackStackEntry === markEntry,
                            initialCamera = currentViewport.camera.position,
                        )
                    } else Text("Sign in to mark a blind curve.", Modifier.padding(20.dp))
                }
                composable(Screen.ACCOUNT.name) { AccountScreen(account) }
                composable(Screen.SETTINGS.name) {
                    SettingsScreen(
                        currentInternet, currentBackend, currentAccess, currentGps, currentTrip, currentAudio,
                        setAudioEnabled, requestLocation, openPermissionSettings, openDeviceLocationSettings,
                        startDiagnostics, stopDiagnostics,
                    ) {
                        if (debugDemoEnabled && (!currentTrip.ownsLocation || currentTrip.synthetic)) {
                            SyntheticEncounterDemo(currentTrip, startSyntheticTrip, endTrip)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(
    internet: InternetStatus,
    locationAccess: LocationAccess,
    trip: TripState,
    tripNotificationsVisible: Boolean,
    gps: GpsDiagnostics,
    account: AccountSession,
    accountState: com.blindcurve.app.remote.AccountState,
    viewport: HomeViewport,
    destination: Destination?,
    previewState: androidx.compose.runtime.MutableState<RouteDisplay?>,
    clearDestination: () -> Unit,
    resumed: Boolean,
    entryIsCurrent: () -> Boolean,
    lastRequest: Long,
    markRequest: () -> Unit,
    mapRequested: Boolean,
    requestMap: () -> Unit,
    openSearch: () -> Unit,
    openMarkCurve: () -> Unit,
    startDiagnostics: () -> Unit,
    stopDiagnostics: () -> Unit,
    openPermissionSettings: () -> Unit,
    openDeviceLocationSettings: () -> Unit,
    startTrip: () -> Unit,
    endTrip: () -> Unit,
) {
    val lease = accountState.profile?.let { AccountLease(it.id, accountState.generation) }
    val internetAvailable = internet == InternetStatus.ONLINE
    val ordinary = ordinaryMapInteraction(trip)
    val now = elapsedTick()
    val pins = blindCurvePins(account, lease, resumed && ordinary && internetAvailable && mapRequested)
    var routeRequest by remember(destination, lease, locationAccess) { mutableStateOf<GeoPoint?>(null) }
    var preview by previewState
    var routeStatus by remember(destination, lease, locationAccess) { mutableStateOf("") }
    val mayRoute = resumed && internetAvailable && ordinary && locationAccess.canTrack &&
        lease != null && destination != null
    LaunchedEffect(mayRoute, routeRequest, destination, lease, locationAccess) {
        val origin = routeRequest
        if (!mayRoute || !entryIsCurrent()) {
            if (routeRequest != null) routeStatus = "Route request canceled."
            routeRequest = null
            return@LaunchedEffect
        }
        if (origin == null) return@LaunchedEffect
        routeStatus = "Calculating routeÃƒÂ¢Ã¢â€šÂ¬Ã‚Â¦"
        try {
            val result = requestRoute(account, lease, origin, destination.location)
            currentCoroutineContext().ensureActive()
            if (account.isCurrent(lease) && entryIsCurrent()) {
                preview = RouteDisplay(result, SystemClock.elapsedRealtime())
                routeStatus = if (result.isEmpty()) "No driving route found." else ""
            }
        } catch (error: Exception) {
            routeStatus = routeMessage(error)
        }
        routeRequest = null
    }
    LaunchedEffect(internetAvailable, now, preview) {
        if (!internetAvailable || preview?.let { now - it.startedAt >= 300_000 } == true) {
            if (preview != null) routeStatus = "Route expired or unavailable. Recalculate when connected."
            preview = null
        }
    }
    val routeOptions = preview?.takeIf { internetAvailable && now - it.startedAt < 300_000 }?.options.orEmpty()
    val option = preview?.selected ?: 0
    val selectedRoute = routeOptions.getOrNull(option)
    var confirmStationary by remember { mutableStateOf(false) }
    if (confirmStationary) {
        AlertDialog(
            onDismissRequest = { confirmStationary = false },
            title = { Text("Show your location?") },
            text = { Text("Start location display while safely stationary.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmStationary = false
                    startDiagnostics()
                }) { Text("IÃƒÂ¢Ã¢â€šÂ¬Ã¢â€žÂ¢m safely stationary") }
            },
            dismissButton = {
                TextButton(onClick = { confirmStationary = false }) { Text("Cancel") }
            },
        )
    }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Vehicle communication unavailable.", style = MaterialTheme.typography.labelLarge)
        Text("Oncoming vehicle detection unavailable. Other traffic unknown.")
        if (trip.synthetic && trip.ownsLocation) {
            Text("Synthetic encounter demonstration")
            Button(onClick = endTrip, modifier = Modifier.fillMaxWidth()) { Text("Stop demonstration") }
        } else if (trip.ownsLocation) {
            TripControls(trip, locationAccess, tripNotificationsVisible, startTrip, endTrip, openPermissionSettings)
        }

        HomeMap(
            internet = internet,
            access = locationAccess,
            diagnostics = gps,
            trip = trip,
            mapRequested = mapRequested,
            requestMap = requestMap,
            viewport = viewport,
            destination = destination,
            route = selectedRoute,
            pins = pins,
            enableLocation = {
                if (locationAccess == LocationAccess.BLOCKED) openPermissionSettings()
                else confirmStationary = true
            },
            stopDiagnostics = stopDiagnostics,
            openDeviceLocationSettings = openDeviceLocationSettings,
        )
        if (!trip.ownsLocation) {
            TripControls(trip, locationAccess, tripNotificationsVisible, startTrip, endTrip, openPermissionSettings)
        }

        if (ordinary && destination != null) {
            val location = mapLocation(locationAccess, gps, trip, SystemClock.elapsedRealtimeNanos())
            val blocked = routeBlockReason(
                accountState, internetAvailable, resumed, locationAccess.canTrack,
                location.fix != null, routeRequest != null, now - lastRequest < 10_000,
            )
            RouteControls(
                destination, selectedRoute, routeOptions.size, option,
                listOfNotNull(routeStatus.takeIf { it.isNotEmpty() }, blocked).distinct().joinToString(" "),
                canRequest = blocked == null,
                calculate = {
                    if (lease != null && account.isCurrent(lease) && entryIsCurrent()) mapLocation(
                        locationAccess, gps, trip, SystemClock.elapsedRealtimeNanos(),
                    ).fix?.position?.let {
                        markRequest()
                        preview = null
                        routeRequest = it
                    }
                },
                select = { selected -> preview = preview?.copy(selected = selected) },
                clear = clearDestination,
            )
        }
        OutlinedButton(
            onClick = openSearch,
            enabled = ordinary,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
        ) { Text("Search for a destination") }
        if (ordinary && accountState.profile != null) {
            OutlinedButton(onClick = openMarkCurve, modifier = Modifier.fillMaxWidth()) {
                Text("Mark blind curve")
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    internet: InternetStatus,
    backend: BackendStatus,
    locationAccess: LocationAccess,
    gps: GpsDiagnostics,
    trip: TripState,
    audioEnabled: Boolean,
    setAudioEnabled: (Boolean) -> Unit,
    requestLocation: () -> Unit,
    openPermissionSettings: () -> Unit,
    openDeviceLocationSettings: () -> Unit,
    startDiagnostics: () -> Unit,
    stopDiagnostics: () -> Unit,
    debugTools: @Composable () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Audio", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("Play synthetic advisory audio", Modifier.weight(1f))
            Switch(
                checked = audioEnabled,
                onCheckedChange = setAudioEnabled,
                modifier = Modifier.semantics { contentDescription = "Play synthetic advisory audio" },
            )
        }
        HorizontalDivider()
        Text("Connectivity", style = MaterialTheme.typography.titleMedium)
        Text(internet.label())
        Text(backend.label)
        Text("Vehicle communication unavailable.")
        TextButton(onClick = {
            context.startActivity(android.content.Intent(android.provider.Settings.ACTION_WIFI_SETTINGS))
        }) { Text("Wi-Fi settings") }
        HorizontalDivider()
        Text("Location", style = MaterialTheme.typography.titleMedium)
        LocationStatus(locationAccess, openPermissionSettings)
        if (locationAccess == LocationAccess.NONE || locationAccess == LocationAccess.APPROXIMATE) {
            Button(onClick = requestLocation) { Text("Request location access") }
        }
        if (!trip.ownsLocation) {
            TextButton(onClick = if (gps.status == GpsStatus.STOPPED) startDiagnostics else stopDiagnostics) {
                Text(if (gps.status == GpsStatus.STOPPED) "Start GPS diagnostics" else "Stop GPS diagnostics")
            }
        }
        if (!trip.synthetic) GpsDiagnosticsCard(if (trip.ownsLocation) trip.gps else gps, openDeviceLocationSettings)
        debugTools()
    }
}

@Composable
private fun LocationStatus(access: LocationAccess, openPermissionSettings: () -> Unit) {
    Text(when (access) {
        LocationAccess.NONE -> "Location permission: not granted"
        LocationAccess.BLOCKED -> "Location permission: enable it in app settings"
        LocationAccess.APPROXIMATE -> "Location permission: approximate"
        LocationAccess.PRECISE -> "Location permission: precise"
    })
    if (access != LocationAccess.PRECISE) {
        TextButton(onClick = openPermissionSettings) { Text("Location settings") }
    }
}

private fun InternetStatus.label(): String = when (this) {
    InternetStatus.CHECKING -> "Checking internet connection"
    InternetStatus.ONLINE -> "Internet connected"
    InternetStatus.NO_VALIDATED_INTERNET -> "No verified internet connection"
    InternetStatus.UNAVAILABLE -> "Internet status unavailable"
}
