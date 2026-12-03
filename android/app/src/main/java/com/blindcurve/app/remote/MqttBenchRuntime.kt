package com.blindcurve.app.remote

import android.content.Context
import android.os.SystemClock
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

internal class MqttBenchRuntime(context: Context, private val account: AccountSession, http: BackendHttp) {
    private val platform = mqttBenchPlatform(context)
    val configured = platform != null && http.configured
    private val request = MutableStateFlow<Consent?>(null)
    private val current = MutableStateFlow(MqttBenchStatus.DISCONNECTED)
    private val consentLock = Any()
    val status = current.asStateFlow()

    private class Consent(
        val trip: String,
        val account: AccountLease,
        val scope: String,
        val invitation: String,
        val publicKey: String,
    )

    fun allow(trip: String, scope: String, invitation: String, publicKey: String): Boolean = synchronized(consentLock) {
        val lease = account.lease() ?: return@synchronized false
        if (!configured || !benchId.matches(scope) || !benchKey.matches(invitation) || !benchKey.matches(publicKey)) {
            return@synchronized false
        }
        request.compareAndSet(null, Consent(trip, lease, scope, invitation, publicKey))
    }

    fun stop(trip: String): Unit = synchronized(consentLock) {
        val active = request.value ?: return@synchronized
        if (active.trip == trip && request.compareAndSet(active, null)) {
            current.value = MqttBenchStatus.DISCONNECTED
        }
    }

    suspend fun trackTrip(trip: String, eligible: () -> Boolean) = coroutineScope {
        val factory = platform ?: return@coroutineScope
        if (!configured) return@coroutineScope
        fun allowed(consent: Consent): Boolean =
            consent.trip == trip && request.value === consent && account.isCurrent(consent.account) && eligible()
        fun publish(consent: Consent, value: MqttBenchStatus): Unit = synchronized(consentLock) {
            if (allowed(consent)) current.value = value
        }

        // On Android a location AppOps change can precede the next GPS callback.
        launch {
            while (true) {
                synchronized<Unit>(consentLock) {
                    val active = request.value
                    if (active?.trip == trip && !allowed(active)) stop(trip)
                }
                delay(100)
            }
        }
        combine(request, account.state) { pending, _ -> pending?.takeIf(::allowed) }
            .distinctUntilChanged().collectLatest { pending ->
                if (pending == null || !allowed(pending)) return@collectLatest
                publish(pending, MqttBenchStatus.CONNECTING)
                try {
                    val grant = enroll(pending)
                    if (!allowed(pending)) return@collectLatest
                    withContext(Dispatchers.IO) {
                        MqttBenchTransport(SystemClock::elapsedRealtime, System::currentTimeMillis, factory)
                            .run(grant, { allowed(pending) }) { state -> publish(pending, state) }
                    }
                } catch (_: BenchRejected) {
                    publish(pending, MqttBenchStatus.EXPIRED)
                } catch (_: IOException) {
                    publish(pending, MqttBenchStatus.UNAVAILABLE)
                }
            }
    }

    private suspend fun enroll(consent: Consent): BenchCredentials {
        // The operator provisions a receive-only origin. Android carries no telemetry signing private key.
        val body = JSONObject().put("publicKey", consent.publicKey).put("invitation", consent.invitation).toString()
        val response = account.authorizedWithCurrentAccess(consent.account,
            "/mqtt/bench/scopes/${consent.scope}/join", body, 2_048)
        if (response.status == 401 || response.status == 403 || response.status == 404 || response.status == 410) {
            throw BenchRejected()
        }
        if (response.status != 200 && response.status != 201) throw BenchUnavailable()
        return try {
            val value = JSONObject(response.body)
            val scope = value.get("scope") as? String
            val origin = value.get("origin") as? String
            val peer = value.get("peerOrigin") as? String
            val username = value.get("username") as? String
            val password = value.get("password") as? String
            val peerKey = value.get("peerPublicKey") as? String
            val expiresAt = value.get("expiresAt")
            if (scope != consent.scope || origin == null || peer == null || username == null || password == null ||
                peerKey == null || !benchKey.matches(peerKey) || expiresAt !is Long
            ) throw BenchUnavailable()
            BenchCredentials(scope, origin, peer, username, password, expiresAt)
        } catch (_: JSONException) {
            throw BenchUnavailable()
        } catch (_: IllegalArgumentException) {
            throw BenchUnavailable()
        }
    }

}
