package com.blindcurve.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.blindcurve.app.remote.LanEndpoints

@Composable
internal fun LanHostSettings(host: String, tripOwnsLocation: Boolean, apply: (String) -> Boolean) {
    var input by remember(host) { mutableStateOf(host) }
    var failed by remember(host) { mutableStateOf(false) }
    val endpoints = LanEndpoints.fromHost(input)
    OutlinedTextField(
        value = input,
        onValueChange = {
            input = it.take(24)
            failed = false
        },
        modifier = Modifier.fillMaxWidth().keepFocusedFieldVisible(),
        singleLine = true,
        enabled = !tripOwnsLocation,
        isError = endpoints == null || failed,
        label = { Text("Laptop hotspot IPv4") },
        supportingText = {
            Text(when {
                tripOwnsLocation -> "End the trip to change the address."
                endpoints == null -> "Enter a private IPv4 address, for example 192.168.137.1."
                failed -> "The address could not be saved. Try again."
                else -> "HTTPS and MQTT use this address. Sign in again if prompted."
            })
        },
    )
    TextButton(
        enabled = !tripOwnsLocation && endpoints != null && endpoints.host != host,
        onClick = { failed = endpoints?.let { !apply(it.host) } ?: true },
    ) { Text("Apply laptop address") }
}
