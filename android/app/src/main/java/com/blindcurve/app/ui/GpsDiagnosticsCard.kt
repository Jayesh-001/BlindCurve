package com.blindcurve.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.blindcurve.app.domain.GpsDiagnostics
import com.blindcurve.app.domain.GpsStatus
import java.util.Locale

@Composable
internal fun GpsDiagnosticsCard(gps: GpsDiagnostics, openDeviceLocationSettings: () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("GPS diagnostics", style = MaterialTheme.typography.titleMedium)
            Text(gps.status.label())
            val fix = gps.fix
            Text("Latitude: ${fix?.position?.latitude.display(6)}")
            Text("Longitude: ${fix?.position?.longitude.display(6)}")
            Text("Speed: ${fix?.speedKilometersPerHour.display(1, " km/h")}")
            Text("Horizontal accuracy: ${fix?.horizontalAccuracyMeters.display(1, " m")}")
            Text("Travel bearing: ${fix?.travelBearingDegrees.display(1, "°")}")
            Text("Fix age: ${gps.fixAgeMillis?.div(1_000.0).display(1, " s")}")
            Text("Received update rate: ${gps.updatesPerSecond.display(2, " Hz")}")
            if (gps.status == GpsStatus.DISABLED) {
                TextButton(onClick = openDeviceLocationSettings) { Text("Device location settings") }
            }
        }
    }
}

internal fun Number?.display(decimals: Int, unit: String = ""): String =
    if (this == null) "Unknown" else String.format(Locale.getDefault(), "%.${decimals}f%s", toDouble(), unit)

internal fun GpsStatus.label(): String = when (this) {
    GpsStatus.STOPPED -> "GPS unavailable · diagnostics off"
    GpsStatus.WAITING -> "Waiting for a fresh location fix"
    GpsStatus.AVAILABLE -> "Location available"
    GpsStatus.APPROXIMATE -> "Location degraded · approximate permission"
    GpsStatus.POOR_ACCURACY -> "Location degraded · weak or unknown accuracy"
    GpsStatus.MOCK -> "Location degraded · mock fix"
    GpsStatus.CACHED -> "Waiting for a fresh fix · cached location ignored"
    GpsStatus.STALE -> "Location degraded · fix expired"
    GpsStatus.MISSING -> "Location unavailable · no fresh observations"
    GpsStatus.DISABLED -> "Location unavailable · device location is off"
    GpsStatus.PROVIDER_UNAVAILABLE -> "Location provider unavailable"
    GpsStatus.PERMISSION_CHANGED -> "Location permission changed · diagnostics stopped"
}
