package com.blindcurve.app.domain.encounter

import kotlin.math.abs
import kotlin.math.withSign
import kotlin.math.sqrt

internal enum class MotionQuality { MOVING, STOPPED, UNKNOWN }
internal enum class EncounterKind { UNKNOWN, NO_WITNESS, ONCOMING, STOPPED }

internal data class StationTrack(
    val geometry: String, val branch: String, val lo: Double, val hi: Double,
    val speedLo: Double, val speedHi: Double, val direction: Int,
    val captureLo: Long, val captureHi: Long, val expires: Long,
    val quality: MotionQuality = MotionQuality.MOVING,
)

internal data class Encounter(
    val kind: EncounterKind, val time: Double = 0.0, val station: Double = 0.0,
    val distance: Double = 0.0, val closingSpeed: Double = 0.0, val expires: Long = 0,
)

internal data class EncounterRoad(
    val geometry: String, val branch: String, val length: Double, val entry: Double, val exit: Double,
)

internal object EncounterPrediction {
    private const val HORIZON = 6.0
    private const val EPS = 1e-9
    private val unknown = Encounter(EncounterKind.UNKNOWN)
    private val noWitness = Encounter(EncounterKind.NO_WITNESS)

    private fun eligible(track: StationTrack, road: EncounterRoad, now: Long): Boolean =
        track.geometry == road.geometry && track.branch == road.branch &&
            track.captureLo in 0..now && track.captureHi >= track.captureLo &&
            track.captureHi - track.captureLo <= 200 &&
            now - track.captureLo <= 1000 && now < track.expires &&
            track.lo in 0.0..track.hi && track.hi <= road.length && track.hi - track.lo <= 24 &&
            track.speedLo in 0.0..track.speedHi && track.speedHi <= 25 &&
            when (track.quality) {
                MotionQuality.MOVING -> track.direction in setOf(-1, 1) && track.speedHi > .5
                MotionQuality.STOPPED -> track.speedHi <= .5
                MotionQuality.UNKNOWN -> false
            }

    fun predict(ego: StationTrack?, peer: StationTrack?, road: EncounterRoad, now: Long): Encounter {
        if (!road.length.isFinite() || road.entry !in 0.0..road.exit || road.exit > road.length ||
            ego == null || peer == null || !eligible(ego, road, now) || !eligible(peer, road, now)
        ) return unknown
        val (aLo, aHi) = bounds(ego, now)
        val (bLo, bHi) = bounds(peer, now)
        val stopped = peer.quality == MotionQuality.STOPPED
        if (ego.quality == MotionQuality.STOPPED) return noWitness
        if (stopped) {
            if (peer.lo < road.entry || peer.hi > road.exit) return noWitness
        } else {
            if (ego.direction == peer.direction) return noWitness
            val plus = if (ego.direction == 1) aLo to aHi else bLo to bHi
            val minus = if (ego.direction == 1) bLo to bHi else aLo to aHi
            if (plus.second.at(0.0) >= minus.first.at(0.0)) {
                return if (plus.first.at(0.0) > minus.second.at(0.0) + EPS) noWitness else unknown
            }
        }
        val lower = listOf(aLo, bLo, Bound(road.entry))
        val upper = listOf(aHi, bHi, Bound(road.exit))
        val cuts = (listOf(0.0, HORIZON) + (lower + upper).mapNotNull { it.cut() }).distinct().sorted()
        var indeterminate = false
        for ((left, right) in cuts.zipWithNext()) {
            val anchor = (left + right) / 2
            val roots = lower.flatMap { l ->
                upper.flatMap { u -> (l.curve(anchor) - u.curve(anchor)).roots().map { anchor + it } }
            }.filter { it > left && it < right }
            val edges = (listOf(left, right) + roots).distinct().sorted()
            val probes = (edges + edges.zipWithNext { a, b -> (a + b) / 2 }).sorted()
            for (t in probes) {
                val lo = lower.maxOf { it.at(t) }
                val hi = upper.minOf { it.at(t) }
                if (lo <= hi) {
                    val distance = abs((aLo.at(0.0) + aHi.at(0.0) - bLo.at(0.0) - bHi.at(0.0)) / 2)
                    val closing = (ego.speedLo + ego.speedHi + if (stopped) 0.0 else peer.speedLo + peer.speedHi) / 2
                    val oldest = minOf(ego.captureLo, peer.captureLo)
                    val ageDeadline = oldest + minOf(1001L, Long.MAX_VALUE - oldest)
                    return Encounter(if (stopped) EncounterKind.STOPPED else EncounterKind.ONCOMING,
                        t, (lo + (hi - lo) / 2).coerceIn(road.entry, road.exit), distance, closing,
                        minOf(ego.expires, peer.expires, ageDeadline))
                }
                if (lo - hi <= EPS) indeterminate = true
            }
        }
        return if (indeterminate) unknown else noWitness
    }

    private fun bounds(track: StationTrack, now: Long): Pair<Bound, Bound> {
        if (track.quality == MotionQuality.STOPPED) return Bound(track.lo) to Bound(track.hi)
        val plus = track.direction == 1
        val slow = Bound(if (plus) track.lo else track.hi, track.direction, track.speedLo, -5.0,
            (now - minOf(now, track.captureHi)) / 1000.0)
        val fast = Bound(if (plus) track.hi else track.lo, track.direction, track.speedHi, 2.0,
            (now - track.captureLo) / 1000.0)
        return if (plus) slow to fast else fast to slow
    }

    private data class Bound(
        val origin: Double, val sign: Int = 0, val speed: Double = 0.0,
        val acceleration: Double = 0.0, val age: Double = 0.0,
    ) {
        private val limit = if (acceleration < 0) 0.0 else 25.0
        private val cap = if (acceleration == 0.0) Double.POSITIVE_INFINITY else (limit - speed) / acceleration
        fun cut() = (cap - age).takeIf { it > 0 && it < HORIZON }
        fun at(t: Double) = curve(t).constant
        fun curve(t: Double): Quadratic {
            val elapsed = t + age
            val active = minOf(elapsed, cap)
            val distance = speed * active + acceleration * active * active / 2 + limit * (elapsed - active)
            return Quadratic(origin + sign * distance, sign * (speed + acceleration * active),
                if (elapsed < cap) sign * acceleration / 2 else 0.0)
        }
    }

    private data class Quadratic(val constant: Double, val linear: Double, val square: Double) {
        operator fun minus(other: Quadratic) =
            Quadratic(constant - other.constant, linear - other.linear, square - other.square)

        fun roots(): List<Double> {
            if (square == 0.0) return if (linear == 0.0) emptyList() else listOf(-constant / linear)
            val discriminant = linear * linear - 4 * square * constant
            if (discriminant < 0) return emptyList()
            val q = -(linear + sqrt(discriminant).withSign(linear)) / 2
            return if (q == 0.0) listOf(0.0) else listOf(q / square, constant / q)
        }
    }
}
