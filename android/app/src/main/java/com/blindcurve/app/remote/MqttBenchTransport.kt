package com.blindcurve.app.remote

import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random

internal enum class MqttBenchStatus(val label: String) {
    DISCONNECTED("MQTT disconnected"),
    CONNECTING("MQTT connecting"),
    RECONNECTING("MQTT reconnecting"),
    AUTHENTICATED("MQTT authenticated"),
    UNAVAILABLE("MQTT unavailable"),
    RETRY_LIMIT("MQTT retry limit reached"),
    EXPIRED("MQTT authorization expired or revoked"),
}

internal val benchId = Regex("[0-9a-f]{32}")
internal val benchKey = Regex("[0-9a-f]{64}")

/** Bench credentials remain in memory and are never formatted for diagnostics. */
internal class BenchCredentials(
    val scope: String,
    val origin: String,
    val peerOrigin: String,
    val username: String,
    val password: String,
    val expiresAt: Long,
) {
    val peerTopic = "bc/v1/$scope/$peerOrigin"

    init {
        require(benchId.matches(scope) && benchId.matches(origin) && benchId.matches(peerOrigin))
        require(origin != peerOrigin && username == "$scope.$origin" && benchKey.matches(password))
    }
}

internal enum class BenchLinkState { CONNECTED, INTERRUPTED, REVOKED }
internal class BenchRejected : IOException("MQTT authorization rejected")
internal class BenchUnavailable : IOException("MQTT unavailable")

internal fun benchAuthorizationEnded(reason: Int): Boolean =
    reason == 0x86 || reason == 0x87 || reason == 0x8e || reason == 0x98

internal interface BenchLink : AutoCloseable {
    suspend fun connect()
    fun state(): BenchLinkState
    fun receive(): BenchPacket? = null
    suspend fun send(payload: ByteArray) = Unit
}

internal class BenchPacket(val topic: String, val payload: ByteArray)

/** Owns one connection at a time. A disconnected or canceled link has no buffered observations. */
internal class MqttBenchTransport(
    private val monotonicMillis: () -> Long,
    private val unixMillis: () -> Long,
    private val newLink: (BenchCredentials) -> BenchLink,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val jitterMillis: (Long) -> Long = { Random.nextLong(it / 5 + 1) },
) {
    suspend fun run(
        credentials: BenchCredentials,
        allowed: () -> Boolean,
        onTick: suspend (BenchLink) -> Unit = {},
        onDisconnect: () -> Unit = {},
        publish: (MqttBenchStatus) -> Unit,
    ) {
        val wallNow = unixMillis()
        if (wallNow < 0 || credentials.expiresAt <= wallNow ||
            credentials.expiresAt - wallNow > MAX_LEASE_MILLIS
        ) {
            publish(MqttBenchStatus.EXPIRED)
            return
        }
        var lastTick = monotonicMillis()
        var lastWall = wallNow
        val deadline = lastTick + (credentials.expiresAt - wallNow)
        var clockValid = lastTick >= 0 && deadline >= lastTick
        fun validLease(): Boolean {
            val tick = monotonicMillis()
            val wall = unixMillis()
            clockValid = clockValid && tick >= lastTick && wall >= lastWall
            lastTick = tick
            lastWall = wall
            return clockValid && wall < credentials.expiresAt && tick < deadline
        }

        var backoff = 250L
        var attempts = 0
        while (allowed() && validLease()) {
            if (attempts >= MAX_ATTEMPTS) {
                publish(MqttBenchStatus.RETRY_LIMIT)
                return
            }
            publish(if (attempts++ == 0) MqttBenchStatus.CONNECTING else MqttBenchStatus.RECONNECTING)
            try {
                newLink(credentials).use { link ->
                    val timeout = minOf(CONNECT_MILLIS, deadline - monotonicMillis())
                    if (timeout <= 0 || !allowed()) return@use
                    val connected = withTimeoutOrNull(timeout) {
                        link.connect()
                        true
                    }
                    if (connected != true) throw BenchUnavailable()
                    if (!allowed() || !validLease()) return@use
                    if (link.state() == BenchLinkState.CONNECTED) publish(MqttBenchStatus.AUTHENTICATED)
                    while (allowed() && validLease() && link.state() == BenchLinkState.CONNECTED) {
                        try {
                            onTick(link)
                        } catch (error: IOException) {
                            if (link.state() == BenchLinkState.REVOKED) {
                        publish(MqttBenchStatus.EXPIRED)
                        return
                    }
                            throw error
                        }
                        pause(minOf(100, (deadline - monotonicMillis()).coerceAtLeast(1)))
                    }
                    if (link.state() == BenchLinkState.REVOKED) {
                        publish(MqttBenchStatus.EXPIRED)
                        return
                    }
                }
            } catch (_: BenchRejected) {
                publish(MqttBenchStatus.EXPIRED)
                return
            } catch (_: IOException) {
                // No subscriptions or retained observations survive this connection.
            } finally {
                onDisconnect()
            }
            if (allowed() && validLease() && attempts < MAX_ATTEMPTS) {
                publish(MqttBenchStatus.UNAVAILABLE)
                val spread = jitterMillis(backoff).coerceIn(0, backoff / 5)
                pause(minOf(backoff + spread, 4000, (deadline - monotonicMillis()).coerceAtLeast(1)))
                backoff = (backoff * 2).coerceAtMost(4_000)
            }
        }
        publish(if (allowed()) MqttBenchStatus.EXPIRED else MqttBenchStatus.DISCONNECTED)
    }

    private companion object {
        const val MAX_LEASE_MILLIS = 120_000L
        const val CONNECT_MILLIS = 6_000L
        const val MAX_ATTEMPTS = 12
    }
}
