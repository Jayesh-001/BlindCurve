package com.blindcurve.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.blindcurve.app.domain.GpsDiagnostics
import com.blindcurve.app.domain.InternetStatus
import com.blindcurve.app.domain.LocationAccess
import com.blindcurve.app.domain.TripState
import com.blindcurve.app.domain.bend.WarningView
import com.blindcurve.app.remote.AccountSession
import com.blindcurve.app.remote.BackendStatus
import com.blindcurve.app.remote.ReportRepository
import com.blindcurve.app.remote.HazardSync
import com.blindcurve.app.remote.MqttBenchRuntime

private enum class Screen(val title: String) {
    HOME("BlindCurve"),
    SEARCH("Destination search"),
    REPORT("Report a hazard"),
    ACCOUNT("Account"),
    SETTINGS("Settings"),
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
    warnings: WarningView,
    backendStatus: BackendStatus,
    account: AccountSession,
    reports: ReportRepository,
    hazards: HazardSync,
    mqttBench: MqttBenchRuntime,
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
        val navigation = rememberNavController()
        val entry by navigation.currentBackStackEntryAsState()
        val route = entry?.destination?.route
        val screen = Screen.entries.firstOrNull { it.name == route } ?: Screen.HOME
        LaunchedEffect(screen) {
            if (screen != Screen.HOME) stopDiagnostics()
        }

        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(screen.title, fontWeight = FontWeight.SemiBold) },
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
                composable(Screen.HOME.name) {
                    HomeScreen(
                        internet = internet,
                        backendStatus = backendStatus,
                        locationAccess = locationAccess,
                        trip = trip,
                        warnings = warnings,
                        tripNotificationsVisible = tripNotificationsVisible,
                        gps = gps,
                        openSearch = { navigation.navigate(Screen.SEARCH.name) },
                        openReport = { navigation.navigate(Screen.REPORT.name) },
                        startDiagnostics = startDiagnostics,
                        stopDiagnostics = stopDiagnostics,
                        openPermissionSettings = openPermissionSettings,
                        openDeviceLocationSettings = openDeviceLocationSettings,
                        startTrip = startTrip,
                        endTrip = endTrip,
                    )
                }
                composable(Screen.SEARCH.name) { DestinationSearchScreen() }
                composable(Screen.REPORT.name) {
                    HazardReports(
                        reports, account, gps, trip, locationAccess, startDiagnostics, stopDiagnostics,
                    ) { navigation.navigate(Screen.ACCOUNT.name) }
                }
                composable(Screen.ACCOUNT.name) { AccountScreen(account) }
                composable(Screen.SETTINGS.name) {
                    SettingsScreen(internet, locationAccess, requestLocation, openPermissionSettings,
                        debugDemoEnabled && !trip.ownsLocation,
                        benchSettings = {
                            if (debugDemoEnabled && (!trip.ownsLocation || trip.synthetic)) {
                                SyntheticEncounterDemo(trip, startSyntheticTrip, endTrip)
                            }
                            if (debugDemoEnabled && !trip.synthetic) {
                                MqttBenchSettings(mqttBench, account, trip, locationAccess)
                            }
                        }) {
                        HazardDownload(hazards, account, gps, locationAccess, trip.ownsLocation,
                            startDiagnostics, stopDiagnostics)
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(
    internet: InternetStatus,
    backendStatus: BackendStatus,
    locationAccess: LocationAccess,
    trip: TripState,
    warnings: WarningView,
    tripNotificationsVisible: Boolean,
    gps: GpsDiagnostics,
    openSearch: () -> Unit,
    openReport: () -> Unit,
    startDiagnostics: () -> Unit,
    stopDiagnostics: () -> Unit,
    openPermissionSettings: () -> Unit,
    openDeviceLocationSettings: () -> Unit,
    startTrip: () -> Unit,
    endTrip: () -> Unit,
) {
    var confirmStationary by remember { mutableStateOf(false) }
    if (confirmStationary) {
        AlertDialog(
            onDismissRequest = { confirmStationary = false },
            title = { Text("Start GPS diagnostics?") },
            text = { Text("Use GPS diagnostics only while safely stationary.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmStationary = false
                    startDiagnostics()
                }) { Text("I’m safely stationary") }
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
        OutlinedButton(
            onClick = openSearch,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            shape = RoundedCornerShape(16.dp),
        ) {
            Text("Search for a destination", modifier = Modifier.fillMaxWidth())
        }

        MapPlaceholder()

        if (trip.synthetic && trip.ownsLocation) {
            Text("Synthetic encounter demonstration")
            TextButton(onClick = endTrip) { Text("Stop demonstration") }
        } else {
            TripControls(trip, locationAccess, tripNotificationsVisible, startTrip, endTrip, openPermissionSettings)
        }
        if (trip.tracking && !trip.synthetic) WarningPanel(warnings)

        if (!trip.ownsLocation && gps.active) {
            FilledTonalButton(onClick = stopDiagnostics, modifier = Modifier.fillMaxWidth()) {
                Text("Stop GPS diagnostics")
            }
        } else if (!trip.ownsLocation) {
            FilledTonalButton(
                onClick = {
                    if (locationAccess == LocationAccess.BLOCKED) openPermissionSettings()
                    else confirmStationary = true
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Current location") }
        }
        LocationStatus(locationAccess, openPermissionSettings)
        if (!trip.ownsLocation) GpsDiagnosticsCard(gps, openDeviceLocationSettings)

        OutlinedButton(onClick = openReport, modifier = Modifier.fillMaxWidth()) {
            Text("Report hazard")
        }

        HorizontalDivider()
        Text(internet.label(), style = MaterialTheme.typography.labelLarge)
        Text(backendStatus.label)
        Text("MQTT unavailable for live trips.")
        Text("Other traffic unknown.")
    }
}

@Composable
private fun MapPlaceholder() {
    val shape = RoundedCornerShape(22.dp)
    val grid = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f)
    Box(
        modifier = Modifier.fillMaxWidth().height(216.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, shape)
            .border(1.dp, grid, shape)
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize()) {
            for (step in 1..5) {
                val x = size.width * step / 6
                val y = size.height * step / 6
                drawLine(grid, Offset(x, 0f), Offset(x, size.height))
                drawLine(grid, Offset(0f, y), Offset(size.width, y))
            }
        }
        Surface(shape = RoundedCornerShape(12.dp)) {
            Text("Map placeholder", Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun DestinationSearchScreen() {
    val focusManager = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Destination") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text("Live search and route preview are unavailable in this build.")
        if (query.isNotEmpty()) {
            TextButton(
                onClick = {
                    query = ""
                    focusManager.clearFocus()
                },
            ) { Text("Clear") }
        }
    }
}

@Composable
private fun SettingsScreen(
    internet: InternetStatus,
    locationAccess: LocationAccess,
    requestLocation: () -> Unit,
    openPermissionSettings: () -> Unit,
    showSyntheticDemo: Boolean,
    benchSettings: @Composable () -> Unit,
    hazardSettings: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Location", style = MaterialTheme.typography.titleMedium)
        LocationStatus(locationAccess, openPermissionSettings)
        if (locationAccess == LocationAccess.NONE || locationAccess == LocationAccess.APPROXIMATE) {
            Button(onClick = requestLocation) { Text("Request location access") }
        }
        HorizontalDivider()
        Text(internet.label())
        Text("Live vehicle detection unavailable. Other traffic unknown.")
        hazardSettings()
        if (showSyntheticDemo) {
            SyntheticBendDemo()
        }
        benchSettings()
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
