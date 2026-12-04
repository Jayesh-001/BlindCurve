package com.blindcurve.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.min

internal val StudyKind.color: Color get() = when (this) {
    StudyKind.WITHHELD -> Color(0xFF747985)
    StudyKind.BEND -> Color(0xFF008275)
    StudyKind.HAIRPIN -> Color(0xFFB12773)
}

@Composable
internal fun StudyAreaPanel(
    enabled: Boolean,
    area: StudyArea?,
    failed: Boolean,
    toggle: (() -> Unit)?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (toggle != null) TextButton(onClick = toggle) {
            Text(if (enabled) "Hide study area" else "Show Dehradun–Mussoorie study area")
        }
        if (!enabled) return@Column
        if (area == null) {
            Text(if (failed) "Study area unavailable in this build." else "Loading study area.")
            return@Column
        }
        Text("Dehradun–Mussoorie study sample", style = MaterialTheme.typography.titleMedium)
        Text("Independent study area · Coverage incomplete")
        for (kind in StudyKind.entries.reversed()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(24.dp, 12.dp)) {
                    drawLine(kind.color, Offset(0f, center.y), Offset(size.width, center.y), 3.dp.toPx(),
                        pathEffect = if (kind == StudyKind.WITHHELD)
                            PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())) else null)
                }
                Text("${kind.label} · ${area.count(kind)}")
            }
        }
        StudySchematic(area)
        val links = LocalUriHandler.current
        if (toggle == null) Text("© OpenStreetMap contributors · ODbL", style = MaterialTheme.typography.bodySmall)
        else TextButton(onClick = { links.openUri("https://www.openstreetmap.org/copyright") }) {
            Text("© OpenStreetMap contributors · ODbL", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun StudySchematic(area: StudyArea) {
    Canvas(
        Modifier.fillMaxWidth().height(180.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
            .semantics { contentDescription = "Independent geometry schematic, available offline" },
    ) {
        val margin = 12.dp.toPx()
        val latitude = area.northEast.latitude - area.southWest.latitude
        val longitudeScale = cos(Math.toRadians((area.northEast.latitude + area.southWest.latitude) / 2))
        val longitude = (area.northEast.longitude - area.southWest.longitude) * longitudeScale
        val scale = min((size.width - 2 * margin) / longitude, (size.height - 2 * margin) / latitude)
        if (scale <= 0) return@Canvas
        val left = (size.width - longitude * scale) / 2
        val top = (size.height - latitude * scale) / 2
        val dashed = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx()))
        for (line in area.lines) {
            val path = Path()
            line.points.forEachIndexed { index, point ->
                val x = (left + (point.longitude - area.southWest.longitude) * longitudeScale * scale).toFloat()
                val y = (top + (area.northEast.latitude - point.latitude) * scale).toFloat()
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, line.kind.color, style = Stroke(
                width = if (line.kind == StudyKind.WITHHELD) 1.5.dp.toPx() else 3.dp.toPx(),
                pathEffect = dashed.takeIf { line.kind == StudyKind.WITHHELD },
            ))
        }
    }
}
