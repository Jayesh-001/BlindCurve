package com.blindcurve.app.remote

import com.blindcurve.app.domain.GeoPoint
import com.blindcurve.app.domain.LocationFix
import com.blindcurve.app.domain.bend.BendContext
import com.blindcurve.app.domain.bend.BendMatcher
import com.blindcurve.app.domain.bend.HazardSource
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.Instant
import kotlin.math.cos
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class HazardWireTest {
    @Test fun publishedPresentationCannotSurvivePermitChangeExpiryOrWithdrawal() {
        val decoded = decodeHazardSnapshot(snapshot(), SCOPE)
        val region = AdmittedRegion("owner", "permit", decoded, 20)
        val pins = com.blindcurve.app.ui.publishedPins(region, "owner", "permit", 19)
        assertEquals(com.blindcurve.app.ui.PinKind.PUBLISHED, pins.single().kind)
        assertEquals(emptyList<Any>(), com.blindcurve.app.ui.publishedPins(region, "owner", "new-permit", 19))
        assertEquals(emptyList<Any>(), com.blindcurve.app.ui.publishedPins(region, "other", "permit", 19))
        assertEquals(emptyList<Any>(), com.blindcurve.app.ui.publishedPins(region, null, "permit", 19))
        assertEquals(emptyList<Any>(), com.blindcurve.app.ui.publishedPins(region, "owner", "permit", 20))
        val withdrawn = decodeHazardSnapshot(snapshot("", "", version = 8), SCOPE)
        assertEquals(emptyList<Any>(), com.blindcurve.app.ui.publishedPins(region.copy(snapshot = withdrawn), "owner", "permit", 19))
    }

    @Test fun mapsValidUnknownCoverageFromExactEwkbToLocalGeometry() {
        val points = listOf(GeoPoint(43.0, 8.0), GeoPoint(43.0, 8.002), GeoPoint(43.003, 8.002))
        val decoded = decodeHazardSnapshot(snapshot(road(points = points)), SCOPE)
        val bundle = checkNotNull(decoded.bundle)
        assertEquals(HazardSource.VERIFIED_REMOTE, bundle.source)
        assertFalse(decoded.includesVerifiedMatchingContext)
        assertEquals(7L, decoded.version)
        assertEquals(SCOPE, decoded.scope)
        assertEquals(Instant.parse(SNAPSHOT_AT), decoded.snapshotAt)
        assertEquals(Instant.parse(VALID_UNTIL), decoded.validUntil)
        assertEquals(mapOf(HAZARD to 6L), decoded.revisions)
        val road = bundle.roads.single()
        val turn = bundle.turns.single()
        assertEquals("route_A/segment-B", road.key.id)
        assertEquals("1", road.key.version)
        assertEquals(road.key, turn.key.road)
        assertEquals(HAZARD, turn.key.zoneId)
        assertEquals(setOf(-1, 1), turn.directions)
        assertEquals(185.0, turn.zone.lo, 0.0)
        val corner = checkNotNull(road.projectedStation(points[1]))
        assertEquals((points[1].longitude - 8.0) * METRES_PER_DEGREE * cos(Math.toRadians(43.0)), corner, 1e-6)
    }

    @Test fun representsEmptyRegionAsNoBundle() {
        val decoded = decodeHazardSnapshot(snapshot("", "", version = 0), SCOPE)
        assertNull(decoded.bundle)
        assertEquals(emptyMap<String, Long>(), decoded.revisions)
    }

    @Test fun rejectsScopeMismatchAndMalformedJsonWithoutCoercion() {
        assertThrows(IOException::class.java) {
            decodeHazardSnapshot(snapshot(), SCOPE.copy(radiusMeters = SCOPE.radiusMeters + 1))
        }
        listOf(
            "true" + snapshot(),
            snapshot() + " {}",
            snapshot().replace("\"latitude\":0.0", "latitude:0.0"),
            snapshot().replace("\"version\":7", "\"version\":7,\"version\":7"),
            snapshot().replace("\"version\":7", "\"version\":7.0"),
            snapshot().replace("\"version\":7", "\"version\":9223372036854775808"),
            snapshot().replace("\"latitude\":0.0", "\"latitude\":\"0.0\""),
            snapshot().replace("\"radiusMeters\":500.0", "\"radiusMeters\":1e999"),
            snapshot().dropLast(1),
        ).forEach(::reject)
    }

    @Test fun rejectsBadTimesAndOverlongLifetimes() {
        listOf(
            snapshot().replace(SNAPSHOT_AT, "2026-12-03T00:10:00+00:00"),
            snapshot().replace(SNAPSHOT_AT, "2026-12-03T24:00:00Z"),
            snapshot().replace(SNAPSHOT_AT, "2026-12-03T00:10:60Z"),
            snapshot().replace(CHANGED_AT, "2026-12-03T00:11:00Z"),
            snapshot().replace(PUBLISHED_AT, "2026-12-03T00:06:00Z"),
            snapshot().replace("\"validUntil\":\"$VALID_UNTIL\"", "\"validUntil\":\"$SNAPSHOT_AT\""),
            snapshot().replaceFirst(VALID_UNTIL, "2026-12-03T00:25:00.000000001Z"),
            snapshot(hazards = hazard(expires = "2026-12-03T00:24:59.999999999Z")),
            snapshot(hazards = hazard(expires = "2027-01-03T00:00:00Z")),
        ).forEach(::reject)
    }

    @Test fun checksHashAndCanonicalEwkbHeaderAndLength() {
        listOf(
            road(hash = "0".repeat(64)),
            road(changeEwkb = { put(0, 1) }),
            road(changeEwkb = { putInt(1, 0x60000002) }),
            road(changeEwkb = { putInt(1, 0x20000001) }),
            road(changeEwkb = { putInt(5, 3857) }),
            road(changeEwkb = { putInt(9, 3) }),
            road(changeEwkb = { putDouble(13, Double.NaN) }),
            road().replace("00000000000000003f", "00000000000000003F"),
        ).forEach { reject(snapshot(it)) }
    }

    @Test fun verifiesOriginAndStationingIndependently() {
        val incoming = road()
        reject(snapshot(incoming.replace("\"longitude\":0.0", "\"longitude\":0.00001")))
        reject(snapshot(incoming.replace("\"eastMeters\":0.0", "\"eastMeters\":0.0000011")))
        reject(snapshot(incoming.replace("\"northMeters\":0.0", "\"northMeters\":0.0000011")))
        reject(snapshot(incoming.replace("\"stationMeters\":0.0", "\"stationMeters\":0.0000011")))
        reject(snapshot(incoming.replace("\"mapErrorMeters\":1.0", "\"mapErrorMeters\":25.0001")))
    }

    @Test fun rejectsUnsupportedBoundsChordsAndSources() {
        listOf(
            road(points = listOf(GeoPoint(85.00001, 0.0), GeoPoint(85.001, 0.0))),
            road(points = listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.019))),
            road(points = listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.000000000001))),
            road(points = listOf(GeoPoint(0.0, 179.999), GeoPoint(0.0, -179.999))),
            road(points = (0..1000).map { GeoPoint(0.0, it * 0.000001) }),
            road(source = "SYNTHETIC_TEST"),
        ).forEach { reject(snapshot(it)) }
        reject(snapshot(roads = List(11) { road() }.joinToString(",")))
        reject(snapshot(hazards = List(11) { hazard() }.joinToString(",")))
    }

    @Test fun verifiesExactReferencesKeysAndRevisions() {
        listOf(
            snapshot(roads = "", hazards = hazard()),
            snapshot(roads = road(), hazards = ""),
            snapshot(hazards = hazard(geometryId = OTHER_ROAD)),
            snapshot(hazards = hazard(revision = 0)),
            snapshot(hazards = hazard(revision = 8)),
            snapshot(hazards = hazard() + "," + hazard(revision = 7)),
            snapshot(hazards = hazard() + "," + hazard(id = OTHER_HAZARD)),
            snapshot(roads = road() + "," + road(id = OTHER_ROAD),
                hazards = hazard() + "," + hazard(id = OTHER_HAZARD, geometryId = OTHER_ROAD, revision = 7)),
            snapshot().replace("\"evidenceId\":\"$EVIDENCE\"", "\"evidenceId\":\"1-1-1-1-1\""),
            snapshot().replace("\"verificationStatus\":\"VERIFIED\"", "\"verificationStatus\":\"REVIEWED\""),
            snapshot().replace("\"hazardType\":\"BLIND_TURN\"", "\"hazardType\":\"OTHER\""),
        ).forEach(::reject)
    }

    @Test fun requiresCompleteApproachesInEveryAllowedDirection() {
        val length = BASE_POINTS.last().longitude * METRES_PER_DEGREE
        decodeHazardSnapshot(snapshot(hazards = hazard(entry = 80.0, exit = length - 80.0 + 0.5e-6)), SCOPE)
        decodeHazardSnapshot(snapshot(hazards = hazard(entry = 0.0, directions = "-1")), SCOPE)
        decodeHazardSnapshot(snapshot(hazards = hazard(exit = length + 0.5e-6, directions = "1")), SCOPE)
        listOf(
            hazard(entry = 79.9999999),
            hazard(exit = length - 80.0 + 1.1e-6),
            hazard(exit = length + 1.1e-6, directions = "1"),
            hazard(entry = 240.0),
            hazard(directions = "1,1"),
            hazard(directions = "-1,0"),
            hazard(directions = "1.0"),
        ).forEach { reject(snapshot(hazards = it)) }
    }

    @Test fun retainsExactVersionsAndSuppressesCueWhenTheyBeginCompeting() {
        val base = snapshot()
        val secondRoad = road(id = OTHER_ROAD, version = 2,
            points = listOf(GeoPoint(0.0, 0.001), GeoPoint(0.0, 0.0046)))
        val both = snapshot(roads = road() + "," + secondRoad,
            hazards = hazard() + "," + hazard(id = OTHER_HAZARD, geometryId = OTHER_ROAD, revision = 7))
        val baseBundle = checkNotNull(decodeHazardSnapshot(base, SCOPE).bundle)
        val bothBundle = checkNotNull(decodeHazardSnapshot(both, SCOPE).bundle)
        assertEquals(listOf("1", "2"), bothBundle.turns.map { it.key.road.version })
        assertEquals(1, bothBundle.roads.map { it.key.id }.toSet().size)
        val firstAt = 1_000_000_000L
        val secondAt = 2_000_000_000L
        val first = LocationFix(GeoPoint(0.0, 0.00085), 0f, firstAt)
        val second = LocationFix(GeoPoint(0.0, 0.00102), 0f, secondAt)
        val unambiguous = BendMatcher(baseBundle)
        unambiguous.evaluate(first, firstAt)
        assertEquals(BendContext.AHEAD, unambiguous.evaluate(second, secondAt).context)
        val ambiguous = BendMatcher(bothBundle)
        ambiguous.evaluate(first, firstAt)
        assertEquals(BendContext.LOCATION_UNCERTAIN, ambiguous.evaluate(second, secondAt).context)
    }

    private fun reject(body: String) {
        assertThrows(IOException::class.java) { decodeHazardSnapshot(body, SCOPE) }
    }

    private fun snapshot(roads: String = road(), hazards: String = hazard(), version: Long = 7) = """
        {"dataset":{"version":$version,"changedAt":"$CHANGED_AT","snapshotAt":"$SNAPSHOT_AT","coverage":"UNKNOWN"},
        "validUntil":"$VALID_UNTIL","latitude":0.0,"longitude":0.0,"radiusMeters":500.0,
        "hazards":[$hazards],"roads":[$roads]}
    """.trimIndent()

    private fun hazard(
        id: String = HAZARD,
        geometryId: String = ROAD,
        revision: Long = 6,
        entry: Double = 185.0,
        exit: Double = 240.0,
        directions: String = "-1,1",
        expires: String = "2026-12-03T00:30:00Z",
    ) = """
        {"id":"$id","revision":$revision,"geometryId":"$geometryId","hazardType":"BLIND_TURN",
        "verificationStatus":"VERIFIED","entryMeters":$entry,"exitMeters":$exit,"directions":[$directions],
        "publishedAt":"$PUBLISHED_AT","validUntil":"$expires","evidenceId":"$EVIDENCE"}
    """.trimIndent()

    private fun road(
        id: String = ROAD,
        version: Int = 1,
        points: List<GeoPoint> = BASE_POINTS,
        source: String = "INDEPENDENT",
        hash: String? = null,
        changeEwkb: ByteBuffer.() -> Unit = {},
    ): String {
        val origin = points.first()
        val ewkb = ByteBuffer.allocate(13 + 16 * points.size).apply {
            put(0)
            putInt(0x20000002)
            putInt(4326)
            putInt(points.size)
            points.forEach { point -> putDouble(point.longitude).putDouble(point.latitude) }
            changeEwkb()
        }.array()
        val hexadecimal = ewkb.joinToString("") { "%02x".format(it) }
        val sha = hash ?: MessageDigest.getInstance("SHA-256").digest(ewkb).joinToString("") { "%02x".format(it) }
        val eastingScale = METRES_PER_DEGREE * cos(Math.toRadians(origin.latitude))
        var previousEast = 0.0
        var previousNorth = 0.0
        var station = 0.0
        val vertices = points.joinToString(",") { point ->
            val east = (point.longitude - origin.longitude) * eastingScale
            val north = (point.latitude - origin.latitude) * METRES_PER_DEGREE
            station += hypot(east - previousEast, north - previousNorth)
            previousEast = east
            previousNorth = north
            """{"eastMeters":$east,"northMeters":$north,"stationMeters":$station}"""
        }
        return """
            {"id":"$id","routeKey":"route_A","segmentKey":"segment-B","version":$version,"sourceKind":"$source",
            "geometrySha256":"$sha","geometryEwkbHex":"$hexadecimal","mapErrorMeters":1.0,
            "origin":{"latitude":${origin.latitude},"longitude":${origin.longitude}},"vertices":[$vertices]}
        """.trimIndent()
    }

    private companion object {
        val SCOPE = RegionScope(0.0, 0.0, 500.0)
        val BASE_POINTS = listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.0036))
        const val METRES_PER_DEGREE = Math.PI * 6_371_000 / 180
        const val ROAD = "00000000-0000-0000-0000-000000000001"
        const val OTHER_ROAD = "00000000-0000-0000-0000-000000000002"
        const val HAZARD = "00000000-0000-0000-0000-000000000003"
        const val OTHER_HAZARD = "00000000-0000-0000-0000-000000000004"
        const val EVIDENCE = "00000000-0000-0000-0000-000000000005"
        const val PUBLISHED_AT = "2026-12-03T00:00:00Z"
        const val CHANGED_AT = "2026-12-03T00:05:00Z"
        const val SNAPSHOT_AT = "2026-12-03T00:10:00Z"
        const val VALID_UNTIL = "2026-12-03T00:25:00Z"
    }
}
