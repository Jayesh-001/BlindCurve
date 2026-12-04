package com.blindcurve.app.remote

import com.blindcurve.app.domain.encounter.Encounter
import com.blindcurve.app.domain.encounter.EncounterKind
import com.blindcurve.app.domain.encounter.EncounterPrediction
import com.blindcurve.app.domain.encounter.EncounterRoad
import com.blindcurve.app.domain.encounter.SignedBenchPeer
import com.blindcurve.app.domain.encounter.StationTrack

internal data class BenchPrediction(val freshUntil: Long, val encounter: Encounter)

/** A single enrollment owns both the signed admission history and the volatile peer cache. */
internal class MqttEncounterBench(
    private val peer: SignedBenchPeer, private val road: EncounterRoad, private val nowMillis: () -> Long,
) {
    private val cache = SyntheticPeerCache()
    private var own: StationTrack? = null
    private var held: Evidence? = null

    private data class Evidence(val own: StationTrack?, val peer: StationTrack?, val freshUntil: Long)

    @Synchronized
    fun published(track: StationTrack) {
        own = track
    }

    @Synchronized
    fun receive(packet: BenchPacket): Boolean {
        val now = nowMillis()
        if (!peer.accept(packet.topic, packet.payload, now)) return false
        held = null
        peer.observation(now)?.let { cache.update(it, now) }
        return true
    }

    @Synchronized
    fun at(): BenchPrediction {
        val now = nowMillis()
        val evidence = evidence(now) ?: held?.takeIf { now < it.freshUntil }
            ?: return BenchPrediction(0L, Encounter(EncounterKind.UNKNOWN))
        return BenchPrediction(evidence.freshUntil, EncounterPrediction.predict(evidence.own, evidence.peer, road, now))
    }

    @Synchronized
    fun interrupted() {
        // Keep the last qualified evidence as a separate snapshot, never as a new-link movement baseline.
        if (held == null) held = evidence(nowMillis())
        clearLive()
    }

    @Synchronized
    fun clear() {
        held = null
        clearLive()
    }

    private fun evidence(now: Long): Evidence? {
        val fresh = cache.fresh(now).singleOrNull() ?: return null
        return Evidence(own, peer.track(now), fresh.eligibleUntil)
    }

    private fun clearLive() {
        own = null
        cache.clear()
        peer.disconnected()
    }
}
