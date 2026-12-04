package com.blindcurve.app.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.blindcurve.app.BuildConfig
import com.blindcurve.app.R
import com.blindcurve.app.domain.GpsDiagnostics
import com.blindcurve.app.domain.GpsStatus
import com.blindcurve.app.domain.InternetStatus
import com.blindcurve.app.domain.LocationAccess
import com.blindcurve.app.domain.TripState
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.maps.GoogleMapOptions
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.MapsInitializer
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.MapColorScheme
import com.google.maps.android.compose.CameraPositionState
import com.google.maps.android.compose.CameraMoveStartedReason
import com.google.maps.android.compose.Circle
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberUpdatedMarkerState
import kotlinx.coroutines.delay

private const val MAP_LOAD_TIMEOUT_MILLIS = 15_000L

internal class HomeViewport {
    val overview = CameraPosition.fromLatLngZoom(LatLng(20.0, 0.0), 2f)
    val camera = CameraPositionState(overview)
    var following by mutableStateOf(false)
        private set
    val policy = MapCameraPolicy { following = it }
}

@Composable
internal fun HomeMap(
    internet: InternetStatus,
    access: LocationAccess,
    diagnostics: GpsDiagnostics,
    trip: TripState,
    mapRequested: Boolean,
    requestMap: () -> Unit,
    viewport: HomeViewport,
    destination: Destination?,
    route: RouteOption?,
    pins: List<ContextPin>,
    enableLocation: () -> Unit,
    stopDiagnostics: () -> Unit,
    openDeviceLocationSettings: () -> Unit,
) {
    val synthetic = trip.synthetic && trip.ownsLocation
    val now = maxOf(elapsedTick() * 1_000_000, SystemClock.elapsedRealtimeNanos())
    val location = mapLocation(access, diagnostics, trip, now)
    val interactive = ordinaryMapInteraction(trip)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth().height(300.dp),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            when (mapAvailability(BuildConfig.BC_MAPS_CONFIGURED, internet, synthetic)) {
                MapAvailability.DISABLED -> MapMessage("Map paused during the synthetic demonstration")
                MapAvailability.UNCONFIGURED -> MapMessage("Map unavailable in this build")
                MapAvailability.CHECKING -> MapMessage("Checking map connection")
                MapAvailability.OFFLINE -> MapMessage("Map unavailable. Internet connection could not be verified.")
                MapAvailability.AVAILABLE -> key(access) {
                    if (mapRequested) {
                        OnlineMap(
                            location, interactive, trip.ownsLocation, destination, route, pins, viewport,
                        ) { mapLocation(access, diagnostics, trip, SystemClock.elapsedRealtimeNanos()) }
                    } else {
                        MapMessage(
                            "Google receives the map area you view, which can follow your location while the map is open.",
                            actionLabel = "Open Google Maps",
                            action = requestMap,
                        )
                    }
                }
            }
        }
        if (!synthetic) {
            val accuracy = location.accuracyMeters
            val status = if (accuracy != null) {
                val prefix = if (access == LocationAccess.APPROXIMATE) "Approximate location" else "Current location"
                "$prefix · reported accuracy ${accuracy.display(1, " m")}"
            } else if (location.status == GpsStatus.STOPPED) {
                "Location display is off"
            } else if (!access.canTrack) {
                "Location permission is needed to display your position"
            } else {
                location.status.label()
            }
            Text(status, style = MaterialTheme.typography.bodySmall)
            when {
                location.status == GpsStatus.DISABLED -> {
                    TextButton(onClick = openDeviceLocationSettings) { Text("Turn on device location") }
                    if (!trip.ownsLocation && diagnostics.active) {
                        TextButton(onClick = stopDiagnostics) { Text("Stop location display") }
                    }
                }
                trip.ownsLocation -> Unit
                diagnostics.active -> TextButton(onClick = stopDiagnostics) { Text("Stop location display") }
                else -> TextButton(onClick = enableLocation) { Text("Show my location") }
            }
        }
    }
}

@Composable
private fun OnlineMap(
    location: MapLocation, interactive: Boolean, activeTrip: Boolean, destination: Destination?, route: RouteOption?,
    pins: List<ContextPin>, viewport: HomeViewport,
    latestLocation: () -> MapLocation,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val camera = viewport.camera
    val policy = viewport.policy
    LaunchedEffect(camera) {
        snapshotFlow { camera.isMoving && camera.cameraMoveStartedReason == CameraMoveStartedReason.GESTURE }
            .collect { gesture -> if (gesture) policy.browse() }
    }
    var retry by remember { mutableIntStateOf(0) }
    key(retry) {
        val sdkAvailable = remember(context) {
            try {
                GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS &&
                    MapsInitializer.initialize(context) == ConnectionResult.SUCCESS
            } catch (_: RuntimeException) {
                false
            }
        }
        var load by remember { mutableStateOf(MapLoad.LOADING) }
        if (!sdkAvailable || load == MapLoad.UNAVAILABLE) {
            MapMessage(
                if (sdkAvailable) "Map unavailable. Tiles could not load." else "Map unavailable. Check Google Play services.",
                actionLabel = "Retry map",
                action = if (interactive) ({ retry += 1 }) else null,
            )
        } else {
            LaunchedEffect(lifecycle) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    if (load == MapLoad.LOADING) {
                        delay(MAP_LOAD_TIMEOUT_MILLIS)
                        load = load.update(rendered = false)
                    }
                }
            }
            val ready = load == MapLoad.READY
            val routePoints = remember(route) { route?.points.orEmpty().map { LatLng(it.latitude, it.longitude) } }
            val routeBounds = remember(routePoints) {
                routePoints.takeIf { it.size > 1 }?.let { points ->
                    LatLngBounds.builder().apply { points.forEach { include(it) } }.build()
                }
            }
            val frame = routeBounds ?: destination?.location
            LaunchedEffect(ready, activeTrip, frame, location.fix, interactive, viewport.following) {
                if (!ready) return@LaunchedEffect
                if (policy.acceptFrame(frame, activeTrip && routeBounds == null)) {
                    when (frame) {
                        is LatLngBounds -> camera.move(CameraUpdateFactory.newLatLngBounds(frame, 48))
                        is com.blindcurve.app.domain.GeoPoint -> camera.position =
                            CameraPosition.fromLatLngZoom(LatLng(frame.latitude, frame.longitude), 13f)
                    }
                    return@LaunchedEffect
                }
                if (interactive && camera.isMoving && camera.cameraMoveStartedReason == CameraMoveStartedReason.GESTURE) {
                    policy.browse()
                    return@LaunchedEffect
                }
                val latest = latestLocation()
                val point = latest.fix?.position
                val coordinates = point?.let { LatLng(it.latitude, it.longitude) }
                val keepInView = activeTrip && !interactive && coordinates != null &&
                    camera.projection?.visibleRegion?.latLngBounds?.contains(coordinates) == false
                when (policy.location(point, keepInView)) {
                    LocationCameraAction.INITIALIZE -> if (coordinates != null) {
                        camera.position = CameraPosition.fromLatLngZoom(coordinates, latest.recenterZoom)
                    }
                    LocationCameraAction.FOLLOW -> if (coordinates != null && camera.position.target != coordinates) {
                        camera.move(CameraUpdateFactory.newLatLng(coordinates))
                    }
                    LocationCameraAction.HOLD -> Unit
                }
            }
            val gesturesEnabled = ready && interactive
            val accuracy = location.accuracyMeters
            val dotColor = MaterialTheme.colorScheme.primary
            Box(Modifier.fillMaxSize()) {
                GoogleMap(
                    modifier = Modifier.fillMaxSize(),
                    contentDescription = stringResource(R.string.home_map_accessibility_label, stringResource(R.string.app_name)),
                    cameraPositionState = camera,
                    googleMapOptionsFactory = { GoogleMapOptions().mapColorScheme(MapColorScheme.FOLLOW_SYSTEM) },
                    properties = MapProperties(isMyLocationEnabled = false),
                    uiSettings = MapUiSettings(
                        mapToolbarEnabled = false,
                        myLocationButtonEnabled = false,
                        scrollGesturesEnabled = gesturesEnabled,
                        rotationGesturesEnabled = false,
                        tiltGesturesEnabled = false,
                        zoomGesturesEnabled = gesturesEnabled,
                        zoomControlsEnabled = gesturesEnabled,
                    ),
                    onMapLoaded = { load = load.update(rendered = true) },
                ) {
                    if (ready && routePoints.isNotEmpty()) {
                        Polyline(points = routePoints, color = dotColor, width = 10f, zIndex = 1f)
                    }
                    if (ready && destination != null) Marker(
                        state = rememberUpdatedMarkerState(LatLng(destination.location.latitude, destination.location.longitude)),
                        title = "Destination",
                        onClick = { !interactive },
                    )
                    if (ready) pins.distinct().forEach { pin ->
                        key(pin) {
                            val hue = when (pin.kind) {
                                PinKind.OWN_REPORT -> BitmapDescriptorFactory.HUE_AZURE
                                PinKind.PUBLISHED -> BitmapDescriptorFactory.HUE_ORANGE
                                PinKind.INFORMATIONAL, PinKind.BLIND_CURVE -> BitmapDescriptorFactory.HUE_VIOLET
                            }
                            Marker(
                                state = rememberUpdatedMarkerState(LatLng(pin.position.latitude, pin.position.longitude)),
                                title = pin.title,
                                snippet = pin.detail,
                                icon = BitmapDescriptorFactory.defaultMarker(hue),
                                onClick = { !interactive },
                            )
                        }
                    }
                    if (ready) location.fix?.position?.let { position ->
                        val center = LatLng(position.latitude, position.longitude)
                        if (accuracy != null) Circle(
                            center = center,
                            radius = accuracy.toDouble(),
                            strokeColor = dotColor,
                            strokeWidth = 2f,
                            fillColor = dotColor.copy(alpha = 0.20f),
                        )
                        Marker(
                            state = rememberUpdatedMarkerState(position = center),
                            title = "Current location",
                            onClick = { true },
                        )
                    }
                }
                if (!ready) {
                    MapMessage("Loading Google Maps")
                } else if (interactive) {
                    Surface(
                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Column {
                        TextButton(
                            enabled = location.fix != null,
                            onClick = {
                                val latest = latestLocation()
                                val position = latest.fix?.position
                                if (position != null && policy.recenter(position)) {
                                    camera.position = CameraPosition.fromLatLngZoom(
                                        LatLng(position.latitude, position.longitude), latest.recenterZoom,
                                    )
                                }
                            },
                        ) { Text("Recenter") }
                        TextButton(onClick = {
                            if (viewport.following) policy.browse()
                            else latestLocation().fix?.position?.let { policy.recenter(it) }
                        }, enabled = viewport.following || location.fix != null) {
                            Text(if (viewport.following) "Pause follow" else "Follow location")
                        }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MapMessage(message: String, actionLabel: String = "", action: (() -> Unit)? = null) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceVariant) {
        Box(contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier.padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(message, textAlign = TextAlign.Center)
                if (action != null) TextButton(onClick = action) { Text(actionLabel) }
            }
        }
    }
}
