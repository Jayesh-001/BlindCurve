package com.blindcurve.app.remote

import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class AccountSessionTest {
    @Test fun optionalBenchJoinCannotRotateOrClearARestoredAccount() = runBlocking {
        val api = FakeApi()
        val vault = FakeVault(RefreshRecord(profile, "refresh1"))
        val session = AccountSession(api, vault)
        session.restore()
        val lease = checkNotNull(session.lease())
        val denied = failure { session.authorizedWithCurrentAccess(lease, "/bench", "{}", 2048) }
        assertEquals(401, (denied as AccountException).status)
        assertEquals(0, api.rotations)
        assertTrue(session.isCurrent(lease))
        assertEquals("refresh1", vault.record?.refresh)
    }

    @Test fun cancellingAnOptionalBenchJoinDoesNotInvalidateTheAccount() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val never = CompletableDeferred<Unit>()
        val api = FakeApi().apply { onRequest = { entered.complete(Unit); never.await(); 200 } }
        val vault = FakeVault()
        val session = signedIn(api, vault)
        val lease = checkNotNull(session.lease())
        val join = launch { session.authorizedWithCurrentAccess(lease, "/bench", "{}", 2048) }
        entered.await()
        join.cancelAndJoin()
        assertTrue(session.isCurrent(lease))
        assertNotNull(vault.record)
        assertEquals(0, api.rotations)
    }

    @Test fun concurrentUnauthorizedRequestsRotateOnce() = runBlocking {
        val entered = AtomicInteger()
        val both = CompletableDeferred<Unit>()
        val api = FakeApi().apply {
            onRequest = { token ->
                if (token == "access1") {
                    if (entered.incrementAndGet() == 2) both.complete(Unit)
                    both.await()
                    401
                } else 200
            }
        }
        val vault = FakeVault()
        val session = signedIn(api, vault)
        val lease = checkNotNull(session.lease())
        val one = async { session.authorized(lease, "/users/me") }
        val two = async { session.authorized(lease, "/users/me") }
        assertEquals(200, one.await().status)
        assertEquals(200, two.await().status)
        assertEquals(1, api.rotations)
        assertEquals("refresh2", vault.record?.refresh)
    }

    @Test fun lostRotationResponseRequiresSignInAndNeverReplays() = runBlocking {
        val api = FakeApi().apply { refreshError = BackendTransportException("Lost response", true) }
        val vault = FakeVault(RefreshRecord(profile, "refresh1"))
        val session = AccountSession(api, vault)
        session.restore()
        val lease = checkNotNull(session.lease())
        assertEquals(401, failure { session.authorized(lease, "/users/me") }.let { (it as AccountException).status })
        assertTrue(session.state.value.expired)
        assertNull(vault.record)
        failure { session.authorized(lease, "/users/me") }
        assertEquals(1, api.rotations)
    }

    @Test fun failureBeforeSendPreservesCredentialAndOwner() = runBlocking {
        val api = FakeApi().apply { refreshError = BackendTransportException("DNS unavailable", false) }
        val vault = FakeVault(RefreshRecord(profile, "refresh1"))
        val session = AccountSession(api, vault)
        session.restore()
        val lease = checkNotNull(session.lease())
        assertTrue(failure { session.authorized(lease, "/users/me") } is BackendTransportException)
        assertTrue(session.isCurrent(lease))
        assertEquals("refresh1", vault.record?.refresh)
        api.refreshError = null
        assertEquals(200, session.authorized(lease, "/users/me").status)
        assertEquals("refresh2", vault.record?.refresh)
    }

    @Test fun interruptedRefreshCannotRestoreOldToken() = runBlocking {
        val vault = FakeVault(RefreshRecord(profile, "refresh1")).apply { markRefreshing() }
        val api = FakeApi()
        val restarted = AccountSession(api, vault)
        restarted.restore()
        assertTrue(restarted.state.value.expired)
        assertNull(restarted.lease())
        assertEquals(0, api.rotations)
    }

    @Test fun localLogoutFencesAnOldResponseEvenWhenServerIsUnavailable() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val api = FakeApi().apply {
            revokeAcknowledged = false
            onRequest = { entered.complete(Unit); finish.await(); 200 }
        }
        val vault = FakeVault()
        val session = signedIn(api, vault)
        val firstLease = checkNotNull(session.lease())
        val pending = async { failure { session.authorized(firstLease, "/hazard-reports/me") } }
        entered.await()
        assertFalse(session.logout())
        assertNull(vault.record)
        session.login("test@example.test", "secret password")
        assertFalse(session.isCurrent(firstLease))
        finish.complete(Unit)
        assertTrue(pending.await() is AccountException)
    }

    @Test fun revokedRefreshAndFailedLocalStorageAreFailClosed() = runBlocking {
        val api = FakeApi().apply { refreshError = AccountException("Revoked", 401) }
        val vault = FakeVault(RefreshRecord(profile, "refresh1"))
        val session = AccountSession(api, vault)
        session.restore()
        failure { session.authorized(checkNotNull(session.lease()), "/users/me") }
        assertNull(session.lease())
        assertNull(session.state.value.cachePermit)
        vault.writeFails = true
        failure { session.login("test@example.test", "secret password") }
        assertTrue(session.state.value.expired)
        assertNull(vault.record)
    }

    @Test fun cancellingAccountScreenDoesNotCancelServerLogout() = runBlocking {
        withTimeout(3_000) {
            val requestReceived = CompletableDeferred<Unit>()
            val finishRequest = CompletableDeferred<Unit>()
            val api = FakeApi().apply {
                onLogout = { requestReceived.complete(Unit); finishRequest.await(); true }
            }
            val vault = FakeVault()
            val session = signedIn(api, vault)
            val screen = launch { session.logout() }
            requestReceived.await()
            assertNull(vault.record)
            screen.cancelAndJoin()
            finishRequest.complete(Unit)
            session.state.first { it.signOut == SignOutStatus.CONFIRMED }
            assertNull(session.lease())
        }
    }

    @Test fun expiryPreservesOnlyCurrentCachePermitAndLogoutRetiresIt() = runBlocking {
        val api = FakeApi()
        val vault = FakeVault()
        val session = signedIn(api, vault)
        val oldPermit = checkNotNull(session.state.value.cachePermit)
        session.logout()
        assertNull(session.state.value.cachePermit)
        session.login("test@example.test", "secret password")
        val newPermit = checkNotNull(session.state.value.cachePermit)
        assertNotEquals(oldPermit, newPermit)
        api.onRequest = { 401 }
        api.refreshError = BackendTransportException("Lost response", true)
        failure { session.authorized(checkNotNull(session.lease()), "/users/me") }
        assertTrue(session.state.value.expired)
        assertEquals(newPermit, session.state.value.cachePermit)
    }

    @Test fun duplicateSignOutDoesNotReplaceUnconfirmedServerStatus() = runBlocking {
        withTimeout(3_000) {
            val requestReceived = CompletableDeferred<Unit>()
            val releaseRequest = CompletableDeferred<Unit>()
            val count = AtomicInteger()
            val api = FakeApi().apply {
                onLogout = { count.incrementAndGet(); requestReceived.complete(Unit); releaseRequest.await(); false }
            }
            val session = signedIn(api, FakeVault())
            val first = async { session.logout() }
            requestReceived.await()
            val duplicate = async { session.logout() }
            releaseRequest.complete(Unit)
            assertFalse(first.await())
            assertFalse(duplicate.await())
            assertEquals(1, count.get())
            assertEquals(SignOutStatus.LOCAL_ONLY, session.state.value.signOut)
        }
    }

    @Test fun cancellingPassivePinReadLetsTokenRotationFinish() = runBlocking {
        withTimeout(3_000) {
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val readCompleted = CompletableDeferred<Unit>()
            val api = FakeApi().apply {
                onRefresh = { started.complete(Unit); finish.await() }
                onRequest = { token ->
                    if (token == "access1") 401 else { readCompleted.complete(Unit); 200 }
                }
            }
            val vault = FakeVault()
            val session = signedIn(api, vault)
            val lease = checkNotNull(session.lease())
            val screen = launch {
                session.authorizedRead(lease, com.blindcurve.app.ui.INFORMATIONAL_FEED_PATH)
            }
            started.await()
            screen.cancelAndJoin()
            finish.complete(Unit)
            readCompleted.await()
            assertTrue(session.isCurrent(lease))
            assertEquals("refresh2", vault.record?.refresh)
        }
    }

    private suspend fun signedIn(api: FakeApi, vault: FakeVault) = AccountSession(api, vault).apply {
        restore()
        login("test@example.test", "secret password")
    }

    private suspend fun failure(block: suspend () -> Any?): IOException = try {
        block()
        error("Expected request failure")
    } catch (error: IOException) {
        error
    }

    private class FakeVault(var record: RefreshRecord? = null) : AccountVault {
        private var refreshing = false
        var writeFails = false
        override fun read(): RefreshRecord? = if (refreshing) throw IOException() else record
        override fun markRefreshing() { refreshing = true; record = null }
        override fun write(record: RefreshRecord) {
            if (writeFails) throw IOException()
            refreshing = false
            this.record = record
        }
        override fun clear() { refreshing = false; record = null }
    }

    private class FakeApi : AccountApi {
        var rotations = 0
        var refreshError: IOException? = null
        var revokeAcknowledged = true
        var onRequest: suspend (String) -> Int = { 200 }
        var onLogout: (suspend () -> Boolean)? = null
        var onRefresh: (suspend () -> Unit)? = null
        override suspend fun register(email: String, displayName: String, password: String) = Unit
        override suspend fun login(email: String, password: String) = TokenPair("access1", "refresh1")
        override suspend fun profile(access: String) = profile
        override suspend fun logout(token: String) = onLogout?.invoke() ?: revokeAcknowledged
        override suspend fun refresh(token: String): TokenPair {
            rotations++
            onRefresh?.invoke()
            refreshError?.let { throw it }
            return TokenPair("access2", "refresh2")
        }
        override suspend fun request(path: String, access: String, body: String?, maxBytes: Int) =
            BackendResponse(onRequest(access), "{}")
    }

    private companion object {
        val profile = AccountProfile("5426a0fd-9a94-43e3-b165-5b2390418470", "test@example.test", "Test", "USER")
    }
}
