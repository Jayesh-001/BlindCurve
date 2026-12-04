package com.blindcurve.app.ui

import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.blindcurve.app.domain.GeoPoint
import java.util.UUID
import org.json.JSONObject

private const val PAGE_SIZE = 20

internal enum class ReviewStatus(val label: String) {
    PENDING("Pending"), UNDER_REVIEW("Under review"), NEEDS_EVIDENCE("Needs evidence"),
    REVIEWED("Approved review"), REJECTED("Rejected"), WITHDRAWN("Withdrawn"), VERIFIED("Legacy verified review");

    fun decisions(): List<ReviewStatus> = when (this) {
        PENDING, NEEDS_EVIDENCE, UNDER_REVIEW -> listOf(REVIEWED, REJECTED)
        REVIEWED -> listOf(WITHDRAWN)
        REJECTED, WITHDRAWN, VERIFIED -> emptyList()
    }
}

internal data class ModerationReport(
    val id: String, val position: GeoPoint, val category: InformationalCategory, val status: ReviewStatus,
    val description: String, val feedback: String, val submittedAt: String, val observedAt: String, val revision: Int,
    val reportedAccuracy: Double?, val demoReport: Boolean = false,
) {
    companion object {
        fun decode(row: JSONObject) = ModerationReport(
            UUID.fromString(row.getString("id")).toString(),
            requireNotNull(independentPoint(row.getDouble("latitude").toString(), row.getDouble("longitude").toString())),
            InformationalCategory.valueOf(row.getString("hazardType")),
            ReviewStatus.valueOf(row.getString("status")),
            row.optString("description", "").takeUnless { row.isNull("description") }.orEmpty(),
            row.optString("reviewFeedback", "").takeUnless { row.isNull("reviewFeedback") }.orEmpty(),
            row.getString("submittedAt"), row.getString("observedAt"), row.getInt("revision"),
            if (row.isNull("horizontalAccuracyMeters")) null else row.getDouble("horizontalAccuracyMeters"),
            row.optBoolean("demoReport"),
        )
    }
}

internal fun moderationPath(status: String, category: InformationalCategory?, offset: Int): String {
    require(offset in 0..10_000)
    require(category == null || category == InformationalCategory.BLIND_TURN)
    val filter = category?.let { "&category=${it.name}" }.orEmpty()
    return "/moderation/reports?status=$status&limit=$PAGE_SIZE&offset=$offset$filter"
}

@Composable
internal fun ReportDetails(report: ModerationReport) {
    Text(report.category.label, style = MaterialTheme.typography.titleMedium)
    Text(report.status.label)
    Text("${report.position.latitude}, ${report.position.longitude}")
    Text("Submitted ${localReportTime(report.submittedAt)}")
    Text("Observed ${localReportTime(report.observedAt)}")
    report.reportedAccuracy?.let { Text("Reported location accuracy · $it m") }
    if (report.description.isNotBlank()) Text(report.description)
    Text(if (report.feedback.isBlank()) "No review feedback yet." else "Review feedback · ${report.feedback}")
}

internal fun localReportTime(raw: String, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String =
    runCatching {
        java.time.format.DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.MEDIUM,
            java.time.format.FormatStyle.SHORT).withZone(zone).format(java.time.Instant.parse(raw))
    }.getOrDefault("Time unavailable")
