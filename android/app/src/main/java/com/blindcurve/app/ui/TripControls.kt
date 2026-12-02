package com.blindcurve.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.blindcurve.app.domain.LocationAccess
import com.blindcurve.app.domain.TripEndReason
import com.blindcurve.app.domain.TripState
import com.blindcurve.app.domain.TripStatus
import java.util.Locale

@Composable
internal fun TripControls(
    trip: TripState,
    access: LocationAccess,
    notificationsVisible: Boolean,
    start: () -> Unit,
    end: () -> Unit,
    openPermissionSettings: () -> Unit,
) {
    var confirming by remember { mutableStateOf(false) }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Start trip tracking?") },
            text = {
                Text("Start while safely parked. Location stays in memory and tracking can continue with the screen locked. After any permission prompt, return here and confirm Start trip again.")
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    start()
                }) { Text("Start trip") }
            },
        )
    }

    if (trip.status != TripStatus.IDLE) {
        OutlinedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(trip.heading(), style = MaterialTheme.typography.titleMedium)
                if (trip.startedAtNanos != null) {
                    Text("Elapsed ${duration(trip.elapsedMillis)}")
                    Text("Estimated distance ${(trip.estimatedDistanceMeters / 1_000).display(2, " km")}")
                }
                if (trip.tracking) {
                    Text(trip.gps.status.label())
                    Text("Speed ${trip.gps.fix?.speedKilometersPerHour.display(1, " km/h")}")
                    Text("Fix age ${trip.gps.fixAgeMillis?.div(1_000.0).display(1, " s")}")
                    Text("Received cadence ${trip.gps.updatesPerSecond.display(2, " Hz")}")
                    if (!notificationsVisible) Text("Trip notifications are off. End the trip in BlindCurve.")
                }
            }
        }
    }
    when {
        trip.status == TripStatus.STOPPING -> Unit
        trip.ownsLocation -> Button(onClick = end, modifier = Modifier.fillMaxWidth()) { Text("End trip") }
        access == LocationAccess.BLOCKED ->
            Button(onClick = openPermissionSettings, modifier = Modifier.fillMaxWidth()) { Text("Enable location for trips") }
        else -> Button(onClick = { confirming = true }, modifier = Modifier.fillMaxWidth()) { Text("Start trip") }
    }
}

private fun TripState.heading(): String = when (status) {
    TripStatus.IDLE -> "Trip idle"
    TripStatus.STARTING -> "Starting trip"
    TripStatus.ACTIVE -> "Trip active"
    TripStatus.DEGRADED -> "Trip active · GPS degraded or unavailable"
    TripStatus.STOPPING -> "Ending trip"
    TripStatus.ENDED -> "Trip ended"
    TripStatus.FAILED -> when (endReason) {
        TripEndReason.PERMISSION_REVOKED -> "Trip stopped · location permission changed"
        TripEndReason.LOCATION_DISABLED -> "Trip could not start · device location is off"
        TripEndReason.START_FAILED -> "Trip could not start"
        TripEndReason.CLEANUP_UNCONFIRMED -> "Trip stopped · location callback cleanup unconfirmed"
        else -> "Trip interrupted · tracking stopped"
    }
}

private fun duration(milliseconds: Long): String {
    val seconds = milliseconds / 1_000
    return String.format(Locale.getDefault(), "%02d:%02d:%02d", seconds / 3_600, seconds / 60 % 60, seconds % 60)
}
