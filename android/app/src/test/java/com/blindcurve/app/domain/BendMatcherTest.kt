package com.blindcurve.app.domain

import com.blindcurve.app.domain.bend.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI

class BendMatcherTest {
    @Test fun localFrameRoundTripsAndProjectionUsesCumulativeRoadDistance() {
        val frame = LocalFrame(GeoPoint(35.0, 179.999))
        val position = frame.geographic(PointM(300.0, 160.0))
        assertTrue(position.longitude < 0)
        val projected = checkNotNull(frame.local(position))
        assertEquals(300.0, projected.east, 1e-6)
        assertEquals(160.0, projected.north, 1e-6)
        val key = RoadKey("corner", "1")
        val road = Road(key, frame, listOf(PointM(0.0, 0.0), PointM(100.0, 0.0), PointM(100.0, 100.0)), null, 1.0)
        assertEquals(200.0, road.lengthM, 1e-8)
        assertEquals(160.0, checkNotNull(road.projectedStation(frame.geographic(PointM(112.0, 60.0)))), 1e-6)
        val interval = road.candidateStations(frame.geographic(PointM(103.0, 60.0)), 5.0).single()
        assertEquals(156.0, interval.lo, 1e-6)
        assertEquals(164.0, interval.hi, 1e-6)
    }

    @Test fun analyticHairpinApexUsesArcReferenceStation() {
        val road = analyticHairpin()
        assertEquals(240 + 30 * PI, road.lengthM, 1e-8)
        val apex = road.frame.geographic(PointM(30.0, 30.0))
        assertEquals(120 + 15 * PI, checkNotNull(road.projectedStation(apex)), 1e-6)
    }

    @Test fun acceptsApproachInEitherDirectionWithUnknownBearing() {
        val track = straightBundle()
        val forward = BendMatcher(track)
        assertEquals(BendContext.NO_ADVISORY, forward.sample(track, 91.0, 1).context)
        val approach = checkNotNull(forward.sample(track, 111.0, 2).approach)
        assertEquals(BendContext.AHEAD, approach.context)
        assertEquals(74.0, approach.distanceM, 1e-6)
        val reverse = BendMatcher(track)
        reverse.sample(track, 303.0, 1)
        assertEquals(BendContext.AHEAD, reverse.sample(track, 283.0, 2).context)
        val outsideReverse = BendMatcher(track)
        outsideReverse.sample(track, 307.0, 1)
        assertEquals(BendContext.NO_ADVISORY, outsideReverse.sample(track, 287.0, 2).context)
        val exit = BendMatcher(track)
        exit.sample(track, 245.0, 1)
        assertEquals(BendContext.NO_ADVISORY, exit.sample(track, 265.0, 2).context)
    }

    @Test fun usesWholeIntervalAndClosedZone() {
        val track = straightBundle()
        val at80 = BendMatcher(track)
        at80.sample(track, 85.0, 1)
        assertEquals(BendContext.AHEAD, at80.sample(track, 105.0, 2).context)
        val beyond = BendMatcher(track)
        beyond.sample(track, 84.9, 1)
        assertEquals(BendContext.NO_ADVISORY, beyond.sample(track, 104.9, 2).context)
        val boundary = BendMatcher(track)
        assertEquals(BendContext.BOUNDARY_UNCERTAIN, boundary.sample(track, 180.0, 1).context)
        val inside = BendMatcher(track)
        assertEquals(BendContext.IN_BEND, inside.sample(track, 186.0, 1, speed = 0f).context)
    }

    @Test fun stationaryAndIncompatibleReliableCourseSuppressApproach() {
        val track = straightBundle()
        val stationary = BendMatcher(track)
        stationary.sample(track, 125.0, 1, speed = 0f)
        assertEquals(BendContext.NO_ADVISORY, stationary.sample(track, 125.5, 2, speed = 0f).context)
        val opposite = BendMatcher(track)
        opposite.sample(track, 105.0, 1)
        val fix = location(track, 125.0, 2).copy(bearingDegrees = 270f, bearingAccuracyDegrees = 7f)
        assertNull(opposite.evaluate(fix, ns(2)).approach)
    }

    @Test fun preservesHairpinArmAndCompetingRoadAmbiguity() {
        val hairpin = analyticHairpin()
        val zone = BlindTurn(BendKey(hairpin.key, "bend"), StationInterval(120.0, 120 + 30 * PI), setOf(1, -1))
        val bundle = HazardBundle(HazardSource.SYNTHETIC_DEMO, listOf(hairpin), listOf(zone))
        val position = hairpin.frame.geographic(PointM(-45.0, 30.0))
        assertEquals(2, hairpin.candidateStations(position, 31.0).size)
        assertEquals(BendContext.LOCATION_UNCERTAIN, BendMatcher(bundle).evaluate(
            LocationFix(position, 14f, ns(1)), ns(1),
        ).context)
        val straight = straightBundle()
        val other = Road(RoadKey("adjacent", "1"), straight.roads.first().frame,
            listOf(PointM(0.0, 8.0), PointM(400.0, 8.0)), null, 1.0)
        val pair = straight.copy(roads = straight.roads + other)
        val between = other.frame.geographic(PointM(120.0, 4.0))
        assertEquals(BendContext.LOCATION_UNCERTAIN, BendMatcher(pair).evaluate(
            LocationFix(between, 1f, ns(1)), ns(1),
        ).context)
    }

    @Test fun newerReversalOverridesDisplacementFromOldestBaseline() {
        val track = straightBundle()
        val matcher = BendMatcher(track)
        matcher.sample(track, 105.0, 1, speed = 15f, accuracy = 0f)
        assertEquals(BendContext.AHEAD, matcher.sample(track, 125.0, 2, speed = 15f, accuracy = 0f).context)
        val now = ns(2) + 800_000_000
        val retreat = location(track, 113.0, 2, speed = 7f, accuracy = 0f).copy(acquiredElapsedRealtimeNanos = now)
        assertNull(matcher.evaluate(retreat, now).approach)
    }

    @Test fun definiteStopDiscardsEvenUnconfirmedMovingHistory() {
        val track = straightBundle()
        val matcher = BendMatcher(track)
        matcher.sample(track, 105.0, 1, speed = 7f, accuracy = 0f)
        val stoppedAt = ns(1) + 500_000_000
        val stopped = location(track, 112.0, 1, speed = 0f, accuracy = 0f).copy(acquiredElapsedRealtimeNanos = stoppedAt)
        assertNull(matcher.evaluate(stopped, stoppedAt).approach)
        assertNull(matcher.sample(track, 118.0, 2, speed = 6f, accuracy = 0f).approach)
    }

    @Test fun honorsTheExperimentalWidthGate() {
        val track = straightBundle()
        for ((accuracy, matches) in listOf(4.49f to true, 4.5f to true, 4.51f to false, 8f to false)) {
            val result = BendMatcher(track).sample(track, 100.0, 1, accuracy = accuracy)
            assertEquals(matches, result.context != BendContext.LOCATION_UNCERTAIN)
        }
    }

    @Test fun staleAndLostObservationsCannotReinstateApproach() {
        val track = straightBundle()
        val matcher = BendMatcher(track)
        matcher.sample(track, 105.0, 1)
        val fix = location(track, 125.0, 2)
        assertEquals(BendContext.AHEAD, matcher.evaluate(fix, ns(2)).context)
        assertEquals(BendContext.LOCATION_UNCERTAIN, matcher.evaluate(null, ns(2)).context)
        assertNull(matcher.evaluate(fix, ns(2)).approach)
        assertNull(matcher.evaluate(location(track, 140.0, 3), ns(4)).approach)
        val next = location(track, 150.0, 5)
        assertNull(matcher.evaluate(next, ns(5)).approach)
    }

    private fun BendMatcher.sample(
        bundle: HazardBundle, station: Double, time: Long, speed: Float = 20f, accuracy: Float = 1f,
    ) = evaluate(location(bundle, station, time, speed, accuracy), ns(time))

    private fun analyticHairpin(): Road {
        val frame = LocalFrame(GeoPoint(0.0, 0.0))
        val points = listOf(PointM(-120.0, 0.0)) + (0..32).map { i ->
            val angle = i * PI / 32
            PointM(30 * kotlin.math.sin(angle), 30 * (1 - kotlin.math.cos(angle)))
        } + listOf(PointM(-120.0, 60.0))
        val stations = listOf(0.0) + (0..32).map { 120 + 30 * PI * it / 32 } + listOf(240 + 30 * PI)
        return Road(RoadKey("analytic-hairpin", "1"), frame, points, stations, 1.0)
    }
}

internal fun straightBundle(): HazardBundle {
    val key = RoadKey("straight-fixture", "1")
    val road = Road(key, LocalFrame(GeoPoint(0.0, 0.0)), listOf(PointM(0.0, 0.0), PointM(400.0, 0.0)), null, 1.0)
    return HazardBundle(HazardSource.SYNTHETIC_DEMO, listOf(road),
        listOf(BlindTurn(BendKey(key, "test-bend"), StationInterval(180.0, 210.0), setOf(-1, 1))))
}

internal fun ns(seconds: Long) = seconds * 1_000_000_000L

internal fun location(bundle: HazardBundle, station: Double, time: Long, speed: Float = 20f, accuracy: Float = 1f) =
    LocationFix(bundle.roads[0].geographicAt(station), accuracy, ns(time),
        speedMetersPerSecond = speed, speedAccuracyMetersPerSecond = 0.2f)
