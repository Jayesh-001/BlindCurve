package com.blindcurve.app.domain.bend

import com.blindcurve.app.domain.GeoPoint
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sqrt

internal data class PointM(val east: Double, val north: Double) {
    operator fun minus(other: PointM) = PointM(east - other.east, north - other.north)
    operator fun plus(other: PointM) = PointM(east + other.east, north + other.north)
    operator fun times(factor: Double) = PointM(east * factor, north * factor)
    infix fun dot(other: PointM) = east * other.east + north * other.north
    fun length() = hypot(east, north)
}

internal data class StationInterval(val lo: Double, val hi: Double) {
    operator fun contains(station: Double) = station in lo..hi
    fun overlap(other: StationInterval): StationInterval? {
        val low = maxOf(lo, other.lo)
        val high = minOf(hi, other.hi)
        return StationInterval(low, high).takeIf { low <= high }
    }
}

internal fun List<StationInterval>.merged(): List<StationInterval> {
    val result = mutableListOf<StationInterval>()
    for (part in sortedBy { it.lo }) {
        val last = result.lastOrNull()
        if (last != null && part.lo <= last.hi + 1e-8) {
            result[result.lastIndex] = StationInterval(last.lo, maxOf(last.hi, part.hi))
        } else result.add(part)
    }
    return result
}

internal class LocalFrame(private val origin: GeoPoint) {
    private val metresPerDegree = Math.PI * 6_371_000 / 180
    private val eastPerDegree = metresPerDegree * cos(Math.toRadians(origin.latitude))

    init {
        require(origin.latitude in -85.0..85.0 && origin.longitude in -180.0..180.0)
    }

    fun local(point: GeoPoint): PointM? {
        if (point.latitude !in -90.0..90.0 || point.longitude !in -180.0..180.0) return null
        return PointM(
            wrapLongitude(point.longitude - origin.longitude) * eastPerDegree,
            (point.latitude - origin.latitude) * metresPerDegree,
        ).takeIf { it.length() <= 2_000 }
    }

    fun geographic(point: PointM) = GeoPoint(
        origin.latitude + point.north / metresPerDegree,
        wrapLongitude(origin.longitude + point.east / eastPerDegree),
    )

    private fun wrapLongitude(degrees: Double) =
        if (degrees > 180) degrees - 360 else if (degrees < -180) degrees + 360 else degrees
}

internal data class RoadKey(val id: String, val version: String)
internal data class BendKey(val road: RoadKey, val zoneId: String)
internal data class BlindTurn(val key: BendKey, val zone: StationInterval, val directions: Set<Int>)

internal class Road(
    val key: RoadKey,
    val frame: LocalFrame,
    points: List<PointM>,
    referenceStations: List<Double>?,
    val mapErrorM: Double,
) {
    private class Edge(val a: PointM, val b: PointM, val from: Double, val to: Double) {
        val delta = b - a
        val length = delta.length()
        val lengthSquared = delta dot delta
        val station = StationInterval(from, to)
        fun at(u: Double) = from + u * (to - from)
        fun parameter(p: PointM) = ((p - a) dot delta) / lengthSquared

        fun intersect(p: PointM, radius: Double): StationInterval? {
            val along = parameter(p)
            val perpendicular = (p - (a + delta * along)).length()
            if (perpendicular > radius) return null
            val spread = sqrt(maxOf(0.0, radius * radius - perpendicular * perpendicular)) / length
            val lo = maxOf(0.0, along - spread)
            val hi = minOf(1.0, along + spread)
            return if (lo <= hi) StationInterval(at(lo), at(hi)) else null
        }

        fun orientedCourse(sign: Int): Double = Math.toDegrees(atan2(delta.east * sign, delta.north * sign))
    }

    private val edges: List<Edge>
    val lengthM: Double

    init {
        require(points.size in 2..4096 && mapErrorM in 0.0..25.0)
        require(points.all { it.length() <= 2_000 })
        val chords = points.zipWithNext { a, b -> (b - a).length() }
        require(chords.all { it > 1e-6 })
        val stations = referenceStations ?: chords.runningFold(0.0, Double::plus)
        require(stations.size == points.size && stations.first() == 0.0 && stations.all(Double::isFinite))
        require(chords.indices.all {
            val increment = stations[it + 1] - stations[it]
            increment >= chords[it] - 1e-7 && increment <= chords[it] * 1.01 + 1e-7
        })
        edges = chords.indices.map { Edge(points[it], points[it + 1], stations[it], stations[it + 1]) }
        lengthM = stations.last()
    }

    fun candidateStations(point: GeoPoint, radiusM: Double): List<StationInterval> {
        val local = frame.local(point) ?: return emptyList()
        return edges.mapNotNull { it.intersect(local, radiusM) }.merged()
    }

    fun projectedStation(point: GeoPoint): Double? {
        val local = frame.local(point) ?: return null
        return edges.minByOrNull { edge ->
            (local - (edge.a + edge.delta * edge.parameter(local).coerceIn(0.0, 1.0))).length()
        }?.let { it.at(it.parameter(local).coerceIn(0.0, 1.0)) }
    }

    fun permitsCourse(interval: StationInterval, sign: Int, bearing: Double): Boolean =
        edges.any {
            it.station.overlap(interval) != null &&
                abs(((it.orientedCourse(sign) - bearing + 540) % 360) - 180) <= 60
        }

    fun geographicAt(station: Double): GeoPoint {
        val edge = edges.first { station in it.station }
        return frame.geographic(edge.a + edge.delta * ((station - edge.from) / (edge.to - edge.from)))
    }
}

internal enum class HazardSource { VERIFIED_OFFLINE, SYNTHETIC_DEMO, VERIFIED_REMOTE }
internal data class HazardBundle(val source: HazardSource, val roads: List<Road>, val turns: List<BlindTurn>) {
    init {
        require(roads.isNotEmpty() && roads.map { it.key }.toSet().size == roads.size)
        require(source == HazardSource.VERIFIED_REMOTE || roads.map { it.key.id }.toSet().size == roads.size)
        require(turns.isNotEmpty() && turns.map { it.key }.distinct().size == turns.size)
        require(turns.all { turn ->
            val road = roads.singleOrNull { it.key == turn.key.road }
            road != null && turn.zone.lo >= 0 && turn.zone.hi <= road.lengthM &&
                turn.zone.hi > turn.zone.lo && turn.directions.isNotEmpty() && turn.directions.all { it == -1 || it == 1 }
        })
    }
}
