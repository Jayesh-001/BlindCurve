package com.blindcurve.app.domain.bend

import com.blindcurve.app.domain.LocationFix
import kotlin.math.abs

internal const val WARNING_FIX_AGE_NANOS = 1_000_000_000L
private const val MAX_HISTORY_GAP = 2_000_000_000L
private const val MIN_BASELINE = 800_000_000L
private const val SPEED_CAP = 25.0

internal enum class BendContext { NO_DATA, LOCATION_UNCERTAIN, BOUNDARY_UNCERTAIN, NO_ADVISORY, IN_BEND, AHEAD }
internal data class Approach(val key: BendKey, val context: BendContext, val distanceM: Double)
internal data class BendDecision(
    val context: BendContext,
    val approach: Approach? = null,
    val rearm: Set<BendKey> = emptySet(),
    val expiresAtNanos: Long? = null,
)

internal class BendMatcher(private val bundle: HazardBundle?) {
    private data class Match(val station: StationInterval, val at: Long, val speed: StationInterval?)
    private var lastAcquisition: Long? = null
    private var previous = emptyMap<RoadKey, List<StationInterval>>()
    private val history = mutableListOf<Match>()
    private var confirmedSign = 0
    private var latest = BendDecision(BendContext.LOCATION_UNCERTAIN)

    fun evaluate(fix: LocationFix?, now: Long): BendDecision {
        val data = bundle ?: return BendDecision(BendContext.NO_DATA)
        val at = fix?.acquiredElapsedRealtimeNanos
        val accuracy = fix?.horizontalAccuracyMeters
        val last = lastAcquisition
        if (fix == null || at == null || accuracy == null || !accuracy.isFinite() || accuracy < 0 ||
            fix.isMock == true || at <= 0 || at > now || now - at >= WARNING_FIX_AGE_NANOS
        ) return invalidate()
        if (last != null && at <= last) {
            return if (at == last && latest.expiresAtNanos?.let { now < it } == true) {
                latest.copy(rearm = emptySet())
            } else invalidate()
        }
        lastAcquisition = at
        val raw = data.roads.associate { road ->
            road.key to road.candidateStations(fix.position, 2 * accuracy.toDouble() + road.mapErrorM + 2)
        }.filterValues { it.isNotEmpty() }
        if (last != null && at - last > MAX_HISTORY_GAP) return invalidate(raw)
        val feasible = if (previous.isEmpty() || last == null) raw else {
            val reachable = SPEED_CAP * ((at - last) / 1_000_000_000.0)
            raw.mapValues { (key, parts) ->
                val expanded = previous[key].orEmpty().map { StationInterval(it.lo - reachable, it.hi + reachable) }
                parts.flatMap { part -> expanded.mapNotNull(part::overlap) }.merged()
            }.filterValues { it.isNotEmpty() }
        }
        if (feasible.isEmpty()) return invalidate(raw)
        val sameRoad = previous.keys.singleOrNull() == feasible.keys.singleOrNull()
        previous = feasible
        val match = feasible.entries.singleOrNull() ?: return invalidate(feasible)
        val station = match.value.singleOrNull() ?: return invalidate(feasible)
        if (station.hi - station.lo > 24.0000001) return invalidate(feasible)
        if (!sameRoad) clearMotion()
        val road = data.roads.single { it.key == match.key }
        val sign = direction(road, station, at, fix)
        return decide(data, road, station, sign, at).also { latest = it }
    }

    private fun direction(road: Road, station: StationInterval, at: Long, fix: LocationFix): Int {
        history.removeAll { at - it.at > MAX_HISTORY_GAP }
        val earlier = history.firstOrNull { at - it.at >= MIN_BASELINE }
        val speed = fix.speedInterval()
        val current = Match(station, at, speed)
        history.add(current)
        if (speed == null && fix.speedMetersPerSecond?.let { it == 0f || it > SPEED_CAP } == true) {
            resetTo(current)
            return 0
        }
        if (speed?.hi?.let { it <= 0.5 } == true) {
            // A stopped sample immediately suppresses approach; prolonged overlap also resets the baseline.
            val stable = earlier != null && history.dropWhile { it.at < earlier.at }.let { samples ->
                samples.all { it.speed?.hi?.let { upper -> upper <= 0.5 } == true } &&
                    samples.maxOf { it.station.lo } <= samples.minOf { it.station.hi }
            }
            if (stable || confirmedSign != 0) resetTo(current)
            return 0
        }
        if (earlier == null) return 0
        val lo = station.lo - earlier.station.hi
        val hi = station.hi - earlier.station.lo
        val sign = when {
            lo > 0.5 -> 1
            hi < -0.5 -> -1
            else -> return 0
        }
        if (confirmedSign != 0 && confirmedSign != sign) {
            resetTo(current)
            return 0
        }
        val seconds = (at - earlier.at) / 1_000_000_000.0
        val minSpeed = maxOf(0.0, (if (sign == 1) lo else -hi) / seconds - 5 * seconds / 2)
        val maxSpeed = minOf(SPEED_CAP, (if (sign == 1) hi else -lo) / seconds + 2 * seconds / 2)
        if (minSpeed > maxSpeed) {
            resetTo(current)
            return 0
        }
        val possible = StationInterval(minSpeed, maxSpeed)
        val compatible = if (speed == null) possible else possible.overlap(speed)
        if (compatible == null) {
            resetTo(current)
            return 0
        }
        val course = fix.travelBearingDegrees
        val courseError = fix.bearingAccuracyDegrees
        if (compatible.lo > 2 && course != null && courseError != null && courseError in 0f..15f &&
            !road.permitsCourse(station, sign, course.toDouble())
        ) {
            resetTo(current)
            return 0
        }
        confirmedSign = sign
        return sign
    }

    private fun decide(data: HazardBundle, road: Road, station: StationInterval, sign: Int, at: Long): BendDecision {
        val turns = data.turns.filter { it.key.road == road.key }
        val rearm = turns.filter {
            (sign == -1 && station.hi <= it.zone.lo - 30) || (sign == 1 && station.lo >= it.zone.hi + 30)
        }.map { it.key }.toSet()
        val deadline = at + WARNING_FIX_AGE_NANOS
        val inside = turns.firstOrNull { station.lo in it.zone && station.hi in it.zone }
        if (inside != null) return BendDecision(
            BendContext.IN_BEND, Approach(inside.key, BendContext.IN_BEND, 0.0), rearm, deadline,
        )
        if (turns.any { station.overlap(it.zone) != null }) {
            return BendDecision(BendContext.BOUNDARY_UNCERTAIN, rearm = rearm, expiresAtNanos = deadline)
        }
        val ahead = turns.mapNotNull {
            val distance = when {
                sign == 1 && sign in it.directions && station.hi < it.zone.lo -> it.zone.lo - station.lo
                sign == -1 && sign in it.directions && station.lo > it.zone.hi -> station.hi - it.zone.hi
                else -> return@mapNotNull null
            }
            if (distance <= 80) Approach(it.key, BendContext.AHEAD, distance) else null
        }.minByOrNull { it.distanceM }
        return BendDecision(ahead?.context ?: BendContext.NO_ADVISORY, ahead, rearm, deadline)
    }

    private fun invalidate(seed: Map<RoadKey, List<StationInterval>> = emptyMap()): BendDecision {
        previous = seed
        clearMotion()
        return BendDecision(BendContext.LOCATION_UNCERTAIN).also { latest = it }
    }

    private fun clearMotion() {
        history.clear()
        confirmedSign = 0
    }

    private fun resetTo(match: Match) {
        clearMotion()
        history.add(match)
    }

    private fun LocationFix.speedInterval(): StationInterval? {
        val speed = speedMetersPerSecond?.toDouble() ?: return null
        val error = speedAccuracyMetersPerSecond?.toDouble() ?: return null
        if (!speed.isFinite() || !error.isFinite() || speed < 0 || error < 0 || speed + error > SPEED_CAP) return null
        return StationInterval(maxOf(0.0, speed - error), speed + error)
    }
}
