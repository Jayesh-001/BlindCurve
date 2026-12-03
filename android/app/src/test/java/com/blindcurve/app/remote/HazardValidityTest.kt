package com.blindcurve.app.remote

import java.time.Instant
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class HazardValidityTest {
    private val snapshot = Instant.parse("2026-12-03T00:00:00Z")

    @Test fun slowResponsesConsumeTheOriginalHorizon() {
        val start = 10_000_000_000L
        val lifetime = snapshot.plusSeconds(2)
        assertEquals(start + 2_000_000_000L, snapshotDeadline(start, start + 1_900_000_000L, snapshot, lifetime))
        assertNull(snapshotDeadline(start, start + 2_000_000_000L, snapshot, lifetime))
    }

    @Test fun rejectsBadElapsedReferenceAndOutOfRangeValidity() {
        assertNull(snapshotDeadline(10, 9, snapshot, snapshot.plusSeconds(3)))
        assertNull(snapshotDeadline(10, 10, snapshot, snapshot))
        assertNull(snapshotDeadline(10, 10, snapshot, snapshot.plusSeconds(901)))
        assertNull(snapshotDeadline(Long.MAX_VALUE - 1, Long.MAX_VALUE, snapshot, snapshot.plusSeconds(1)))
    }

    @Test fun retiresOnlyOlderRevisionAndFailsClosedWhenInvalidationsAreIncomplete() {
        assertTrue(invalidatesSnapshot(mapOf("A" to 4L), false, listOf("A" to 5L)))
        assertFalse(invalidatesSnapshot(mapOf("A" to 5L), false, listOf("A" to 5L)))
        assertFalse(invalidatesSnapshot(mapOf("A" to 6L), false, listOf("A" to 5L)))
        assertFalse(invalidatesSnapshot(mapOf("B" to 4L), false, listOf("A" to 5L)))
        assertTrue(invalidatesSnapshot(mapOf("A" to 6L), true, emptyList()))
    }

    @Test fun laterDatasetCannotReadmitARetiredRevisionAfterCacheReload() {
        val retired = UUID(0, 1).toString()
        val unrelated = UUID(0, 2).toString()
        val bounds = RetirementBounds(0, emptyMap()).add(listOf(retired to 5L))
        val restored = checkNotNull(RetirementBounds.decode(bounds.cutoff, bounds.encode()))
        assertTrue(restored.excludes(mapOf(retired to 4L)))
        assertFalse(restored.excludes(mapOf(retired to 5L, unrelated to 3L)))
    }

    @Test fun compactingALargeRetirementHistoryKeepsOldRevisionsIneligible() {
        val records = (1L..520).map { UUID(0, it).toString() to it + 1 }
        val bounds = RetirementBounds(0, emptyMap()).add(records)
        val restored = checkNotNull(RetirementBounds.decode(bounds.cutoff, bounds.encode()))
        assertEquals(9L, restored.cutoff)
        assertTrue(restored.excludes(mapOf(records.first().first to 1L)))
        assertTrue(restored.excludes(mapOf(records.last().first to 520L)))
        assertFalse(restored.excludes(mapOf(records.last().first to 521L)))
    }
}
