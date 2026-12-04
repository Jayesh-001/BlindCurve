package com.blindcurve.app.remote

import android.content.Context
import android.os.SystemClock
import com.blindcurve.app.domain.encounter.BenchClock
import com.blindcurve.app.domain.encounter.EncounterKind
import com.blindcurve.app.domain.encounter.SyntheticEncounterCue
import com.blindcurve.app.platform.AdvisoryAudioPreference
import com.blindcurve.app.platform.OfflineAdvisoryAudio
import com.blindcurve.app.domain.encounter.SignedBenchPeer
import java.io.IOException
import java.security.GeneralSecurityException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONException
import org.json.JSONObject

internal data class MqttBenchView(
    val status: MqttBenchStatus = MqttBenchStatus.DISCONNECTED,
    val freshPeers: Int = 0,
    val freshUntil: Long = 0,
    val encounterUntil: Long = 0,
    val invitation: String? = null,
    val active: Boolean = false,
    val tripId: String? = null,
    val lease: AccountLease? = null,
)

internal class MqttBenchRuntime(private val context: Context, private val account: AccountSession, http: BackendHttp) {
    private val platform = mqttBenchPlatform(context, http.originKey)
    val configured = platform != null && http.configured && SignedBenchPeer.platformAvailable()
    private val request = MutableStateFlow<Consent?>(null)
    private val current = MutableStateFlow(MqttBenchView())
    val view = current.asStateFlow()
    private var tripOwner: String? = null

    private class Consent(val trip: String, val account: AccountLease, val scope: String?, val invitation: String?)

    @Synchronized
    fun allow(trip: String, pairCode: String? = null): Boolean {
        val lease = account.lease() ?: return false
        if (!configured || tripOwner != trip || current.value.active) return false
        val parts = pairCode?.trim()?.split(':')
        if (parts != null && (parts.size != 2 || !benchId.matches(parts[0]) || !benchKey.matches(parts[1]))) return false
        current.value = MqttBenchView(status = MqttBenchStatus.CONNECTING, active = true, tripId = trip, lease = lease)
        request.value = Consent(trip, lease, parts?.get(0), parts?.get(1))
        return true
    }

    @Synchronized
    fun stop(trip: String) {
        if (request.value?.trip != trip) return
        request.value = null
        current.value = MqttBenchView()
    }

    suspend fun trackTrip(trip: String, eligible: () -> Boolean) = coroutineScope {
        val factory = platform ?: return@coroutineScope
        if (!configured) return@coroutineScope
        synchronized(this@MqttBenchRuntime) { tripOwner = trip }
        fun allowed(consent: Consent): Boolean =
            consent.trip == trip && request.value === consent && account.isCurrent(consent.account) && eligible()
        fun update(consent: Consent, change: (MqttBenchView) -> MqttBenchView) = synchronized(this@MqttBenchRuntime) {
            if (allowed(consent)) current.value = change(current.value)
        }
        launch {
            while (true) {
                request.value?.let { if (it.trip == trip && !allowed(it)) stop(trip) }
                request.value?.let { consent ->
                    update(consent) { view ->
                        if (view.freshPeers > 0 && SystemClock.elapsedRealtime() >= view.freshUntil)
                            view.copy(freshPeers = 0) else view
                    }
                }
                delay(100)
            }
        }
        try {
            combine(request, account.state) { pending, _ -> pending?.takeIf(::allowed) }
                .distinctUntilChanged().collectLatest { consent ->
                    if (consent == null || !allowed(consent)) return@collectLatest
                    var scope = consent.scope
                    var creatorKey: String? = null

                    try {
                        val fixture = withContext(Dispatchers.IO) {
                            context.assets.open("phase4b-wire.txt").bufferedReader().use { SyntheticMqttFixture(it.readLines()) }
                        }
                        val key = JSONObject().put("publicKey", fixture.publicKey)
                        val base = "/mqtt/bench/scopes"
                        if (scope == null) {
                            creatorKey = fixture.publicKey
                            val response = account.authorized(consent.account, base, key.toString(), 2048)
                            if (response.status != 201) throw BenchRejected()
                            val invite = JSONObject(response.body)
                            scope = invite.getString("scope").takeIf(benchId::matches) ?: throw BenchRejected()
                            val code = invite.getString("invitation").takeIf(benchKey::matches) ?: throw BenchRejected()
                            update(consent) { it.copy(invitation = "$scope:$code") }
                        } else {
                            val response = account.authorized(consent.account, "$base/$scope/join",
                                key.put("invitation", consent.invitation).toString(), 2048)
                            if (response.status !in 200..201) throw BenchRejected()
                        }
                        val enrolled = withTimeoutOrNull(120_000L) {
                            enroll(consent.account, "$base/$scope/credentials")
                        } ?: throw BenchRejected()
                        val grant = enrolled.credentials
                        if (grant.scope != scope || !allowed(consent)) throw BenchRejected()
                        update(consent) { it.copy(invitation = null) }
                        val deadline = grant.expiresAt + enrolled.offset - enrolled.rtt
                        val admission = SignedBenchPeer(grant.scope, grant.origin, grant.peerOrigin, enrolled.peerKey,
                            fixture.road, fixture.version,
                            BenchClock(1, enrolled.offset - enrolled.rtt, enrolled.offset + 100, deadline), deadline)
                        val bench = MqttEncounterBench(admission, fixture.road, SystemClock::elapsedRealtime)
                        val creator = consent.scope == null
                        fun eligibleNow() = allowed(consent) && SystemClock.elapsedRealtime() < deadline
                        coroutineScope {
                            val warnings = launch(Dispatchers.Main.immediate) {
                                OfflineAdvisoryAudio(context, OfflineAdvisoryAudio.Cue.SYNTHETIC_ENCOUNTER).use { audio ->
                                    val cue = SyntheticEncounterCue(audio)
                                    try {
                                        while (eligibleNow()) {
                                            val frame = bench.at()
                                            val encounterUntil = frame.encounter.expires
                                                .takeIf { frame.encounter.kind == EncounterKind.ONCOMING } ?: 0L
                                            update(consent) {
                                                if (it.status == MqttBenchStatus.EXPIRED ||
                                                    it.status == MqttBenchStatus.RETRY_LIMIT
                                                ) it else it.copy(freshPeers = if (frame.freshUntil == 0L) 0 else 1,
                                                    freshUntil = frame.freshUntil, encounterUntil = encounterUntil)
                                            }
                                            cue.update {
                                                eligibleNow() && AdvisoryAudioPreference.enabled(context) &&
                                                    bench.at().encounter.kind == EncounterKind.ONCOMING
                                            }
                                            delay(50)
                                        }
                                    } finally {
                                        cue.stop()
                                    }
                                }
                            }
                            try {
                                withContext(Dispatchers.IO) {
                                    var lastSequence = 0L
                                    MqttBenchTransport(SystemClock::elapsedRealtime,
                                        { SystemClock.elapsedRealtime() - enrolled.offset + enrolled.rtt }, factory)
                                        .run(grant, ::eligibleNow, onTick = { link ->
                                            for (index in 0 until 16) {
                                                val packet = link.receive() ?: break
                                                if (eligibleNow()) bench.receive(packet)
                                            }
                                            val now = SystemClock.elapsedRealtime()
                                            val captured = now - enrolled.offset
                                            val slot = FixtureSlot.at(captured)
                                            if (slot != null && slot.sequence > lastSequence && eligibleNow()) {
                                                lastSequence = slot.sequence
                                                link.send(fixture.packet(grant.scope, grant.origin, slot.sequence,
                                                    captured, slot, creator))
                                                if (eligibleNow()) bench.published(fixture.ownTrack(slot, creator, now, deadline))
                                            }
                                        }, onDisconnect = bench::interrupted) { state ->
                                            if (state == MqttBenchStatus.EXPIRED || state == MqttBenchStatus.RETRY_LIMIT) {
                                                bench.clear()
                                                update(consent) {
                                                    it.copy(status = state, freshPeers = 0, freshUntil = 0, encounterUntil = 0)
                                                }
                                            } else {
                                                update(consent) { it.copy(status = state) }
                                            }
                                        }
                                }
                            } finally {
                                bench.clear()
                                warnings.cancelAndJoin()
                            }
                        }
                    } catch (_: BenchRejected) {
                        update(consent) { it.copy(status = MqttBenchStatus.EXPIRED) }
                    } catch (_: IOException) {
                        update(consent) { it.copy(status = MqttBenchStatus.UNAVAILABLE) }
                    } catch (_: GeneralSecurityException) {
                        update(consent) { it.copy(status = MqttBenchStatus.UNAVAILABLE) }
                    } catch (_: JSONException) {
                        update(consent) { it.copy(status = MqttBenchStatus.UNAVAILABLE) }
                    } catch (_: IllegalArgumentException) {
                        update(consent) { it.copy(status = MqttBenchStatus.UNAVAILABLE) }
                    } finally {
                        update(consent) { it.copy(freshPeers = 0, freshUntil = 0, encounterUntil = 0, invitation = null, active = false) }
                        withContext(NonCancellable) {
                            try {
                                withTimeoutOrNull(1500) {
                                    val id = scope
                                    if (id != null) account.revokeBench(consent.account, id)
                                    else creatorKey?.let { key ->
                                        account.authorizedWithCurrentAccess(consent.account, "/mqtt/bench/scopes/abandon",
                                            JSONObject().put("publicKey", key).toString(), 2048)
                                    }
                                }
                            } catch (_: IOException) { /* Broker lease expiry bounds cleanup. */ }
                        }
                    }
                }
        } finally {
            synchronized(this@MqttBenchRuntime) {
                if (tripOwner == trip) tripOwner = null
                stop(trip)
            }
        }
    }

    private suspend fun enroll(lease: AccountLease, path: String): Enrollment {
        while (true) {
            val sent = SystemClock.elapsedRealtime()
            val response = account.authorized(lease, path, maxBytes = 2048)
            val received = SystemClock.elapsedRealtime()
            if (response.status == 200 && received - sent in 0..100) {
                val row = JSONObject(response.body)
                val scope = row.getString("scope")
                val peerKey = row.getString("peerPublicKey").takeIf(benchKey::matches) ?: throw BenchRejected()
                val serverTime = row.getLong("serverTime")
                val remaining = row.getLong("remainingMillis")
                if (serverTime !in 1..9_007_199_253_000_000L || remaining !in 1..120_000L) throw BenchRejected()
                val expiry = serverTime + remaining
                return Enrollment(BenchCredentials(scope, row.getString("origin"), row.getString("peerOrigin"),
                    row.getString("username"), row.getString("password"), expiry), peerKey, received - serverTime, received - sent)
            }
            if (response.status != 200 && response.status != 409) throw BenchRejected()
            delay(3500)
        }
    }

    private data class Enrollment(val credentials: BenchCredentials, val peerKey: String, val offset: Long, val rtt: Long)
}
