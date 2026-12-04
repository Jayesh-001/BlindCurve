package com.blindcurve.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.blindcurve.app.R
import com.blindcurve.app.domain.LocationAccess
import com.blindcurve.app.domain.TripEndReason
import com.blindcurve.app.domain.TripState
import com.blindcurve.app.domain.TripStatus
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TripControls(
    trip: TripState,
    access: LocationAccess,
    speedMetersPerSecond: Float?,
    notificationsVisible: Boolean,
    start: () -> Unit,
    end: () -> Unit,
    openPermissionSettings: () -> Unit,
) {
    if (trip.status != TripStatus.IDLE) {
        Text(trip.heading(), style = MaterialTheme.typography.titleSmall)
        if (trip.startedAtNanos != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (trip.tracking) {
                    val speed = speedMetersPerSecond?.takeIf { it.isFinite() && it >= 0f }
                    Text(speed?.let { "Speed ${(it * 3.6).display(0, " km/h")}" } ?: "Speed unavailable")
                }
                Text("Elapsed ${duration(trip.elapsedMillis)}")
                Text("Distance ${(trip.estimatedDistanceMeters / 1_000).display(2, " km")}")
            }
        }
        if (trip.tracking && !notificationsVisible) {
            Text(stringResource(R.string.trip_notifications_off, stringResource(R.string.app_name)))
        }
    }
    when {
        trip.status == TripStatus.STOPPING -> Unit
        trip.ownsLocation -> Button(onClick = end, modifier = Modifier.fillMaxWidth()) { Text("End trip") }
        access == LocationAccess.BLOCKED ->
            Button(onClick = openPermissionSettings, modifier = Modifier.fillMaxWidth()) { Text("Enable location for trips") }
        else -> Button(onClick = start, modifier = Modifier.fillMaxWidth()) { Text("Start trip") }
    }
}

private fun TripState.heading(): String = when (status) {
    TripStatus.IDLE -> "Trip idle"
    TripStatus.STARTING -> "Starting trip"
    TripStatus.ACTIVE -> "Trip active"
    TripStatus.DEGRADED -> "Trip active. Location signal is weak or unavailable"
    TripStatus.STOPPING -> "Ending trip"
    TripStatus.ENDED -> "Trip ended"
    TripStatus.FAILED -> when (endReason) {
        TripEndReason.PERMISSION_REVOKED -> "Trip stopped. location permission changed"
        TripEndReason.LOCATION_DISABLED -> "Trip could not start. device location is off"
        TripEndReason.START_FAILED -> "Trip could not start"
        TripEndReason.CLEANUP_UNCONFIRMED -> "Trip stopped. location callback cleanup unconfirmed"
        else -> "Trip interrupted. tracking stopped"
    }
}

private fun duration(milliseconds: Long): String {
    val seconds = milliseconds / 1_000
    return String.format(Locale.getDefault(), "%02d:%02d:%02d", seconds / 3_600, seconds / 60 % 60, seconds % 60)
}
