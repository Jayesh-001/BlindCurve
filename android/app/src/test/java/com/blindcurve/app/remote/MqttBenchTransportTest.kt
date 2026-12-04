package com.blindcurve.app.remote

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MqttBenchTransportTest {
    @Test
    fun administrativeDisconnectIsTerminalButNetworkFailureCanRetry() {
        assertTrue(benchAuthorizationEnded(0x98))
        assertTrue(benchAuthorizationEnded(0x87))
        assertFalse(benchAuthorizationEnded(0x8d))
    }

    @Test
    fun ineligibleTripStartsNoNetworkWork() = runBlocking {
        val states = mutableListOf<MqttBenchStatus>()
        MqttBenchTransport({ 0 }, { WALL_START }, { error("Ineligible connection") })
            .run(credentials(), { false }, publish = states::add)
        assertEquals(listOf(MqttBenchStatus.DISCONNECTED), states)
    }

    @Test
    fun permissionOrConsentLossClosesAnAuthenticatedLink() = runBlocking {
        val link = Link()
        var eligible = true
        val states = mutableListOf<MqttBenchStatus>()
        MqttBenchTransport({ 0 }, { WALL_START }, { link }, pause = { eligible = false })
            .run(credentials(), { eligible }, publish = states::add)
        assertEquals(listOf(MqttBenchStatus.CONNECTING, MqttBenchStatus.AUTHENTICATED, MqttBenchStatus.DISCONNECTED), states)
        assertTrue(link.closed)
    }

    @Test
    fun tripCancellationClosesAnInterruptedHandshake() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val link = Link(connectAction = {
            entered.complete(Unit)
            awaitCancellation()
        })
        val job = launch {
            MqttBenchTransport({ 0 }, { WALL_START }, { link }).run(credentials(), { true }) { }
        }
        entered.await()
        job.cancelAndJoin()
        assertTrue(link.closed)
    }

    @Test
    fun brokerRevocationClosesWithoutReconnect() = runBlocking {
        val link = Link()
        var attempts = 0
        val states = mutableListOf<MqttBenchStatus>()
        val transport = MqttBenchTransport({ 0 }, { WALL_START }, { attempts++; link }, pause = {
            link.state = BenchLinkState.REVOKED
        })
        transport.run(credentials(), { true }, publish = states::add)
        assertEquals(MqttBenchStatus.EXPIRED, states.last())
        assertEquals(1, attempts)
        assertTrue(link.closed)
    }

    @Test
    fun rejectedCredentialsAreNotRetried() = runBlocking {
        val link = Link(connectAction = { throw BenchRejected() })
        var attempts = 0
        val states = mutableListOf<MqttBenchStatus>()
        MqttBenchTransport({ 0 }, { WALL_START }, { attempts++; link })
            .run(credentials(), { true }, publish = states::add)
        assertEquals(listOf(MqttBenchStatus.CONNECTING, MqttBenchStatus.EXPIRED), states)
        assertEquals(1, attempts)
        assertTrue(link.closed)
    }

    @Test
    fun expiredLeaseNeverConnects() = runBlocking {
        val states = mutableListOf<MqttBenchStatus>()
        MqttBenchTransport({ 0 }, { WALL_START }, { error("Expired connection") })
            .run(credentials(WALL_START), { true }, publish = states::add)
        assertEquals(listOf(MqttBenchStatus.EXPIRED), states)
    }

    @Test
    fun monotonicExpiryClosesConnectionWhenWallClockDoesNotAdvance() = runBlocking {
        val link = Link()
        var elapsed = 0L
        val states = mutableListOf<MqttBenchStatus>()
        MqttBenchTransport({ elapsed }, { WALL_START }, { link }, pause = { elapsed += it })
            .run(credentials(WALL_START + 250), { true }, publish = states::add)
        assertEquals(250L, elapsed)
        assertEquals(MqttBenchStatus.EXPIRED, states.last())
        assertTrue(link.closed)
    }

    @Test
    fun outageUsesBoundedBackoffAndRecoveryUsesANewLink() = runBlocking {
        val links = mutableListOf<Link>()
        val pauses = mutableListOf<Long>()
        val states = mutableListOf<MqttBenchStatus>()
        var eligible = true
        val transport = MqttBenchTransport({ 0 }, { WALL_START }, {
            val online = links.size == 6
            Link(connectAction = { if (!online) throw BenchUnavailable() }).also(links::add)
        }, jitterMillis = { 0 }, pause = {
            pauses.add(it)
            if (states.last() == MqttBenchStatus.AUTHENTICATED) eligible = false
        })
        transport.run(credentials(), { eligible }, publish = states::add)
        assertEquals(listOf(250L, 500L, 1000L, 2000L, 4000L, 4000L, 100L), pauses)
        assertEquals(6, states.count { it == MqttBenchStatus.UNAVAILABLE })
        assertEquals(7, links.size)
        assertTrue(links.all { it.closed })
    }

    @Test
    fun constantClockCannotPermitUnboundedRetries() = runBlocking {
        var opened = 0
        val states = mutableListOf<MqttBenchStatus>()
        MqttBenchTransport({ 0 }, { WALL_START }, {
            opened++
            Link { throw BenchUnavailable() }
        }, pause = {}).run(credentials(), { true }, publish = states::add)
        assertEquals(12, opened)
        assertEquals(MqttBenchStatus.RETRY_LIMIT, states.last())
    }

    @Test
    fun elapsedClockRollbackRetiresTransportBeforeRetry() = runBlocking {
        var tick = 20L
        val link = Link()
        val states = mutableListOf<MqttBenchStatus>()
        MqttBenchTransport({ tick }, { WALL_START }, { link }, pause = { tick-- })
            .run(credentials(), { true }, publish = states::add)
        assertEquals(MqttBenchStatus.EXPIRED, states.last())
        assertTrue(link.closed)
    }

    @Test
    fun observedRevocationDuringFailedTickIsTerminal() = runBlocking {
        val link = Link()
        val states = mutableListOf<MqttBenchStatus>()
        var opened = 0
        MqttBenchTransport({ 0 }, { WALL_START }, { opened++; link }, pause = {})
            .run(credentials(), { true }, onTick = {
                link.state = BenchLinkState.REVOKED
                throw BenchUnavailable()
            }, onDisconnect = { assertEquals(MqttBenchStatus.EXPIRED, states.last()) }, publish = states::add)
        assertEquals(1, opened)
        assertTrue(link.closed)
    }

    @Test(expected = IllegalArgumentException::class)
    fun malformedPeerCannotBecomeASubscriptionFilter() {
        val scope = "a".repeat(32)
        val origin = "b".repeat(32)
        BenchCredentials(scope, origin, "#", "$scope.$origin", "d".repeat(64), WALL_START + 1000)
    }

    private class Link(private val connectAction: suspend () -> Unit = {}) : BenchLink {
        var state = BenchLinkState.CONNECTED
        var closed = false
        override suspend fun connect() = connectAction()
        override fun state() = state
        override fun close() { closed = true }
    }

    private fun credentials(expiresAt: Long = WALL_START + 60_000): BenchCredentials {
        val scope = "a".repeat(32)
        val origin = "b".repeat(32)
        return BenchCredentials(scope, origin, "c".repeat(32), "$scope.$origin", "d".repeat(64), expiresAt)
    }

    private companion object {
        const val WALL_START = 1_765_000_000_000L
    }
}
