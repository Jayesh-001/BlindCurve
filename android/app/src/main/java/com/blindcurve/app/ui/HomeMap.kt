package com.blindcurve.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.blindcurve.app.BuildConfig
import com.blindcurve.app.R
import com.blindcurve.app.domain.GeoPoint
import com.blindcurve.app.domain.GpsDiagnostics
import com.blindcurve.app.domain.GpsStatus
import com.blindcurve.app.domain.InternetStatus
import com.blindcurve.app.domain.LocationAccess
import com.blindcurve.app.domain.TripState
import com.blindcurve.app.remote.BlindCurveMark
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
import com.google.maps.android.compose.MapType
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberUpdatedMarkerState
import kotlinx.coroutines.delay

private const val MAP_LOAD_TIMEOUT_MILLIS = 15_000L

internal class HomeViewport {
    val camera = CameraPositionState(CameraPosition.fromLatLngZoom(LatLng(23.0, 79.0), 4f))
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
    draft: CurveMarkDraft?,
    viewport: HomeViewport,
    destination: Destination?,
    route: RouteOption?,
    curves: BlindCurveLayer?,
    location: MapLocation,
    modifier: Modifier = Modifier,
) {
    val synthetic = trip.synthetic && trip.ownsLocation
    val interactive = ordinaryMapInteraction(trip)
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        val availability = mapAvailability(BuildConfig.BC_MAPS_CONFIGURED, internet, synthetic)
        val online = availability == MapAvailability.AVAILABLE
        val latestLocation by rememberUpdatedState<() -> MapLocation> {
            mapLocation(access, diagnostics, trip, SystemClock.elapsedRealtimeNanos())
        }
        val readLatestLocation = remember { { latestLocation() } }
        when {
            availability.canRender(!curves?.marks.isNullOrEmpty()) -> {
                HomeMapRenderer(
                    location.fix?.position, location.accuracyMeters, interactive, trip.ownsLocation,
                    destination.takeIf { online }, route,
                    curves?.marks.orEmpty(), viewport, online, draft, readLatestLocation,
                )
            }
            availability == MapAvailability.DISABLED -> MapMessage("Map paused during the synthetic demonstration")
            availability == MapAvailability.UNCONFIGURED -> MapMessage("Map unavailable in this build")
            availability == MapAvailability.CHECKING -> MapMessage("Checking map connection")
            else -> MapMessage("Map unavailable. Internet connection could not be verified.")
        }
    }
}

@Composable
internal fun NearbyCurveSummary(curves: BlindCurveLayer?, location: MapLocation) {
    if (curves != null) {
        val origin = location.fix?.position
        val nearby = remember(curves.marks, origin) { origin?.let { nearbyBlindCurves(curves.marks, it) } }
        Text(
            when {
                nearby == null -> "Nearby curve count needs a current location."
                nearby == 1 -> "1 saved blind curve within about 1 km."
                else -> "$nearby saved blind curves within about 1 km."
            },
            style = MaterialTheme.typography.bodySmall,
        )
        if (curves.cached) Text("Showing cached community marks.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun HomeLocationControls(
    location: MapLocation,
    tripOwnsLocation: Boolean,
    diagnosticsActive: Boolean,
    enableLocation: () -> Unit,
    stopDiagnostics: () -> Unit,
    openDeviceLocationSettings: () -> Unit,
) {
    if (location.status == GpsStatus.DISABLED) {
        TextButton(onClick = openDeviceLocationSettings) { Text("Turn on device location") }
    }
    if (!tripOwnsLocation) {
        when {
            diagnosticsActive -> TextButton(onClick = stopDiagnostics) { Text("Stop location display") }
            location.status != GpsStatus.DISABLED -> TextButton(onClick = enableLocation) { Text("Show my location") }
        }
        if (diagnosticsActive && location.fix == null && location.status != GpsStatus.DISABLED) {
            Text(location.status.label(), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun HomeMapRenderer(
    locationPoint: GeoPoint?, accuracy: Float?, interactive: Boolean, activeTrip: Boolean,
    destination: Destination?, route: RouteOption?,
    marks: List<BlindCurveMark>, viewport: HomeViewport, online: Boolean, draft: CurveMarkDraft?,
    latestLocation: () -> MapLocation,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val camera = viewport.camera
    val policy = viewport.policy
    var selectedMarkId by remember { mutableStateOf<String?>(null) }
    if (draft == null) marks.firstOrNull { it.id == selectedMarkId }?.let { mark ->
        AlertDialog(
            onDismissRequest = { selectedMarkId = null },
            title = { Text("Community blind curve") },
            text = {
                Text("Latitude ${mark.point.latitude.display(6)}, longitude ${mark.point.longitude.display(6)}. " +
                    "The 75 m circle highlights the saved mark. Curve geometry and road conditions are unverified.")
            },
            confirmButton = { TextButton(onClick = { selectedMarkId = null }) { Text("Close") } },
        )
    }
    LaunchedEffect(marks, draft) {
        if (draft != null || marks.none { it.id == selectedMarkId }) selectedMarkId = null
    }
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
        if (!sdkAvailable || (online && load == MapLoad.UNAVAILABLE)) {
            MapMessage(
                if (sdkAvailable) "Map unavailable. Tiles could not load." else "Map unavailable. Check Google Play services.",
                actionLabel = "Retry map",
                action = if (interactive) ({ retry += 1 }) else null,
            )
        } else {
            LaunchedEffect(lifecycle, online) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    if (online && load == MapLoad.LOADING) {
                        delay(MAP_LOAD_TIMEOUT_MILLIS)
                        load = load.update(rendered = false)
                    }
                }
            }
            val ready = !online || load == MapLoad.READY
            val routePoints = remember(route) { route?.points.orEmpty().map { LatLng(it.latitude, it.longitude) } }
            val routeBounds = remember(routePoints) {
                routePoints.takeIf { it.size > 1 }?.let { points ->
                    LatLngBounds.builder().apply { points.forEach { include(it) } }.build()
                }
            }
            val frame = routeBounds ?: destination?.location
            LaunchedEffect(ready, activeTrip, frame, locationPoint, interactive, viewport.following, draft) {
                if (!ready) return@LaunchedEffect
                if (draft != null) {
                    policy.acceptFrame(frame, activeTrip = true)
                    return@LaunchedEffect
                }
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
            val revealPoint = draft?.revealPoint
            LaunchedEffect(ready, revealPoint) {
                if (!ready || revealPoint == null || camera.isMoving) return@LaunchedEffect
                val position = LatLng(revealPoint.latitude, revealPoint.longitude)
                if (camera.projection?.visibleRegion?.latLngBounds?.contains(position) == false) {
                    camera.move(CameraUpdateFactory.newLatLng(position))
                }
            }
            val gesturesEnabled = ready && interactive
            val dotColor = MaterialTheme.colorScheme.primary
            val hasMarks = marks.isNotEmpty()
            val resources = LocalResources.current
            val configuration = LocalConfiguration.current
            val theme = context.theme
            val curveIcon = remember(resources, configuration, theme, ready, hasMarks) {
                if (!ready || !hasMarks) null else {
                    val icon = resources.getDrawable(R.drawable.ic_blind_curve_mark, theme)
                    val bitmap = Bitmap.createBitmap(icon.intrinsicWidth, icon.intrinsicHeight, Bitmap.Config.ARGB_8888)
                    icon.setBounds(0, 0, bitmap.width, bitmap.height)
                    icon.draw(Canvas(bitmap))
                    BitmapDescriptorFactory.fromBitmap(bitmap)
                }
            }
            val properties = remember(online) {
                MapProperties(isMyLocationEnabled = false, mapType = if (online) MapType.NORMAL else MapType.NONE)
            }
            val settings = remember(gesturesEnabled) {
                MapUiSettings(
                    mapToolbarEnabled = false,
                    myLocationButtonEnabled = false,
                    scrollGesturesEnabled = gesturesEnabled,
                    rotationGesturesEnabled = false,
                    tiltGesturesEnabled = false,
                    zoomGesturesEnabled = gesturesEnabled,
                    zoomControlsEnabled = gesturesEnabled,
                )
            }
            Box(Modifier.fillMaxSize()) {
                GoogleMap(
                    modifier = Modifier.fillMaxSize(),
                    contentDescription = stringResource(R.string.home_map_accessibility_label, stringResource(R.string.app_name)),
                    cameraPositionState = camera,
                    googleMapOptionsFactory = { GoogleMapOptions().mapColorScheme(MapColorScheme.FOLLOW_SYSTEM) },
                    properties = properties,
                    uiSettings = settings,
                    onMapLoaded = { if (online) load = load.update(rendered = true) },
                    onMapClick = { point ->
                        if (ready && online) draft?.select(GeoPoint(point.latitude, point.longitude))
                    },
                ) {
                    if (ready && routePoints.isNotEmpty()) {
                        Polyline(points = routePoints, color = dotColor, width = 10f, zIndex = 1f)
                    }
                    if (ready && destination != null) Marker(
                        state = rememberUpdatedMarkerState(LatLng(destination.location.latitude, destination.location.longitude)),
                        title = "Destination",
                        onClick = { marker ->
                            if (draft != null) draft.select(GeoPoint(marker.position.latitude, marker.position.longitude))
                            draft != null || !interactive
                        },
                    )
                    if (ready) marks.forEach { mark ->
                        key(mark.id) {
                            val center = remember(mark.point) { LatLng(mark.point.latitude, mark.point.longitude) }
                            Circle(
                                center = center,
                                radius = BLIND_CURVE_ZONE_METERS,
                                strokeColor = Color(0xFFC47B0D).copy(alpha = 0.55f),
                                strokeWidth = 2f,
                                fillColor = Color(0xFFFFB533).copy(alpha = 0.14f),
                            )
                            Marker(
                                state = rememberUpdatedMarkerState(center),
                                title = "Community blind curve",
                                icon = curveIcon,
                                anchor = androidx.compose.ui.geometry.Offset(0.5f, 0.5f),
                                zIndex = 1f,
                                onClick = {
                                    if (draft != null && online) draft.select(mark.point)
                                    else if (draft == null && interactive) selectedMarkId = mark.id
                                    true
                                },
                            )
                        }
                    }
                    if (ready) locationPoint?.let { position ->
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
                            onClick = {
                                if (online) draft?.select(position)
                                true
                            },
                        )
                    }
                    if (ready) draft?.coordinates?.point?.let { point ->
                        Marker(
                            state = rememberUpdatedMarkerState(LatLng(point.latitude, point.longitude)),
                            title = "Selected blind curve",
                            zIndex = 2f,
                            onClick = { true },
                        )
                    }
                }
                if (!ready) {
                    MapMessage("Loading Google Maps")
                } else if (interactive) {
                    if (!online) Surface(
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text("Offline markers only", Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                    }
                    if (draft == null) Surface(
                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Column {
                        TextButton(
                            enabled = locationPoint != null,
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
                        }, enabled = viewport.following || locationPoint != null) {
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
