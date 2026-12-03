package com.blindcurve.app.ui

import android.os.SystemClock
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blindcurve.app.domain.TripState
import com.blindcurve.app.domain.encounter.EncounterKind
import com.blindcurve.app.domain.encounter.SignedBenchPeer
import com.blindcurve.app.platform.TripRuntime
import kotlin.math.roundToInt

@Composable
internal fun SyntheticEncounterDemo(trip: TripState, start: () -> Unit, stop: () -> Unit) {
    if (!remember { SignedBenchPeer.platformAvailable() }) {
        Text("Synthetic encounter unavailable. Ed25519 verification is unavailable on this device.")
        return
    }
    val encounter by TripRuntime.syntheticEncounter.collectAsStateWithLifecycle()
    val peer by TripRuntime.syntheticPeerDiagnostics.collectAsStateWithLifecycle()
    if (!trip.ownsLocation) {
        TextButton(onClick = start) { Text("Run signed synthetic encounter") }
        return
    }
    TextButton(onClick = stop) { Text("Stop demonstration") }
    val result = encounter
    if (trip.tracking && result?.kind == EncounterKind.ONCOMING && SystemClock.elapsedRealtime() < result.expires) {
        Text("Synthetic advisory active. Possible encounter in ${(result.time * 1000).roundToInt()} ms at station ${result.station.roundToInt()} m.")
    } else {
        Text("Synthetic peer evidence unknown.")
    }
    peer?.let {
        Text("Synthetic replay · clock interval ${it.clockWidthMs} ms · rejected ${it.rejected} · expired ${it.expired}")
        val age = it.upperAgeMs
        if (age != null && result?.let { SystemClock.elapsedRealtime() < it.expires } == true) {
            Text("Peer acquisition age at sample: at most $age ms")
        }
    }
}
