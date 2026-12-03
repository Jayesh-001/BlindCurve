package com.blindcurve.app.ui

import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blindcurve.app.domain.LocationAccess
import com.blindcurve.app.domain.TripState
import com.blindcurve.app.remote.AccountSession
import com.blindcurve.app.remote.MqttBenchRuntime
import com.blindcurve.app.remote.MqttBenchStatus
import com.blindcurve.app.remote.benchId
import com.blindcurve.app.remote.benchKey

@Composable
internal fun MqttBenchSettings(
    runtime: MqttBenchRuntime,
    account: AccountSession,
    trip: TripState,
    locationAccess: LocationAccess,
) {
    val state by account.state.collectAsStateWithLifecycle()
    val status by runtime.status.collectAsStateWithLifecycle()
    var scope by remember(trip.id, state.generation) { mutableStateOf("") }
    var invitation by remember(trip.id, state.generation) { mutableStateOf("") }
    var publicKey by remember(trip.id, state.generation) { mutableStateOf("") }
    HorizontalDivider()
    Text("Developer · MQTT bench", style = MaterialTheme.typography.titleMedium)
    if (!runtime.configured) {
        Text("MQTT bench unavailable. A debug CA and backend are required.")
        return
    }
    Text(status.label)
    Text("Eligible peer evidence unknown.")
    val tripId = trip.id
    if (tripId == null || !trip.tracking || state.profile == null || locationAccess != LocationAccess.PRECISE) {
        Text("Sign in and start a trip with precise location access to join an invited bench session.")
        return
    }
    if (status == MqttBenchStatus.DISCONNECTED) {
        Text("Join only while safely stationary. This bench connection does not share phone location.")
        OutlinedTextField(scope, { scope = it.trim().take(32) }, label = { Text("Bench scope") }, singleLine = true)
        OutlinedTextField(invitation, { invitation = it.trim().take(64) }, label = { Text("Bench invitation") },
            visualTransformation = PasswordVisualTransformation(), singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
        OutlinedTextField(publicKey, { publicKey = it.trim().take(64) },
            label = { Text("Receiver public key") }, singleLine = true)
        Button(
            enabled = benchId.matches(scope) && benchKey.matches(invitation) && benchKey.matches(publicKey),
            onClick = {
                if (runtime.allow(tripId, scope, invitation, publicKey)) {
                    scope = ""
                    invitation = ""
                    publicKey = ""
                }
            },
        ) { Text("Allow bench connection for this trip") }
    } else {
        TextButton(onClick = { runtime.stop(tripId) }) { Text("Withdraw bench consent") }
    }
}
