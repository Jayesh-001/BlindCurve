package com.blindcurve.app.domain.encounter

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.sqrt

class EncounterParityTest {
    @Test
    fun sharedFixturesAgreeWithIndependentExpectations() {
        val resource = checkNotNull(javaClass.getResourceAsStream("/encounter-parity.csv"))
        val road = EncounterRoad("fixture-v1", "main", 350.0, 120.0, 200.0)
        val cases = resource.bufferedReader().use { it.readLines().drop(1).filter(String::isNotBlank) }
        check(cases.size >= 19)
        for (row in cases) {
            val f = row.split(",")
            val now = f[12].toLong()
            val ego = StationTrack(road.geometry, road.branch, f[1].toDouble(), f[2].toDouble(),
                10.0, 10.0, f[3].toInt(), now, now, 3000)
            val quality = MotionQuality.valueOf(f[7])
            val speed = if (quality == MotionQuality.STOPPED) 0.0 else 10.0
            val peer = StationTrack(road.geometry, f[8], f[4].toDouble(), f[5].toDouble(),
                speed, speed, f[6].toInt(), f[9].toLong(), f[10].toLong(), f[11].toLong(), quality)
            val result = EncounterPrediction.predict(ego, peer, road, now)
            assertEquals(f[0], EncounterKind.valueOf(f[13]), result.kind)
            if (f[0] == "closed_exit" || f[0] == "closed_horizon") {
                val exit = f[0] == "closed_exit"
                assertEquals(if (exit) 1.0 else 6.0, result.time, 1e-8)
                assertEquals(if (exit) 200.0 else 146.0, result.station, 1e-8)
            }
            if (f[0] == "opposing") {
                assertEquals((-10 + sqrt(220.0)) / 2, result.time, 1e-8)
                assertEquals(130.0, result.station, 1e-8)
                assertEquals(20.0, result.closingSpeed, 0.0)
                assertEquals(2001L, result.expires)
            }
        }
    }

    @Test
    fun fixtureActivatesOnceAndExpiresWithoutRefreshingPeer() {
        val demo = SyntheticEncounter(1000)
        assertEquals(EncounterKind.ONCOMING, demo.at(1000).kind)
        assertEquals(EncounterKind.ONCOMING, demo.at(2000).kind)
        assertEquals(EncounterKind.UNKNOWN, demo.at(2001).kind)
        assertEquals(EncounterKind.UNKNOWN, demo.at(2000).kind)
    }
}
