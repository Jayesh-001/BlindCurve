package com.blindcurve.app.ui

import android.os.SystemClock
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

internal data class RouteDisplay(val options: List<RouteOption>, val startedAt: Long, val selected: Int = 0)

@Composable
internal fun RouteControls(
    destination: Destination,
    route: RouteOption?,
    optionCount: Int,
    option: Int,
    status: String,
    canRequest: Boolean,
    calculate: () -> Unit,
    select: (Int) -> Unit,
    clear: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(destination.title)
        GoogleMapsAttribution()
        if (route != null) {
            Text("${(route.meters / 1000.0).display(1, " km")} · about ${(route.seconds + 59) / 60} min")
        }
        if (status.isNotEmpty()) Text(status)
        if (optionCount > 1) {
            repeat(optionCount) { index ->
                TextButton(onClick = { select(index) }, enabled = index != option) { Text("Route ${index + 1}") }
            }
        }
        Text("Calculating sends your current location and destination to the Phadi Maps backend and Google Maps.")
        Button(onClick = calculate, enabled = canRequest) {
            Text(if (route == null) "Calculate from my location" else "Recalculate from my location")
        }
        TextButton(onClick = clear) { Text("Clear route") }
    }
}

@Composable
internal fun GoogleMapsAttribution() {
    Text(
        "Google Maps", maxLines = 1, softWrap = false, fontSize = 12.sp,
        color = if (isSystemInDarkTheme()) Color.White else Color(0xFF1F1F1F),
    )
}

@Composable
internal fun elapsedTick(): Long {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            delay(1_000)
        }
    }
    return maxOf(now, SystemClock.elapsedRealtime())
}
