package com.blindcurve.app.remote

import java.time.Duration
import java.time.Instant

internal fun snapshotDeadline(started: Long, now: Long, serverSnapshot: Instant, validUntil: Instant): Long? {
    val lifetime = Duration.between(serverSnapshot, validUntil)
    if (started <= 0 || now < started || lifetime <= Duration.ZERO || lifetime > Duration.ofMinutes(15)) return null
    val duration = lifetime.toNanos()
    if (started > Long.MAX_VALUE - duration) return null
    return (started + duration).takeIf { now < it }
}

internal fun invalidatesSnapshot(
    revisions: Map<String, Long>?, truncated: Boolean, retirements: List<Pair<String, Long>>,
): Boolean = truncated || retirements.any { (id, revision) ->
    revisions == null || revisions[id]?.let { it < revision } == true
}

internal data class RetirementBounds(val cutoff: Long, val recorded: Map<String, Long>) {
    fun add(retirements: List<Pair<String, Long>>): RetirementBounds {
        val combined = recorded.toMutableMap()
        for ((id, revision) in retirements) combined[id] = maxOf(combined[id] ?: cutoff, revision)
        if (combined.size <= CAPACITY) return copy(recorded = combined)
        val ordered = combined.entries.sortedByDescending { it.value }
        return RetirementBounds(maxOf(cutoff, ordered[CAPACITY].value), ordered.take(CAPACITY).associate { it.toPair() })
    }

    fun excludes(revisions: Map<String, Long>) = revisions.any { (id, revision) ->
        revision < maxOf(cutoff, recorded[id] ?: 0)
    }

    fun encode(): String = recorded.entries.joinToString("\n") { (id, revision) -> "$id=$revision" }

    companion object {
        private const val CAPACITY = 512

        fun decode(cutoff: Long, encoded: String): RetirementBounds? {
            if (cutoff < 0 || encoded.length > CAPACITY * 58) return null
            if (encoded.isEmpty()) return RetirementBounds(cutoff, emptyMap())
            val entries = encoded.split('\n')
            if (entries.size > CAPACITY) return null
            val decoded = linkedMapOf<String, Long>()
            for (entry in entries) {
                val id = entry.substringBefore('=')
                val revision = entry.substringAfter('=', "").toLongOrNull() ?: return null
                if (!isUuid(id) || revision <= 0 || decoded.put(id, revision) != null) return null
            }
            return RetirementBounds(cutoff, decoded)
        }
    }
}
