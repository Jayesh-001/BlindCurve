package com.blindcurve.app.ui

import com.blindcurve.app.domain.GeoPoint
import com.blindcurve.app.domain.GpsDiagnostics
import com.blindcurve.app.domain.GpsStatus
import com.blindcurve.app.domain.LocationFix
import com.blindcurve.app.domain.TripState
import com.blindcurve.app.domain.TripStatus
import com.blindcurve.app.remote.BackendResponse
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class HazardDashboardTest {
    @Test fun markerPagesDistinguishFailuresAndRecoverWithoutDroppingValidRows() = runBlocking {
        val previous = HazardPage(listOf("previous"))
        val decode: (JSONObject) -> String = { it.getString("id") }
        val network = loadHazardPage(previous, { throw java.io.IOException() }, decode)
        assertEquals(previous.rows, network.rows)
        assertTrue(network.issue.orEmpty().contains("Connection"))
        val server = loadHazardPage(previous, { BackendResponse(500, "") }, decode)
        assertEquals(previous.rows, server.rows)
        assertTrue(server.issue.orEmpty().contains("HTTP 500"))
        val malformed = loadHazardPage(previous, { BackendResponse(200, "{}") }, decode)
        assertEquals(previous.rows, malformed.rows)
        assertTrue(malformed.issue.orEmpty().contains("decoded"))
        val partial = loadHazardPage(previous, { BackendResponse(200, """[{"id":"valid"},{}]""") }, decode)
        assertEquals(listOf("valid"), partial.rows)
        assertNotNull(partial.issue)
        val recovered = loadHazardPage(partial, { BackendResponse(200, "[]") }, decode)
        assertTrue(recovered.rows.isEmpty())
        assertNull(recovered.issue)
    }

    @Test fun accessDeniedDiscardsPrivateRowsAndPagination() = runBlocking {
        val denied = loadHazardPage(HazardPage(listOf("private"), hasNext = true),
            { BackendResponse(403, "") }) { it.getString("id") }
        assertTrue(denied.accessDenied)
        assertTrue(denied.rows.isEmpty())
        assertFalse(denied.hasNext)
    }

    @Test fun mapCoordinatesPopulateTheEditorButRequireFreshIndependentEntryForPersistence() {
        val first = HazardEditor().move(GeoPoint(30.4, 78.1))
        assertEquals("30.4", first.draft.latitude)
        assertEquals("78.1", first.draft.longitude)
        val moved = first.move(GeoPoint(30.5, 78.2))
        assertEquals(GeoPoint(30.5, 78.2), moved.point)
        assertFalse(moved.copy(independentlyConfirmed = true).persistable)
        val independent = moved.independentEntry()
        assertNull(independent.point)
        assertFalse(independent.persistable)
    }
    @Test fun temporaryGoogleTapAndRepositionDoNotChangeIndependentDraft() {
        val draft = InformationalDraft(latitude = "30.4", longitude = "78.1", source = "Independent survey")
        val preview = AdminMapPreview(GeoPoint(30.444, 78.082))
        val moved = preview.reposition(GeoPoint(30.45, 78.09))
        assertEquals(GeoPoint(30.45, 78.09), moved.point)
        val authoringPoint = independentPoint(draft.latitude, draft.longitude)!!
        assertEquals(30.4, draft.body(authoringPoint, null, true).getDouble("latitude"), 0.0)
        assertEquals(78.1, draft.body(authoringPoint, null, true).getDouble("longitude"), 0.0)
    }

    @Test fun reportFilterUsesTheExistingModerationPathAndApprovalWorkflow() {
        assertEquals("/moderation/reports?status=WITHDRAWN&limit=20&offset=40&category=BLIND_TURN",
            moderationPath("WITHDRAWN", InformationalCategory.BLIND_TURN, 40))
        assertEquals("/moderation/reports?status=ALL&limit=20&offset=0", moderationPath("ALL", null, 0))
        assertThrows(IllegalArgumentException::class.java) { moderationPath("PENDING", null, -1) }
        assertEquals(listOf(ReviewStatus.REVIEWED, ReviewStatus.REJECTED), ReviewStatus.PENDING.decisions())
        assertTrue(ReviewStatus.UNDER_REVIEW.decisions().contains(ReviewStatus.REVIEWED))
        assertTrue(ReviewStatus.REJECTED.decisions().isEmpty())
    }

    @Test fun privateReviewAllowsUnavailableOptionalEvidenceWithoutApparentPublication() {
        val row = JSONObject("""{
            "id":"d94b5c3c-82be-45d4-94ed-bdb0ceeb0800","latitude":30.4,"longitude":78.1,
            "hazardType":"BLIND_TURN","status":"REVIEWED","submittedAt":"2026-12-04T00:00:00Z",
            "observedAt":"2026-12-04T00:00:00Z","revision":2,"reviewFeedback":null
        }""")
        val report = ModerationReport.decode(row)
        assertEquals(ReviewStatus.REVIEWED, report.status)
        assertEquals(HazardDisplayStatus.PENDING, report.displayStatus)
        assertEquals("", report.description)
        assertEquals("", report.feedback)
        assertNotEquals(report.submittedAt, localReportTime(report.submittedAt, java.time.ZoneOffset.UTC))
        assertEquals(listOf(ReviewStatus.WITHDRAWN), report.status.decisions())
    }

    @Test fun usesExistingFreshTripFixWhenIdleProviderIsUnavailableAndRejectsStaleOrSynthetic() {
        val time = 10_000_000_000L
        val fix = LocationFix(GeoPoint(30.4, 78.1), 5f, time - 1_000_000_000,
            acquiredAtEpochMillis = 1_796_342_400_000, isMock = false)
        val idle = GpsDiagnostics(GpsStatus.PROVIDER_UNAVAILABLE)
        val trip = TripState(id = "live", status = TripStatus.ACTIVE, startedAtNanos = time - 4_000_000_000,
            gps = GpsDiagnostics(GpsStatus.AVAILABLE, active = true, fix = fix))
        val source = reportLocationSource(idle, trip)
        assertSame(trip.gps, source)
        assertEquals(fix, source.reportFix(trip.startedAtNanos!!, time))
        assertNull(source.reportFix(time, time))
        assertNull(source.reportFix(trip.startedAtNanos!!, time + 5_000_000_000))
        assertNull(source.copy(fix = fix.copy(horizontalAccuracyMeters = 80f)).reportFix(trip.startedAtNanos!!, time))
        assertNull(reportLocationSource(idle, trip.copy(synthetic = true)).fix)
        assertSame(idle, reportLocationSource(idle, TripState()))
    }
}
