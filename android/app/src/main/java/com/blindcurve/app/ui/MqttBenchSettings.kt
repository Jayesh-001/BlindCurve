package com.blindcurve.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blindcurve.app.domain.TripState
import com.blindcurve.app.remote.AccountLease
import com.blindcurve.app.remote.AccountSession
import com.blindcurve.app.remote.MqttBenchRuntime
import com.blindcurve.app.remote.MqttBenchStatus
import com.blindcurve.app.remote.MqttBenchView

private fun MqttBenchStatus.connectionLabel(): String = when (this) {
    MqttBenchStatus.CONNECTING -> "Connecting"
    MqttBenchStatus.AUTHENTICATED -> "Connected"
    MqttBenchStatus.RECONNECTING -> "Reconnecting"
    else -> "Disconnected"
}

internal fun MqttBenchView.summary(): String =
    "Synthetic MQTT: ${status.connectionLabel()}. Fresh peers: $freshPeers."

internal fun MqttBenchView.showsEncounter(now: Long): Boolean = active && now < encounterUntil

internal fun MqttBenchView.encounterStatus(now: Long): String = when {
    showsEncounter(now) -> "Potential oncoming vehicle. Experimental bench."
    now < freshUntil -> "Monitoring participating peer. Other traffic unknown."
    status == MqttBenchStatus.AUTHENTICATED -> "Waiting for peer observations. Traffic unknown."
    else -> "Traffic unknown."
}

internal fun MqttBenchView.forTrip(trip: TripState, currentLease: AccountLease?): MqttBenchView =
    if (trip.tracking && !trip.synthetic && trip.id != null && trip.id == tripId &&
        currentLease != null && currentLease == lease
    ) this else MqttBenchView()

@Composable
internal fun BenchWarning(view: MqttBenchView, now: Long) {
    if (!view.showsEncounter(now)) return
    Surface(
        Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Text(
            view.encounterStatus(now),
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            color = MaterialTheme.colorScheme.onErrorContainer,
            style = MaterialTheme.typography.titleSmall,
        )
    }
}

@Composable
internal fun TripCommunication(view: MqttBenchView, now: Long) {
    val freshPeers = view.freshPeers.takeIf { now < view.freshUntil } ?: 0
    Text("MQTT ${view.status.connectionLabel()}. Fresh bench peers: $freshPeers.", style = MaterialTheme.typography.bodySmall)
    if (!view.showsEncounter(now)) {
        val status = if (freshPeers == 0 && view.status != MqttBenchStatus.AUTHENTICATED) {
            "Peer observations unavailable. Traffic unknown."
        } else view.encounterStatus(now)
        Text(status, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun MqttBenchSettings(runtime: MqttBenchRuntime, account: AccountSession, trip: TripState, lanHost: String?) {
    val currentView by runtime.view.collectAsStateWithLifecycle()
    val signedIn by account.state.collectAsStateWithLifecycle()
    val view = currentView.forTrip(trip, signedIn.profile?.let { AccountLease(it.id, signedIn.generation) })
    var code by remember(trip.id, signedIn.generation) { mutableStateOf("") }
    HorizontalDivider()
    Text("Vehicle communication diagnostics", style = MaterialTheme.typography.titleMedium)
    val endpoints = lanHost?.let(com.blindcurve.app.remote.LanEndpoints::fromHost)
    Text("REST: ${endpoints?.https ?: com.blindcurve.app.BuildConfig.BC_BACKEND_URL}")
    if (endpoints != null) Text("MQTT: ${endpoints.mqtt}")
    Text("MQTT uses the laptop TLS listener for LAN builds. Check Wi-Fi and the certificate if pairing fails.")
    Text(view.summary())
    Text(view.encounterStatus(android.os.SystemClock.elapsedRealtime()))
    val tripId = trip.id
    when {
        !runtime.configured -> Text("Debug broker trust and Ed25519 support are required.")
        tripId == null || !trip.tracking || trip.synthetic || signedIn.profile == null ->
            Text("Sign in and start a trip while stationary to test synthetic communication.")
        view.active || view.status != MqttBenchStatus.DISCONNECTED -> {
            Text(view.status.label)
            view.invitation?.let { invitation ->
                Text("Enter this one-time code on the second signed-in device.")
                SelectionContainer { Text(invitation) }
            }
            TextButton(onClick = { runtime.stop(tripId) }) { Text(if (view.active) "Disconnect" else "Reset bench") }
        }
        else -> {
            Text("Use while stationary. Only bundled synthetic observations are shared.")
            Button(onClick = { runtime.allow(tripId) }) { Text("Create synthetic bench") }
            OutlinedTextField(code, { code = it.trim().take(97) }, label = { Text("Pairing code") },
                modifier = Modifier.keepFocusedFieldVisible(),
                singleLine = true, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
            Button(enabled = code.matches(Regex("[0-9a-f]{32}:[0-9a-f]{64}")), onClick = {
                if (runtime.allow(tripId, code)) code = ""
            }) { Text("Join synthetic bench") }
        }
    }
}
