package com.blindcurve.app.remote

import java.time.Instant
import java.util.UUID

internal data class ReportContents(
    val latitude: Double, val longitude: Double, val accuracy: Double?,
    val observedAt: Instant, val description: String?, val allowDemoPublication: Boolean = false,
)

internal fun reportRetryDelayMillis(attempt: Int, retryAfterSeconds: Long?): Long {
    val backoffSeconds = (30L shl (attempt - 1).coerceIn(0, 7)).coerceAtMost(3_600)
    return maxOf(backoffSeconds, (retryAfterSeconds ?: 0).coerceIn(0, 86_400)) * 1_000
}

internal fun isUuid(value: String) = try {
    UUID.fromString(value).toString() == value
} catch (_: IllegalArgumentException) {
    false
}
