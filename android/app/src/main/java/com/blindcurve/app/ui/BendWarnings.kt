package com.blindcurve.app.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blindcurve.app.domain.LocationFix
import com.blindcurve.app.domain.bend.AudioAvailability
import com.blindcurve.app.domain.bend.BendContext
import com.blindcurve.app.domain.bend.WARNING_FIX_AGE_NANOS
import com.blindcurve.app.domain.bend.WarningSession
import com.blindcurve.app.domain.bend.WarningView
import com.blindcurve.app.platform.BendHazardRepository
import com.blindcurve.app.platform.OfflineAdvisoryAudio
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

@Composable
internal fun WarningPanel(view: WarningView) {
    val deadline = view.expiresAtNanos
    var expired by remember(deadline) { mutableStateOf(false) }
    var pausedAt by remember { mutableStateOf<Long?>(null) }
    LifecycleResumeEffect(Unit) {
        onPauseOrDispose { pausedAt = SystemClock.elapsedRealtimeNanos() }
    }
    LaunchedEffect(deadline) {
        if (deadline != null) {
            val remaining = deadline - SystemClock.elapsedRealtimeNanos()
            if (remaining > 0) delay((remaining + 999_999) / 1_000_000)
            expired = true
        }
    }
    val predatesPause = deadline != null && pausedAt?.let { deadline - WARNING_FIX_AGE_NANOS < it } == true
    val current = if (expired || predatesPause || (deadline != null && SystemClock.elapsedRealtimeNanos() >= deadline)) {
        BendContext.LOCATION_UNCERTAIN
    } else view.context
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Blind-turn advisories", style = MaterialTheme.typography.titleMedium)
            Text(if (view.hazardDataAvailable) "Offline hazard data loaded" else "Offline hazard data unavailable")
            Text(when (current) {
                BendContext.AHEAD -> "Blind turn ahead. Slow down and proceed cautiously."
                BendContext.IN_BEND -> "In a mapped blind bend. Proceed cautiously."
                BendContext.BOUNDARY_UNCERTAIN -> "Blind-bend boundary uncertain"
                BendContext.LOCATION_UNCERTAIN -> "Location or route uncertain"
                BendContext.NO_ADVISORY -> "No current advisory. Other hazards unknown."
                BendContext.NO_DATA -> "Hazards unknown"
            })
            Text(when (view.audio) {
                AudioAvailability.IDLE -> "Audio idle"
                AudioAvailability.INITIALIZING -> "Preparing offline speech"
                AudioAvailability.READY -> "Audio available"
                AudioAvailability.SILENCED -> "Audio silenced by phone settings"
                AudioAvailability.FOCUS_DENIED -> "Audio focus unavailable"
                AudioAvailability.PLAYBACK_ERROR -> "Audio playback failed"
                AudioAvailability.UNAVAILABLE -> "Offline speech unavailable"
            })
        }
    }
}

@Composable
internal fun SyntheticBendDemo() {
    val app = LocalContext.current.applicationContext
    var running by remember { mutableStateOf(false) }
    var unavailable by remember { mutableStateOf(false) }
    var activeSession by remember { mutableStateOf<WarningSession?>(null) }
    val output = remember { MutableStateFlow(WarningView()) }
    val view by output.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        onPauseOrDispose {
            running = false
            activeSession?.close()
        }
    }
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        val fixture = BendHazardRepository(app).forDemo()
        val road = fixture?.roads?.singleOrNull()
        if (road == null) {
            unavailable = true
            running = false
            return@LaunchedEffect
        }
        unavailable = false
        val simulation = WarningSession(fixture, OfflineAdvisoryAudio(app), SystemClock::elapsedRealtimeNanos, output)
        activeSession = simulation
        try {
            while (output.value.audio == AudioAvailability.INITIALIZING) {
                delay(100)
                simulation.tick()
            }
            for (station in 30..170 step 10) {
                simulation.observe(LocationFix(
                    road.geographicAt(station.toDouble()), 1f, SystemClock.elapsedRealtimeNanos(),
                    speedMetersPerSecond = 12f, speedAccuracyMetersPerSecond = 0.25f,
                ))
                repeat(8) {
                    delay(100)
                    simulation.tick()
                }
            }
            repeat(18) {
                delay(100)
                simulation.tick()
            }
        } finally {
            simulation.close()
            activeSession = null
            running = false
        }
    }
    Text("Developer demo · synthetic location", style = MaterialTheme.typography.titleMedium)
    Text("Use while stationary. Replays a modeled hairpin separately from live trips.")
    Button(onClick = {
        if (running) activeSession?.close()
        running = !running
    }) { Text(if (running) "Stop synthetic demo" else "Run synthetic demo") }
    if (unavailable) Text("Synthetic fixture unavailable")
    if (running) WarningPanel(view)
}
