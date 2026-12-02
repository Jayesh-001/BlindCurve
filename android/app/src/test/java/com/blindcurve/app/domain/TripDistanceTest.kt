package com.blindcurve.app.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class TripDistanceTest {
    @Test fun countsOnlyEligibleConsecutiveDisplacement() {
        val distance = TripDistance()
        distance.observe(fix(1, 0.0))
        distance.observe(fix(2, 0.0001))
        distance.observe(fix(2, 0.0002))
        assertEquals(11.12, distance.meters, 0.03)
        distance.observe(null)
        distance.observe(fix(4, 0.0004))
        assertEquals(11.12, distance.meters, 0.03)
        distance.observe(fix(5, 0.0005))
        assertEquals(22.24, distance.meters, 0.05)
    }

    @Test fun stationaryDriftPoorQualityLongGapsAndJumpsDoNotAccumulate() {
        val distance = TripDistance()
        distance.observe(fix(1, 0.0).copy(speedMetersPerSecond = 0f))
        distance.observe(fix(2, 0.0001).copy(speedMetersPerSecond = null))
        distance.observe(fix(3, 0.0002))
        distance.observe(fix(4, 0.0003).copy(horizontalAccuracyMeters = 40f))
        distance.observe(fix(5, 0.0004))
        distance.observe(fix(9, 0.0014))
        distance.observe(fix(10, 0.0030))
        distance.observe(fix(11, 0.0040).copy(position = GeoPoint(Double.NaN, 0.0)))
        distance.observe(fix(12, 0.0050).copy(isMock = true))
        assertEquals(0.0, distance.meters, 0.0)
    }

    private fun fix(seconds: Long, longitude: Double) =
        LocationFix(GeoPoint(0.0, longitude), 5f, seconds * 1_000_000_000L, speedMetersPerSecond = 10f)
}
