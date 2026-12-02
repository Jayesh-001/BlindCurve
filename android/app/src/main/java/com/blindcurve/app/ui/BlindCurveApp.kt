package com.blindcurve.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.blindcurve.app.domain.InternetStatus
import com.blindcurve.app.domain.LocationAccess
import com.blindcurve.app.domain.TripPreview
import kotlinx.coroutines.launch

private enum class Screen(val title: String) {
    HOME("BlindCurve"),
    SEARCH("Destination search"),
    REPORT("Report a hazard"),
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlindCurveApp(
    internet: InternetStatus,
    locationAccess: LocationAccess,
    requestLocation: () -> Unit,
    openPermissionSettings: () -> Unit,
) {
    MaterialTheme(colorScheme = blindCurveColors) {
        val navigation = rememberNavController()
        val entry by navigation.currentBackStackEntryAsState()
        val route = entry?.destination?.route
        val screen = Screen.entries.firstOrNull { it.name == route } ?: Screen.HOME
        var trip by rememberSaveable { mutableStateOf(TripPreview.IDLE) }
        val messages = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()

        Scaffold(
            snackbarHost = { SnackbarHost(messages) },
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
                        locationAccess = locationAccess,
                        trip = trip,
                        openSearch = { navigation.navigate(Screen.SEARCH.name) },
                        openReport = { navigation.navigate(Screen.REPORT.name) },
                        showCurrentLocation = {
                            if (locationAccess == LocationAccess.PRECISE) {
                                scope.launch { messages.showSnackbar("Live position is unavailable in this build.") }
                            } else {
                                requestLocation()
                            }
                        },
                        openPermissionSettings = openPermissionSettings,
                        startTrip = { trip = trip.start() },
                        endTrip = { trip = trip.end() },
                    )
                }
                composable(Screen.SEARCH.name) { DestinationSearchScreen() }
                composable(Screen.REPORT.name) { HazardReportScreen() }
                composable(Screen.SETTINGS.name) {
                    SettingsScreen(internet, locationAccess, requestLocation, openPermissionSettings)
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(
    internet: InternetStatus,
    locationAccess: LocationAccess,
    trip: TripPreview,
    openSearch: () -> Unit,
    openReport: () -> Unit,
    showCurrentLocation: () -> Unit,
    openPermissionSettings: () -> Unit,
    startTrip: () -> Unit,
    endTrip: () -> Unit,
) {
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

        FilledTonalButton(onClick = showCurrentLocation, modifier = Modifier.fillMaxWidth()) {
            Text("Current location")
        }
        LocationStatus(locationAccess, openPermissionSettings)

        if (trip == TripPreview.ACTIVE) {
            Text("Trip preview active. Location tracking and warnings are unavailable.")
            Button(onClick = endTrip, modifier = Modifier.fillMaxWidth()) { Text("End trip") }
        } else {
            Button(onClick = startTrip, modifier = Modifier.fillMaxWidth()) { Text("Start trip") }
        }

        OutlinedButton(onClick = openReport, modifier = Modifier.fillMaxWidth()) {
            Text("Report hazard")
        }

        HorizontalDivider()
        Text(internet.label(), style = MaterialTheme.typography.labelLarge)
        Text("Live vehicle detection unavailable. Other traffic unknown.")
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
private fun HazardReportScreen() {
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Report a blind turn or dangerous road segment based on what you observed.")
        Text("Use reporting only when safely parked or travelling as a passenger.")
        Text("Report submission and map pins are unavailable in this build.")
    }
}

@Composable
private fun SettingsScreen(
    internet: InternetStatus,
    locationAccess: LocationAccess,
    requestLocation: () -> Unit,
    openPermissionSettings: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Location", style = MaterialTheme.typography.titleMedium)
        LocationStatus(locationAccess, openPermissionSettings)
        if (locationAccess != LocationAccess.PRECISE) {
            Button(onClick = requestLocation) { Text("Request location access") }
        }
        HorizontalDivider()
        Text(internet.label())
        Text("Live vehicle detection unavailable. Other traffic unknown.")
    }
}

@Composable
private fun LocationStatus(access: LocationAccess, openPermissionSettings: () -> Unit) {
    Text(when (access) {
        LocationAccess.NONE -> "Location access is off."
        LocationAccess.APPROXIMATE -> "Approximate access only. Live position is unavailable in this build."
        LocationAccess.PRECISE -> "Precise access granted. Live position is unavailable in this build."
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
