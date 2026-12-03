package com.blindcurve.app.remote

import com.blindcurve.app.domain.GeoPoint
import com.blindcurve.app.domain.bend.BendKey
import com.blindcurve.app.domain.bend.BlindTurn
import com.blindcurve.app.domain.bend.HazardBundle
import com.blindcurve.app.domain.bend.HazardSource
import com.blindcurve.app.domain.bend.LocalFrame
import com.blindcurve.app.domain.bend.Road
import com.blindcurve.app.domain.bend.RoadKey
import com.blindcurve.app.domain.bend.StationInterval
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.IOException
import java.io.StringReader
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlin.math.abs

internal data class RegionScope(val latitude: Double, val longitude: Double, val radiusMeters: Double)

internal data class WireSnapshot(
    val version: Long,
    val snapshotAt: Instant,
    val validUntil: Instant,
    val scope: RegionScope,
    val bundle: HazardBundle?,
    val revisions: Map<String, Long>,
    val includesVerifiedMatchingContext: Boolean,
)

private const val MAX_BODY_CHARS = 4 * 1024 * 1024
private const val MAX_RECORDS = 10
private const val MAX_VERTICES = 1000
private const val EWKB_HEADER_SIZE = 13
private const val VERTEX_SIZE = 16
private const val LINESTRING_WITH_SRID = 0x20000002
private const val APPROACH_METERS = 80.0
// PostGIS serializes the wire origin through WKT at 17 decimal places. EWKB remains authoritative.
private const val ORIGIN_TOLERANCE_DEGREES = 1e-12
// The backend footprint also allows one micrometre of rounding at the road's end.
private const val METRIC_TOLERANCE_METERS = 1e-6
private val SNAPSHOT_LIFETIME = Duration.ofMinutes(15)
private val HAZARD_LIFETIME = Duration.ofDays(30)
private val ROAD_COMPONENT = Regex("[A-Za-z0-9_-]{1,80}")
private val LOWER_HEX = Regex("[0-9a-f]+")
private val UTC_TIMESTAMP = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}T(?:[01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9](?:\\.[0-9]{1,9})?Z")

internal fun decodeHazardSnapshot(body: String, expected: RegionScope): WireSnapshot = try {
    require(body.length in 1..MAX_BODY_CHARS)
    val root = JsonReader(StringReader(body)).use { reader ->
        reader.strictness = Strictness.STRICT
        val value = reader.readWireObject(depth = 1)
        require(reader.peek() == JsonToken.END_DOCUMENT)
        value
    }
    root.fields("dataset", "validUntil", "latitude", "longitude", "radiusMeters", "hazards", "roads")
    val scope = RegionScope(root.number("latitude"), root.number("longitude"), root.number("radiusMeters"))
    require(scope.latitude in -90.0..90.0 && scope.longitude in -180.0..180.0 &&
        scope.radiusMeters > 0 && scope.radiusMeters <= 20_000 &&
        scope.latitude == expected.latitude && scope.longitude == expected.longitude &&
        scope.radiusMeters == expected.radiusMeters)

    val dataset = root.obj("dataset").fields("version", "changedAt", "snapshotAt", "coverage")
    val version = dataset.integer("version")
    val changedAt = dataset.instant("changedAt")
    val snapshotAt = dataset.instant("snapshotAt")
    val validUntil = root.instant("validUntil")
    require(dataset.string("coverage") == "UNKNOWN" && version >= 0 && changedAt <= snapshotAt)
    require(validUntil > snapshotAt && Duration.between(snapshotAt, validUntil) <= SNAPSHOT_LIFETIME)

    val roads = linkedMapOf<String, Road>()
    for (record in root.objects("roads")) {
        val (id, road) = record.road()
        require(roads.put(id, road) == null)
    }
    val revisions = linkedMapOf<String, Long>()
    val referencedRoads = mutableSetOf<String>()
    val turns = root.objects("hazards").map { hazard ->
        hazard.fields("id", "revision", "geometryId", "hazardType", "verificationStatus", "entryMeters",
            "exitMeters", "directions", "publishedAt", "validUntil", "evidenceId")
        require(hazard.string("hazardType") == "BLIND_TURN" && hazard.string("verificationStatus") == "VERIFIED")
        val id = hazard.uuid("id")
        hazard.uuid("evidenceId")
        val revision = hazard.integer("revision")
        require(revision in 1..version && revisions.put(id, revision) == null)
        val publishedAt = hazard.instant("publishedAt")
        val expiresAt = hazard.instant("validUntil")
        require(publishedAt <= changedAt && expiresAt >= validUntil &&
            Duration.between(publishedAt, expiresAt) <= HAZARD_LIFETIME)

        val geometryId = hazard.uuid("geometryId")
        val road = requireNotNull(roads[geometryId])
        referencedRoads.add(geometryId)
        val entry = hazard.number("entryMeters")
        val exit = hazard.number("exitMeters")
        val directions = hazard.array("directions").map { value ->
            require(value is WireNumber && value.raw in setOf("-1", "1"))
            value.raw.toInt()
        }
        val signs = directions.toSet()
        require(signs.isNotEmpty() && signs.size == directions.size)
        val footprintStart = entry - (if (1 in signs) APPROACH_METERS else 0.0)
        val footprintEnd = exit + (if (-1 in signs) APPROACH_METERS else 0.0)
        val boundedExit = minOf(exit, road.lengthM)
        require(footprintStart >= 0.0 && entry < boundedExit &&
            footprintEnd <= road.lengthM + METRIC_TOLERANCE_METERS)
        BlindTurn(BendKey(road.key, id), StationInterval(entry, boundedExit), signs)
    }
    require(referencedRoads == roads.keys && revisions.values.toSet().size == revisions.size)
    val bundle = if (turns.isEmpty()) null else HazardBundle(HazardSource.VERIFIED_REMOTE, roads.values.toList(), turns)
    // The current API lists hazard-bearing roads only. A nearby non-hazard road can be a plausible match.
    WireSnapshot(version, snapshotAt, validUntil, scope, bundle, revisions.toMap(), includesVerifiedMatchingContext = false)
} catch (_: IOException) {
    throw IOException("Invalid regional hazard snapshot.")
} catch (_: IllegalArgumentException) {
    throw IOException("Invalid regional hazard snapshot.")
} catch (_: DateTimeException) {
    throw IOException("Invalid regional hazard snapshot.")
}

private fun WireObject.road(): Pair<String, Road> {
    fields("id", "routeKey", "segmentKey", "version", "sourceKind", "geometrySha256", "geometryEwkbHex",
        "mapErrorMeters", "origin", "vertices")
    val id = uuid("id")
    val route = string("routeKey")
    val segment = string("segmentKey")
    val version = integer("version")
    require(route.matches(ROAD_COMPONENT) && segment.matches(ROAD_COMPONENT) && version in 1..Int.MAX_VALUE.toLong())
    require(string("sourceKind") == "INDEPENDENT")
    val hex = string("geometryEwkbHex")
    val hash = string("geometrySha256")
    val vertices = objects("vertices")
    require(vertices.size in 2..MAX_VERTICES && hex.length == 2 * (EWKB_HEADER_SIZE + VERTEX_SIZE * vertices.size))
    require(hex.matches(LOWER_HEX) && hash.length == 64 && hash.matches(LOWER_HEX))
    val bytes = ByteArray(hex.length / 2) { index ->
        val offset = index * 2
        (hex[offset].digitToInt(16) * 16 + hex[offset + 1].digitToInt(16)).toByte()
    }
    val hashBytes = MessageDigest.getInstance("SHA-256").digest(bytes)
    require(hashBytes.joinToString("") { "%02x".format(it) } == hash)

    val binary = ByteBuffer.wrap(bytes) // EWKB XDR is big-endian with the SRID flag and no Z/M dimensions.
    require(binary.get().toInt() == 0 && binary.int == LINESTRING_WITH_SRID && binary.int == 4326)
    require(binary.int == vertices.size)
    val geographic = List(vertices.size) {
        val longitude = binary.double
        val latitude = binary.double
        require(latitude in -90.0..90.0 && longitude in -180.0..180.0)
        GeoPoint(latitude, longitude)
    }
    val origin = geographic.first()
    val wireOrigin = obj("origin").fields("latitude", "longitude")
    val originLatitude = wireOrigin.number("latitude")
    val originLongitude = wireOrigin.number("longitude")
    require(originLatitude in -85.0..85.0 && originLongitude in -180.0..180.0 &&
        abs(originLatitude - origin.latitude) <= ORIGIN_TOLERANCE_DEGREES &&
        abs(originLongitude - origin.longitude) <= ORIGIN_TOLERANCE_DEGREES)
    val frame = LocalFrame(origin)
    val points = geographic.map { point ->
        require(abs(point.longitude - origin.longitude) <= 180)
        requireNotNull(frame.local(point))
    }
    // A raw longitude difference from the origin alone can miss a crossing between two vertices.
    require(geographic.zipWithNext().all { (first, second) -> abs(first.longitude - second.longitude) <= 180 })
    val stations = points.zipWithNext { first, second -> (second - first).length() }.runningFold(0.0, Double::plus)
    var previousWireStation = 0.0
    points.indices.forEach { index ->
        val vertex = vertices[index].fields("eastMeters", "northMeters", "stationMeters")
        val east = vertex.number("eastMeters")
        val north = vertex.number("northMeters")
        val station = vertex.number("stationMeters")
        require(if (index == 0) east == 0.0 && north == 0.0 && station == 0.0 else station > previousWireStation)
        require(abs(east - points[index].east) <= METRIC_TOLERANCE_METERS &&
            abs(north - points[index].north) <= METRIC_TOLERANCE_METERS &&
            abs(station - stations[index]) <= METRIC_TOLERANCE_METERS)
        previousWireStation = station
    }
    // Neither key component can contain '/', so the ordered pair is unambiguous.
    val key = RoadKey("$route/$segment", version.toString())
    return id to Road(key, frame, points, null, number("mapErrorMeters"))
}

private data class WireNumber(val raw: String)

private class WireObject(private val values: Map<String, Any>) {
    fun fields(vararg names: String) = apply { require(values.keys == names.toSet()) }
    fun string(name: String) = value<String>(name)
    fun obj(name: String) = value<WireObject>(name)
    fun array(name: String) = value<List<*>>(name)
    fun objects(name: String) = array(name).map { requireNotNull(it as? WireObject) }
    fun integer(name: String) = requireNotNull(value<WireNumber>(name).raw.toLongOrNull())
    fun number(name: String) = requireNotNull(value<WireNumber>(name).raw.toDoubleOrNull()).also {
        require(it.isFinite())
    }
    fun uuid(name: String) = string(name).also { require(UUID.fromString(it).toString() == it) }
    fun instant(name: String) = string(name).let {
        require(it.matches(UTC_TIMESTAMP))
        Instant.parse(it)
    }
    private inline fun <reified T> value(name: String) = requireNotNull(values[name] as? T)
}

private fun JsonReader.readWireObject(depth: Int): WireObject {
    require(peek() == JsonToken.BEGIN_OBJECT && depth <= 3)
    val fields = linkedMapOf<String, Any>()
    beginObject()
    while (hasNext()) {
        val name = nextName()
        require(fields.size < 11 && name.length <= 32 && name !in fields)
        fields[name] = when (peek()) {
            JsonToken.BEGIN_OBJECT -> readWireObject(depth + 1)
            JsonToken.BEGIN_ARRAY -> readWireArray(name, depth)
            JsonToken.STRING -> nextString()
            JsonToken.NUMBER -> WireNumber(nextString())
            else -> throw IllegalArgumentException()
        }
    }
    endObject()
    return WireObject(fields)
}

private fun JsonReader.readWireArray(name: String, depth: Int): List<Any> {
    val maximum = when (name) {
        "roads", "hazards" -> MAX_RECORDS
        "vertices" -> MAX_VERTICES
        "directions" -> 2
        else -> throw IllegalArgumentException()
    }
    val values = mutableListOf<Any>()
    beginArray()
    while (hasNext()) {
        require(values.size < maximum)
        values.add(if (name == "directions") {
            require(peek() == JsonToken.NUMBER)
            WireNumber(nextString())
        } else readWireObject(depth + 1))
    }
    endArray()
    return values
}
