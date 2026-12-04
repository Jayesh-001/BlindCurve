package com.blindcurve.app.domain.encounter

import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

internal data class BenchClock(val version: Long, val lowOffset: Long, val highOffset: Long, val expiry: Long)
internal data class SyntheticPeerObservation(
    val origin: String, val sequence: Long, val captureEarliest: Long, val captureLatest: Long,
    val eligibleUntil: Long, val stationLowMm: Long, val stationHighMm: Long, val direction: Int?,
    val speedMilliMps: Int?, val uncertaintyMm: Long,
)

internal data class PeerDiagnostics(val upperAgeMs: Long?, val clockWidthMs: Long, val rejected: Int, val expired: Int)

/** Single-owner admission for a privately provisioned synthetic peer. Never accepts live location. */
internal class SignedBenchPeer(
    private val scope: String,
    local: String,
    private val peer: String,
    rawKey: String,
    private val road: EncounterRoad,
    private val version: String,
    private val clock: BenchClock,
    private val authorityEnd: Long,
) {
    val topic = "bc/v1/$scope/$peer"
    private val key = publicKey(rawKey)
    private val history = ArrayDeque<Sample>()
    private var latest: Sample? = null
    private var sequence = 0L
    private var capture = -1L
    private var lastNow = -1L
    private var retired = false
    private var rejected = 0
    private var expired = 0

    init {
        require(listOf(local, peer, scope).all { id.matches(it) } && local != peer)
        require(clock.lowOffset in -MAX_TICK..MAX_TICK && clock.highOffset in -MAX_TICK..MAX_TICK)
        require(clock.highOffset - clock.lowOffset in 0..200)
    }

    private fun operational(now: Long): Boolean {
        if (now < lastNow || now !in 0..MAX_TICK || now >= minOf(clock.expiry, authorityEnd)) {
            retired = true
            disconnected()
        }
        lastNow = now
        return !retired
    }

    fun accept(incomingTopic: String, bytes: ByteArray, now: Long): Boolean {
        val admitted = admit(incomingTopic, bytes, now)
        if (!admitted && rejected < Int.MAX_VALUE) rejected++
        return admitted
    }

    private fun admit(incomingTopic: String, bytes: ByteArray, now: Long): Boolean {
        if (!operational(now) || incomingTopic != topic || bytes.size !in 1..2048) return false
        val payload = parse(bytes) ?: return false
        if (payload.scope != scope || payload.origin != peer || payload.sequence <= sequence ||
            payload.capture <= capture || !fresh(payload, now)
        ) return false
        val last = history.lastOrNull()
        val moving = payload.direction != null && payload.hi - payload.lo <= 24000 &&
            (payload.speed == null || payload.speed in 501..25000)
        if (!moving ||
            last != null && (payload.capture - last.capture > 2000 || payload.direction != last.direction)
        ) history.clear()
        if (moving) {
            if (history.size == 32) history.removeFirst()
            history.addLast(payload)
        }
        latest = payload
        sequence = payload.sequence
        capture = payload.capture
        return true
    }

    fun track(now: Long): StationTrack? {
        if (!operational(now)) return null
        val last = history.lastOrNull() ?: return null
        if (!fresh(last, now)) {
            if (expired < Int.MAX_VALUE) expired++
            disconnected()
            return null
        }
        val prior = history.firstOrNull { last.capture - it.capture in 800..2000 } ?: return null
        val sign = last.direction ?: return null
        val a = sign * (last.lo - prior.hi) / 1000.0
        val b = sign * (last.hi - prior.lo) / 1000.0
        if (minOf(a, b) <= .5) return null
        val seconds = (last.capture - prior.capture) / 1000.0
        val slow = maxOf(0.0, minOf(a, b) / seconds - 5 * seconds / 2)
        val fast = minOf(25.0, maxOf(a, b) / seconds + 2 * seconds / 2)
        if (slow > fast) return null
        return StationTrack(road.geometry, road.branch, last.lo / 1000.0, last.hi / 1000.0, slow, fast,
            sign, last.capture + clock.lowOffset, last.capture + clock.highOffset, deadline(last))
    }

    fun observation(now: Long): SyntheticPeerObservation? {
        if (!operational(now)) return null
        val sample = latest?.takeIf { fresh(it, now) } ?: return null
        return SyntheticPeerObservation(peer, sample.sequence, sample.capture + clock.lowOffset,
            sample.capture + clock.highOffset, minOf(deadline(sample), sample.capture + clock.lowOffset + 1001),
            sample.lo, sample.hi, sample.direction, sample.speed, sample.uncertainty)
    }

    fun disconnected() {
        history.clear()
        latest = null
    }

    fun diagnostics(now: Long): PeerDiagnostics = PeerDiagnostics(
        history.lastOrNull()?.takeIf { !retired && now >= lastNow && fresh(it, now) }
            ?.let { now - (it.capture + clock.lowOffset) },
        clock.highOffset - clock.lowOffset, rejected, expired,
    )

    private fun deadline(sample: Sample) = minOf(authorityEnd, clock.expiry, sample.expiry + clock.lowOffset)
    private fun fresh(sample: Sample, now: Long): Boolean {
        val early = sample.capture + clock.lowOffset
        return early >= 0 && now - early in 0..1000 && now < deadline(sample)
    }

    private fun parse(bytes: ByteArray): Sample? {
        val envelope = objectFields(bytes) ?: return null
        if (envelope.keys != setOf("body", "signature")) return null
        val body = base64(envelope.getValue("body")) ?: return null
        val signature = base64(envelope.getValue("signature")) ?: return null
        if (signature.size != 64 || !verified(key, body, signature)) return null
        val fields = objectFields(body) ?: return null
        if (fields.keys != fieldNames) return null
        fun number(name: String) = fields[name]?.toLongOrNull()
        fun optional(name: String, range: LongRange): Boolean = fields[name] == "null" || number(name)?.let { it in range } == true
        if (number("version") != 1L || number("mapping") != clock.version ||
            fields["route"] != "\""+road.branch+"\"" || fields["geometry_version"] != "\""+version+"\"" ||
            fields["geometry_digest"] != "\""+road.geometry+"\"" ||
            !optional("speed_milli_mps", 0L..70000L) ||
            (number("horizontal_uncertainty_mm") ?: 0) !in 1L..100000L ||
            fields["direction"] !in setOf("null", "-1", "1")
        ) return null
        val seq = number("sequence") ?: return null
        val acquired = number("capture_ms") ?: return null
        val expiry = number("expires_ms") ?: return null
        val lo = number("station_lo_mm") ?: return null
        val hi = number("station_hi_mm") ?: return null
        if (!fields.getValue("scope").startsWith('"') || !fields.getValue("origin").startsWith('"')) return null
        if (seq !in 1..MAX_TICK || acquired !in 0..MAX_TICK || expiry !in 0..MAX_TICK ||
            expiry - acquired !in 1..2000 || lo < 0 || hi < lo || hi > (road.length * 1000).toLong()
        ) return null
        return Sample(fields.getValue("scope").removeSurrounding("\""), fields.getValue("origin").removeSurrounding("\""),
            seq, acquired, expiry, lo, hi, number("direction")?.toInt(), number("speed_milli_mps")?.toInt(), requireNotNull(number("horizontal_uncertainty_mm")))
    }

    private data class Sample(val scope: String, val origin: String, val sequence: Long, val capture: Long,
        val expiry: Long, val lo: Long, val hi: Long, val direction: Int?, val speed: Int?, val uncertainty: Long)

    companion object {
        fun platformAvailable(): Boolean = try {
            KeyFactory.getInstance("Ed25519")
            Signature.getInstance("Ed25519")
            true
        } catch (_: GeneralSecurityException) { false }

        private const val MAX_TICK = 9007199254740991L
        private val id = Regex("[a-f0-9]{32}")
        private val fieldNames = setOf("version", "scope", "origin", "sequence", "capture_ms", "expires_ms", "mapping",
            "station_lo_mm", "station_hi_mm", "horizontal_uncertainty_mm", "direction", "speed_milli_mps",
            "route", "geometry_version", "geometry_digest")
        private val field = Regex("""[ \t\r\n]*"([a-z_]+)"[ \t\r\n]*:[ \t\r\n]*("[A-Za-z0-9_-]+"|-?(?:0|[1-9][0-9]*)|null)[ \t\r\n]*""")
        private val alphabet = Regex("[A-Za-z0-9_-]+")

        // Wire v1 values fit a flat ASCII subset. Reject duplicates, escapes, nested values and trailing commas.
        private fun objectFields(bytes: ByteArray): Map<String, String>? {
            if (bytes.any { it < 0 }) return null
            val source = bytes.toString(Charsets.US_ASCII).trim(' ', '\t', '\r', '\n')
            if (!source.startsWith("{") || !source.endsWith("}")) return null
            val result = mutableMapOf<String, String>()
            for (part in source.substring(1, source.length - 1).split(',')) {
                val match = field.matchEntire(part) ?: return null
                if (result.put(match.groupValues[1], match.groupValues[2]) != null) return null
            }
            return result
        }

        private fun base64(token: String): ByteArray? {
            val encoded = token.removeSurrounding("\"")
            if (token == encoded || !alphabet.matches(encoded)) return null
            return try {
                Base64.getUrlDecoder().decode(encoded).takeIf {
                    Base64.getUrlEncoder().withoutPadding().encodeToString(it) == encoded
                }
            } catch (_: IllegalArgumentException) { null }
        }

        private fun publicKey(hex: String): PublicKey? {
            if (!Regex("[a-f0-9]{64}").matches(hex)) return null
            val prefix = byteArrayOf(0x30, 0x2a, 0x30, 5, 6, 3, 0x2b, 0x65, 0x70, 3, 0x21, 0)
            val raw = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            return try {
                KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(prefix + raw))
            } catch (_: GeneralSecurityException) { null }
        }

        private fun verified(key: PublicKey?, body: ByteArray, signature: ByteArray): Boolean {
            if (key == null) return false
            return try {
                Signature.getInstance("Ed25519").run {
                    initVerify(key)
                    update("BlindCurve synthetic bench MQTT v1\u0000".toByteArray(Charsets.US_ASCII))
                    update(body)
                    verify(signature)
                }
            } catch (_: GeneralSecurityException) { false }
        }
    }
}
