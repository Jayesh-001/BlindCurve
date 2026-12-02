package com.blindcurve.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocationDiagnosticsTest {
    private val start = seconds(100)

    @Test fun rejectsInvalidCoordinatesAndAcceptsBoundaryCoordinates() {
        val assessment = session()
        for (point in listOf(GeoPoint(Double.NaN, 0.0), GeoPoint(0.0, Double.POSITIVE_INFINITY),
            GeoPoint(-90.01, 0.0), GeoPoint(0.0, 180.01))) {
            assessment.receive(fix(101).copy(position = point))
            assertNull(assessment.snapshot(seconds(102)).fix)
        }
        assessment.receive(fix(101).copy(position = GeoPoint(-90.0, 180.0)))
        assertEquals(GpsStatus.AVAILABLE, assessment.snapshot(seconds(102)).status)
    }

    @Test fun preservesUnknownMotionAndRealZeroValues() {
        assertNull(fix(101).speedKilometersPerHour)
        assertNull(fix(101).travelBearingDegrees)
        val still = fix(101).copy(speedMetersPerSecond = 0f, bearingDegrees = 0f)
        assertEquals(0.0, still.speedKilometersPerHour)
        assertEquals(0f, still.travelBearingDegrees)
        assertEquals(36.0, still.copy(speedMetersPerSecond = 10f).speedKilometersPerHour)
    }

    @Test fun usesMonotonicAcquisitionTimeAndRejectsFutureObservations() {
        val assessment = session()
        val location = fix(101).copy(acquiredAtEpochMillis = 12)
        assessment.receive(location, arrivalNanos = start)
        assertNull(assessment.snapshot(seconds(102)).fix)
        assessment.receive(location)
        assertEquals(1_000L, assessment.snapshot(seconds(102)).fixAgeMillis)
        assertNull(location.ageMillis(start))
        assertNull(location.copy(acquiredElapsedRealtimeNanos = 0).ageMillis(seconds(102)))
    }

    @Test fun separatesCachedFreshAndExpiredFixes() {
        val assessment = session()
        assessment.receive(fix(99), arrivalNanos = seconds(101))
        assertEquals(GpsStatus.CACHED, assessment.snapshot(seconds(101)).status)
        assertNull(assessment.snapshot(seconds(101)).fix)
        assessment.receive(fix(102))
        assertEquals(GpsStatus.AVAILABLE, assessment.snapshot(seconds(107)).status)
        val expired = assessment.snapshot(seconds(107) + 1_000_000)
        assertEquals(GpsStatus.STALE, expired.status)
        assertNull(expired.fix)
        assertNull(expired.updatesPerSecond)
        assessment.receive(fix(103), arrivalNanos = seconds(109))
        assertEquals(7_000L, assessment.snapshot(seconds(109)).fixAgeMillis)
    }

    @Test fun ignoresDuplicatesAndOutOfOrderFixesAndMeasuresArrivalRate() {
        val assessment = session()
        val latest = fix(102)
        assessment.receive(fix(101))
        assessment.receive(latest, arrivalNanos = seconds(103))
        assessment.receive(latest.copy(horizontalAccuracyMeters = 100f), arrivalNanos = seconds(104))
        assessment.receive(fix(101), arrivalNanos = seconds(104))
        val result = assessment.snapshot(seconds(104))
        assertEquals(latest, result.fix)
        assertEquals(0.5, result.updatesPerSecond)
    }

    @Test fun rejectsADelayedFirstFixAndIgnoresCachedFixesAfterRestartingTheProvider() {
        val assessment = session()
        assessment.receive(fix(101), arrivalNanos = seconds(107))
        assertEquals(GpsStatus.STALE, assessment.snapshot(seconds(107)).status)
        assertNull(assessment.snapshot(seconds(107)).fix)

        assessment.status(ProviderStatus.DISABLED, 108)
        assessment.status(ProviderStatus.STARTING, 109)
        assessment.receive(fix(108), arrivalNanos = seconds(110))
        assertEquals(GpsStatus.CACHED, assessment.snapshot(seconds(110)).status)
        assertNull(assessment.snapshot(seconds(110)).fix)
        assessment.receive(fix(111))
        assertEquals(GpsStatus.AVAILABLE, assessment.snapshot(seconds(111)).status)
    }

    @Test fun reportsApproximatePoorAccuracyAndMockAsDegraded() {
        val approximate = session(LocationAccess.APPROXIMATE)
        approximate.receive(fix(101))
        assertEquals(GpsStatus.APPROXIMATE, approximate.snapshot(seconds(102)).status)

        val precise = session()
        precise.receive(fix(101).copy(horizontalAccuracyMeters = null))
        assertEquals(GpsStatus.POOR_ACCURACY, precise.snapshot(seconds(102)).status)
        precise.receive(fix(102).copy(horizontalAccuracyMeters = 55f))
        assertEquals(GpsStatus.POOR_ACCURACY, precise.snapshot(seconds(103)).status)
        precise.receive(fix(103).copy(isMock = true))
        assertEquals(GpsStatus.MOCK, precise.snapshot(seconds(104)).status)
    }

    @Test fun reportsMissingDisabledProviderUnavailableAndRecovery() {
        val assessment = session()
        assertEquals(GpsStatus.WAITING, assessment.snapshot(start).status)
        assertEquals(GpsStatus.MISSING, assessment.snapshot(seconds(111)).status)
        assessment.status(ProviderStatus.UNAVAILABLE, 111)
        assertEquals(GpsStatus.PROVIDER_UNAVAILABLE, assessment.snapshot(seconds(111)).status)
        assessment.receive(fix(112))
        assertEquals(GpsStatus.AVAILABLE, assessment.snapshot(seconds(112)).status)
        assessment.status(ProviderStatus.DISABLED, 113)
        assertEquals(GpsStatus.DISABLED, assessment.snapshot(seconds(113)).status)
        assertNull(assessment.snapshot(seconds(113)).fix)
        assessment.status(ProviderStatus.READY, 114)
        assessment.receive(fix(115))
        assertEquals(GpsStatus.AVAILABLE, assessment.snapshot(seconds(115)).status)
    }

    @Test fun classifiesPermissionDenialOnlyAfterAPreviousDenial() {
        assertEquals(LocationAccess.NONE, LocationAccess.fromGrants(false, false))
        assertEquals(LocationAccess.NONE, LocationAccess.fromGrants(false, false, true, true))
        assertEquals(LocationAccess.BLOCKED, LocationAccess.fromGrants(false, false, true))
        assertEquals(LocationAccess.APPROXIMATE, LocationAccess.fromGrants(false, true, true))
        assertEquals(LocationAccess.PRECISE, LocationAccess.fromGrants(true, true, true))
    }

    private fun session(access: LocationAccess = LocationAccess.PRECISE) =
        FixAssessment(start, access, DiagnosticsConfig())

    private fun fix(acquiredSeconds: Long) = LocationFix(GeoPoint(12.0, 77.0), 5f, seconds(acquiredSeconds))

    private fun FixAssessment.receive(fix: LocationFix, arrivalNanos: Long = fix.acquiredElapsedRealtimeNanos) {
        ingest(LocationObservation.Fix(fix, arrivalNanos), arrivalNanos)
    }

    private fun FixAssessment.status(status: ProviderStatus, atSeconds: Long) {
        ingest(LocationObservation.Status(status), seconds(atSeconds))
    }

    private fun seconds(value: Long) = value * 1_000_000_000
}
