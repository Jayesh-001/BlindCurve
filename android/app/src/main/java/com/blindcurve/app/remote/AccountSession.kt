package com.blindcurve.app.remote

import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class AccountProfile(val id: String, val email: String, val displayName: String, val role: String)
internal data class AccountState(
    val profile: AccountProfile? = null,
    val loading: Boolean = true,
    val expired: Boolean = false,
    val generation: Long = 0,
    val signOut: SignOutStatus? = null,
    val cachePermit: String? = null,
)
internal enum class SignOutStatus { CHECKING, CONFIRMED, LOCAL_ONLY }
internal data class AccountLease(val owner: String, val generation: Long)

internal class AccountException(message: String, val status: Int? = null) : IOException(message)
internal class RefreshRecord(val profile: AccountProfile, val refresh: String, val cachePermit: String = UUID.randomUUID().toString())
internal class TokenPair(val access: String, val refresh: String)

internal interface AccountVault {
    fun read(): RefreshRecord?
    fun write(record: RefreshRecord)
    fun markRefreshing()
    fun clear()
}

internal interface AccountApi {
    suspend fun revokeBench(scope: String, access: String) = Unit
    suspend fun register(email: String, displayName: String, password: String)
    suspend fun login(email: String, password: String): TokenPair
    suspend fun refresh(token: String): TokenPair
    suspend fun logout(token: String): Boolean
    suspend fun profile(access: String): AccountProfile
    suspend fun request(path: String, access: String, body: String?, maxBytes: Int): BackendResponse
}

internal class AccountSession(private val api: AccountApi, private val vault: AccountVault) {
    private val lock = Mutex()
    private val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val current = MutableStateFlow(AccountState())
    val state = current.asStateFlow()
    private var refresh: RefreshRecord? = null
    private var access: String? = null

    suspend fun restore() = onSession {
        if (!current.value.loading) return@onSession
        try {
            refresh = vault.read()
            current.value = AccountState(profile = refresh?.profile, loading = false, cachePermit = refresh?.cachePermit)
        } catch (_: Exception) {
            invalidate(expired = true)
        }
    }

    fun lease(): AccountLease? = current.value.let { state ->
        state.profile?.let { AccountLease(it.id, state.generation) }
    }

    suspend fun revokeBench(lease: AccountLease, scope: String) {
        require(benchId.matches(scope))
        val token = onSession { access?.takeIf { isCurrent(lease) } } ?: return
        api.revokeBench(scope, token)
    }

    fun isCurrent(lease: AccountLease): Boolean = this.lease() == lease

    suspend fun register(email: String, displayName: String, password: String) {
        api.register(email.trim(), displayName.trim(), password)
    }

    suspend fun login(email: String, password: String) = onSession {
        if (refresh != null || current.value.loading) throw AccountException("Finish the current session first.")
        val tokens = api.login(email.trim(), password)
        val profile = api.profile(tokens.access)
        val record = RefreshRecord(profile, tokens.refresh)
        try {
            vault.write(record)
        } catch (_: Exception) {
            invalidate(expired = true)
            throw AccountException("Secure storage is unavailable. Sign in again.")
        }
        refresh = record
        access = tokens.access
        current.value = AccountState(profile, loading = false, generation = current.value.generation + 1, cachePermit = record.cachePermit)
    }

    suspend fun refreshProfile() {
        val lease = lease() ?: throw signInRequired()
        val response = authorized(lease, "/users/me")
        val profile = decodeAccountProfile(response)
        onSession {
            val old = requireSession(lease)
            if (profile.id != lease.owner) {
                invalidate(expired = true)
                throw signInRequired()
            }
            val next = RefreshRecord(profile, old.refresh, old.cachePermit)
            try {
                vault.write(next)
            } catch (_: Exception) {
                invalidate(expired = true)
                throw signInRequired()
            }
            refresh = next
            current.value = current.value.copy(profile = profile)
        }
    }

    suspend fun logout(): Boolean = sessionScope.async { completeLogout() }.await()

    /** A screen can leave while a passive read is rotating a refresh token. */
    suspend fun authorizedRead(lease: AccountLease, path: String): BackendResponse =
        sessionScope.async { authorized(lease, path) }.await()

    private suspend fun completeLogout(): Boolean {
        val request = onSession {
            val token = refresh?.refresh
            if (token == null && current.value.signOut != null) return@onSession null
            // A durable local sign-out precedes the best-effort remote revocation.
            try {
                vault.clear()
            } catch (_: Exception) {
                invalidate(expired = true)
                throw AccountException("Secure storage could not confirm sign-out.")
            }
            reset(expired = false)
            current.value = current.value.copy(signOut = SignOutStatus.CHECKING)
            token to current.value.generation
        }
        if (request == null) {
            return state.first { it.signOut != SignOutStatus.CHECKING }.signOut == SignOutStatus.CONFIRMED
        }
        val (token, generation) = request
        val confirmed = try {
            token == null || api.logout(token)
        } catch (_: IOException) {
            false
        }
        onSession {
            if (current.value.generation == generation) {
                current.value = current.value.copy(signOut = if (confirmed) SignOutStatus.CONFIRMED else SignOutStatus.LOCAL_ONLY)
            }
        }
        return confirmed
    }

    suspend fun authorized(
        lease: AccountLease,
        path: String,
        body: String? = null,
        maxBytes: Int = BackendHttp.DEFAULT_MAX_BYTES,
    ): BackendResponse {
        val initial = onSession { requireSession(lease); access ?: rotate(lease) }
        if (!isCurrent(lease)) throw signInRequired()
        val first = api.request(path, initial, body, maxBytes)
        if (!isCurrent(lease)) throw signInRequired()
        if (first.status != 401) return first

        val next = onSession {
            requireSession(lease)
            access?.takeUnless { it == initial } ?: rotate(lease)
        }
        if (!isCurrent(lease)) throw signInRequired()
        val second = api.request(path, next, body, maxBytes)
        if (!isCurrent(lease)) throw signInRequired()
        if (second.status == 401) {
            onSession {
                if (isCurrent(lease) && access == next) invalidate(expired = true, retainCache = false)
            }
            throw signInRequired()
        }
        return second
    }

    /** Optional bench requests may be canceled without starting a shared refresh rotation. */
    suspend fun authorizedWithCurrentAccess(
        lease: AccountLease,
        path: String,
        body: String,
        maxBytes: Int,
    ): BackendResponse {
        val token = onSession { requireSession(lease); access ?: throw signInRequired() }
        if (!isCurrent(lease)) throw signInRequired()
        val response = api.request(path, token, body, maxBytes)
        if (!isCurrent(lease)) throw signInRequired()
        return response
    }

    private suspend fun rotate(lease: AccountLease): String {
        val old = requireSession(lease)
        try {
            // Replacing the vault record prevents replay after death between send and commit.
            vault.markRefreshing()
        } catch (_: Exception) {
            invalidate(expired = true)
            throw signInRequired()
        }
        val pair = try {
            api.refresh(old.refresh)
        } catch (error: CancellationException) {
            withContext(NonCancellable) { invalidate(expired = true) }
            throw error
        } catch (error: IOException) {
            if (error is BackendTransportException && !error.requestMayHaveReachedServer ||
                error is AccountException && error.status == 429
            ) {
                try {
                    vault.write(old)
                } catch (_: Exception) {
                    invalidate(expired = true)
                    throw signInRequired()
                }
                throw error
            }
            invalidate(expired = true, retainCache = !(error is AccountException && (error.status == 401 || error.status == 403)))
            throw signInRequired()
        }
        val record = RefreshRecord(old.profile, pair.refresh, old.cachePermit)
        try {
            vault.write(record)
        } catch (_: Exception) {
            invalidate(expired = true)
            throw signInRequired()
        }
        refresh = record
        access = pair.access
        return pair.access
    }

    private fun requireSession(lease: AccountLease): RefreshRecord =
        refresh?.takeIf { isCurrent(lease) } ?: throw signInRequired()

    private fun signInRequired() = AccountException("Sign in again to continue.", 401)

    private fun invalidate(expired: Boolean, retainCache: Boolean = true) {
        try {
            vault.clear()
        } catch (_: Exception) {
            // The refresh marker, if present, remains unreadable as a credential.
        }
        reset(expired, retainCache)
    }

    private fun reset(expired: Boolean, retainCache: Boolean = true) {
        val previous = current.value
        refresh = null
        access = null
        current.value = AccountState(
            loading = false, expired = expired, generation = previous.generation + 1,
            cachePermit = previous.cachePermit.takeIf { expired && retainCache },
        )
    }

    private suspend fun <T> onSession(block: suspend () -> T): T =
        withContext(Dispatchers.IO) { lock.withLock { block() } }
}
