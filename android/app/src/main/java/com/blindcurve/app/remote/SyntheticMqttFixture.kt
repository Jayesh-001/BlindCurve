package com.blindcurve.app.remote

import com.blindcurve.app.domain.encounter.EncounterRoad
import com.blindcurve.app.domain.encounter.StationTrack
import com.blindcurve.app.domain.encounter.SyntheticPeerObservation
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import org.json.JSONObject

/** The only outbound source is the existing synthetic fixture bundled in debug builds. */
internal class SyntheticMqttFixture(lines: List<String>, private val key: KeyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()) {
    val road = EncounterRoad(lines[3], lines[1], lines[4].toDouble(), lines[5].toDouble(), lines[6].toDouble())
    val version = lines[2]
    val publicKey = key.public.encoded.takeLast(32).joinToString("") { "%02x".format(it) }
    private val samples = lines.subList(7, 9).map { line ->
        val envelope = JSONObject(line)
        Base64.getUrlDecoder().decode(envelope.getString("body")).toString(Charsets.US_ASCII)
    }

    private fun observation(slot: FixtureSlot, creator: Boolean): JSONObject = JSONObject(samples[1]).apply {
        // The existing offline replay's ego is at 100 m and its peer at the second signed sample.
        // Advance both roles on that same 10 m/s trajectory at the actual shared capture tick.
        val deltaMm = 10L * (slot.elapsedMillis - SECOND_CAPTURE_MS)
        if (creator) {
            val stationMm = 100_000L + deltaMm
            put("station_lo_mm", stationMm).put("station_hi_mm", stationMm).put("direction", 1)
        } else {
            put("station_lo_mm", getLong("station_lo_mm") - deltaMm)
            put("station_hi_mm", getLong("station_hi_mm") - deltaMm)
        }
    }

    fun ownTrack(slot: FixtureSlot, creator: Boolean, captured: Long, deadline: Long): StationTrack {
        val row = observation(slot, creator)
        return StationTrack(road.geometry, road.branch, row.getLong("station_lo_mm") / 1000.0,
            row.getLong("station_hi_mm") / 1000.0, 10.0, 10.0, row.getInt("direction"),
            captured, captured, minOf(deadline, captured + 1000))
    }

    fun packet(scope: String, origin: String, sequence: Long, captured: Long,
        slot: FixtureSlot? = null, creator: Boolean = false): ByteArray {
        val row = if (slot == null) JSONObject(samples[((sequence - 1) % samples.size).toInt()])
            else observation(slot, creator)
        val body = row.put("scope", scope).put("origin", origin).put("sequence", sequence)
            .put("capture_ms", captured).put("expires_ms", captured + 1000L)
            .toString().toByteArray(Charsets.US_ASCII)
        val signature = Signature.getInstance("Ed25519").run {
            initSign(key.private)
            update("BlindCurve synthetic bench MQTT v1\u0000".toByteArray(Charsets.US_ASCII))
            update(body)
            sign()
        }
        val encoder = Base64.getUrlEncoder().withoutPadding()
        return JSONObject().put("body", encoder.encodeToString(body))
            .put("signature", encoder.encodeToString(signature)).toString().toByteArray(Charsets.US_ASCII)
    }
}

private const val SECOND_CAPTURE_MS = 1100L

internal data class FixtureSlot(val sequence: Long, val elapsedMillis: Long) {
    companion object {
        fun at(serverTick: Long): FixtureSlot? {
            if (serverTick < 0) return null
            val sample = when (serverTick % 4000L) {
                in 0L..250L -> 0
                in SECOND_CAPTURE_MS..1350L -> 1
                else -> return null
            }
            return FixtureSlot(serverTick / 4000 * 2 + sample + 1, serverTick % 4000)
        }
    }
}

/** Admission owns replay state. This cache only owns the latest, currently eligible samples. */
internal class SyntheticPeerCache(private val capacity: Int = 8) {
    init { require(capacity > 0) }
    private val latest = mutableMapOf<String, SyntheticPeerObservation>()

    fun update(sample: SyntheticPeerObservation, now: Long) {
        fresh(now)
        if (sample.eligibleUntil <= now || sample.sequence <= (latest[sample.origin]?.sequence ?: 0)) return
        if (sample.origin !in latest && latest.size == capacity) return
        latest[sample.origin] = sample
    }

    fun fresh(now: Long): List<SyntheticPeerObservation> {
        latest.values.removeAll { now < it.captureEarliest || now >= it.eligibleUntil }
        return latest.values.toList()
    }

    fun clear() = latest.clear()
}
