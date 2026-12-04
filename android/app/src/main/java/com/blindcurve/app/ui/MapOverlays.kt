package com.blindcurve.app.ui

import android.os.SystemClock
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

internal data class RouteDisplay(val options: List<RouteOption>, val startedAt: Long, val selected: Int = 0)

@OptIn(ExperimentalLayoutApi::class)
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
    var showOptions by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(destination.title, style = MaterialTheme.typography.titleSmall)
        if (route != null) {
            Text("${(route.meters / 1000.0).display(1, " km")}, about ${(route.seconds + 59) / 60} min")
        }
        GoogleMapsAttribution()
        if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)
        Text(
            "Calculating sends your current location and destination to Phadi Maps and Google Maps.",
            style = MaterialTheme.typography.bodySmall,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = calculate, enabled = canRequest) {
                Text(if (route == null) "Calculate route" else "Recalculate")
            }
            if (optionCount > 1) Box {
                TextButton(onClick = { showOptions = true }) { Text("Route ${option + 1} of $optionCount") }
                DropdownMenu(expanded = showOptions, onDismissRequest = { showOptions = false }) {
                    repeat(optionCount) { index ->
                        DropdownMenuItem(
                            text = { Text("Route ${index + 1}") },
                            enabled = index != option,
                            onClick = {
                                select(index)
                                showOptions = false
                            },
                        )
                    }
                }
            }
            TextButton(onClick = clear) { Text("Clear") }
        }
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
