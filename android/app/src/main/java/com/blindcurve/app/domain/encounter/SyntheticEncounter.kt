package com.blindcurve.app.domain.encounter

/** One isolated stationary developer run. No service, live location, MQTT, or audio dependency. */
internal class SyntheticEncounter(start: Long) {
    private val road = EncounterRoad("synthetic-encounter-v1", "fixture", 350.0, 120.0, 200.0)
    private val ego = StationTrack(road.geometry, road.branch, 100.0, 100.0, 10.0, 10.0, 1, start, start, start + 1001)
    private val peer = ego.copy(lo = 160.0, hi = 160.0, direction = -1)
    private var lastTick = start
    private var retired = false

    fun at(now: Long): Encounter {
        if (now < lastTick || now >= peer.expires) retired = true
        lastTick = now
        return EncounterPrediction.predict(ego, peer.takeUnless { retired }, road, now)
    }
}
