package com.blindcurve.app.remote

import android.content.Context
import android.database.sqlite.SQLiteException
import android.os.SystemClock
import android.provider.Settings
import androidx.room.Room
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeParseException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

internal data class AdmittedRegion(val owner: String, val permit: String, val snapshot: WireSnapshot, val deadlineNanos: Long)

internal data class RegionContents(val owner: String, val scope: RegionScope, val revisions: Map<String, Long>)

internal fun AdmittedRegion.contents() = RegionContents(owner, snapshot.scope, snapshot.revisions)

internal enum class HazardSyncStatus(val label: String) {
    UNKNOWN("Hazard coverage unknown"), SYNCING("Checking for regional hazards"),
    CACHED("Verified hazards cached for the selected region"), EMPTY("No verified hazards returned. Coverage unknown."),
    EXPIRED("Cached hazard data expired. Coverage unknown."),
    UNAVAILABLE("Hazard sync unavailable"), INVALID("Hazard update could not be validated"),
}

internal class HazardSync(
    private val context: Context,
    private val account: AccountSession,
    private val http: BackendHttp,
) {
    private val database by lazy { Room.databaseBuilder(context, HazardCacheDatabase::class.java, "hazards.db").build() }
    private val lock = Mutex()
    private val active = MutableStateFlow<AdmittedRegion?>(null)
    private val currentStatus = MutableStateFlow(HazardSyncStatus.UNKNOWN)
    val status = currentStatus.asStateFlow()
    val updates = active.asStateFlow()
    private var region: CachedRegion? = null
    private var loaded = false
    private var lastPollAt: Long? = null

    fun eligible(now: Long): AdmittedRegion? {
        val session = account.state.value
        return active.value?.takeIf {
            now < it.deadlineNanos && session.cachePermit == it.permit
        }
    }

    fun expire(now: Long) {
        val previous = active.value ?: return
        if (now >= previous.deadlineNanos && active.compareAndSet(previous, null)) {
            currentStatus.value = HazardSyncStatus.EXPIRED
        }
    }

    suspend fun accountChanged() = inStore {
        val state = account.state.value
        if (state.loading || (state.expired && state.cachePermit != null)) return@inStore
        val owner = state.profile?.id
        val permit = state.cachePermit
        val key = if (owner != null && permit != null) ownerKey(owner, permit) else null
        if (!loaded) restore(key, owner, permit)
        if (region?.owner != key || key == null) {
            active.value = null
            region = null
            lastPollAt = null
            currentStatus.value = HazardSyncStatus.UNKNOWN
            database.clear()
        }
    }

    suspend fun select(lease: AccountLease, scope: RegionScope) = inStore {
        val permit = permit(lease) ?: return@inStore
        val key = ownerKey(lease.owner, permit)
        if (!loaded) restore(key, lease.owner, permit)
        val old = region
        if (!account.isCurrent(lease)) return@inStore
        if (old == null || old.scope() != scope || old.owner != key) {
            val previous = old?.takeIf { it.owner == key }
            val next = CachedRegion(
                owner = key, latitude = scope.latitude, longitude = scope.longitude,
                radiusMeters = scope.radiusMeters,
                versionFloor = previous?.versionFloor ?: 0,
                retirementCutoff = previous?.retirementCutoff ?: 0,
                recordedRetirements = previous?.recordedRetirements.orEmpty(),
            )
            active.value = null
            database.replace(next, null)
            region = next
        }
        synchronize(lease)
    }

    suspend fun poll(reconnected: Boolean = false) = inStore {
        val now = SystemClock.elapsedRealtimeNanos()
        expire(now)
        val lease = account.lease() ?: return@inStore
        val permit = permit(lease) ?: return@inStore
        val key = ownerKey(lease.owner, permit)
        if (!loaded) restore(key, lease.owner, permit)
        if (region?.owner != key) return@inStore
        val minInterval = if (reconnected) Duration.ofSeconds(5) else Duration.ofSeconds(55)
        if (lastPollAt?.let { now - it < minInterval.toNanos() } == true) return@inStore
        synchronize(lease)
    }

    private suspend fun synchronize(lease: AccountLease) {
        lastPollAt = SystemClock.elapsedRealtimeNanos()
        currentStatus.value = HazardSyncStatus.SYNCING
        var selected = checkNotNull(region)
        try {
            if (selected.acceptedVersion != null) {
                selected = checkChanges(lease, selected)
                if (!account.isCurrent(lease)) return
            }
            var scope = selected.scope()
            for (narrowing in 0..3) {
                val currentVersion = currentVersion(lease)
                if (currentVersion < selected.versionFloor) throw InvalidHazardResponse()
                if (selected.acceptedVersion != null && currentVersion > selected.versionFloor) {
                    selected = checkChanges(lease, selected)
                    if (currentVersion < selected.versionFloor) throw InvalidHazardResponse()
                }
                var started = SystemClock.elapsedRealtimeNanos()
                var response = fetch(lease, scope, currentVersion)
                if (response.status == 409) {
                    val retryVersion = currentVersion(lease)
                    if (retryVersion < maxOf(selected.versionFloor, currentVersion)) throw InvalidHazardResponse()
                    // Apply any revocation discovered in the intervening dataset advance before retrying.
                    if (selected.acceptedVersion != null) selected = checkChanges(lease, selected)
                    if (retryVersion < selected.versionFloor) throw InvalidHazardResponse()
                    started = SystemClock.elapsedRealtimeNanos()
                    response = fetch(lease, scope, retryVersion)
                    if (response.status != 200 && response.status != 422) throw IOException("Hazard fetch unavailable")
                    if (response.status == 200) {
                        accept(lease, selected, scope, response.body, started, retryVersion)
                        return
                    }
                }
                when (response.status) {
                    200 -> {
                        accept(lease, selected, scope, response.body, started, currentVersion)
                        return
                    }
                    422 -> scope = scope.copy(radiusMeters = scope.radiusMeters / 2)
                    else -> throw IOException("Hazard fetch unavailable")
                }
            }
            throw InvalidHazardResponse()
        } catch (_: InvalidHazardResponse) {
            if (account.isCurrent(lease)) currentStatus.value = HazardSyncStatus.INVALID
        } catch (_: IOException) {
            if (account.isCurrent(lease)) currentStatus.value = HazardSyncStatus.UNAVAILABLE
        }
    }

    private suspend fun checkChanges(lease: AccountLease, row: CachedRegion): CachedRegion {
        val since = maxOf(checkNotNull(row.acceptedVersion), row.versionFloor)
        // A process death during a poll cannot restore a snapshot whose revocation outcome was lost.
        val checking = row.copy(checkingInvalidations = true)
        database.cache().setRegion(checking)
        region = checking
        val response = try {
            account.authorized(lease, "/hazard-datasets/changes?afterVersion=$since")
        } catch (error: IOException) {
            finishChangeCheck(row)
            throw error
        }
        if (!account.isCurrent(lease)) return checking
        if (response.status == 409) {
            active.value = null
            return row.removeSnapshot().also { database.replace(it, null); region = it }
        }
        if (response.status != 200) {
            finishChangeCheck(row)
            throw IOException("Invalidation check unavailable")
        }
        val (changes, retirements) = try {
            val changes = decodeChanges(response.body, since)
            changes to retirementBounds(row).add(changes.retirements)
        } catch (error: InvalidHazardResponse) {
            // A malformed invalidation response may have announced a withdrawal we cannot scope.
            active.value = null
            val discarded = row.removeSnapshot()
            database.replace(discarded, null)
            region = discarded
            throw error
        }
        val previous = active.value?.snapshot
        val affected = invalidatesSnapshot(previous?.revisions, changes.truncated, changes.retirements) ||
            previous?.revisions?.let(retirements::excludes) == true
        val next = row.copy(versionFloor = changes.version, retirementCutoff = retirements.cutoff,
            recordedRetirements = retirements.encode())
        return if (affected) {
            active.value = null
            next.removeSnapshot().also { database.replace(it, null); region = it }
        } else {
            finishChangeCheck(next)
            next
        }
    }

    private suspend fun finishChangeCheck(row: CachedRegion) {
        val clean = row.copy(checkingInvalidations = false)
        database.cache().setRegion(clean)
        region = clean
    }

    private suspend fun currentVersion(lease: AccountLease): Long {
        val response = account.authorized(lease, "/hazard-datasets/current")
        if (response.status != 200) throw IOException("Dataset metadata unavailable")
        return parseHazardJson {
            val json = JSONObject(response.body)
            val snapshot = utc(json, "snapshotAt")
            require(json.get("coverage") == "UNKNOWN" && utc(json, "changedAt") <= snapshot)
            integer(json, "version").also { require(it >= 0) }
        }
    }

    private suspend fun fetch(lease: AccountLease, scope: RegionScope, version: Long): BackendResponse =
        account.authorized(
            lease, "/hazards?latitude=${scope.latitude}&longitude=${scope.longitude}" +
                "&radiusMeters=${scope.radiusMeters}&version=$version", maxBytes = BackendHttp.SNAPSHOT_MAX_BYTES,
        )

    private suspend fun accept(
        lease: AccountLease, prior: CachedRegion, scope: RegionScope, body: String, started: Long, version: Long,
    ) {
        val candidate = try {
            decodeHazardSnapshot(body, scope)
        } catch (_: IOException) {
            throw InvalidHazardResponse()
        }
        val deadline = snapshotDeadline(started, SystemClock.elapsedRealtimeNanos(), candidate.snapshotAt, candidate.validUntil)
            ?: throw InvalidHazardResponse()
        if (candidate.version != version || candidate.version < prior.versionFloor ||
            retirementBounds(prior).excludes(candidate.revisions)
        ) throw InvalidHazardResponse()
        val permit = permit(lease) ?: return
        val bytes = body.encodeToByteArray()
        val row = prior.copy(
            radiusMeters = scope.radiusMeters, versionFloor = version, acceptedVersion = version,
            bootCount = bootCount(), startedAtNanos = started, deadlineNanos = deadline,
            payloadSha256 = snapshotDigest(bytes), checkingInvalidations = false,
        )
        database.replace(row, bytes)
        region = row
        if (!account.isCurrent(lease)) return
        if (SystemClock.elapsedRealtimeNanos() >= deadline) {
            active.value = null
            currentStatus.value = HazardSyncStatus.EXPIRED
            return
        }
        active.value = AdmittedRegion(lease.owner, permit, candidate, deadline)
        currentStatus.value = if (candidate.bundle == null) HazardSyncStatus.EMPTY else HazardSyncStatus.CACHED
    }

    private suspend fun restore(key: String?, owner: String?, permit: String?) {
        var row = database.cache().region()
        loaded = true
        if (row == null) return
        if (owner == null || permit == null || row.owner != key) {
            database.clear()
            return
        }
        val boot = bootCount()
        val now = SystemClock.elapsedRealtimeNanos()
        val started = row.startedAtNanos
        val deadline = row.deadlineNanos
        if (row.checkingInvalidations || boot == null || row.bootCount != boot || started == null || deadline == null ||
            started > now || deadline <= now
        ) {
            if (row.acceptedVersion != null) currentStatus.value = HazardSyncStatus.EXPIRED
            row = row.removeSnapshot().copy(checkingInvalidations = false)
            database.replace(row, null)
        } else {
            val body = database.readPayload(row)
            val snapshot = try { body?.let { decodeHazardSnapshot(it, row.scope()) } } catch (_: IOException) { null }
            if (snapshot != null && row.acceptedVersion == snapshot.version &&
                RetirementBounds.decode(row.retirementCutoff, row.recordedRetirements)?.excludes(snapshot.revisions) == false &&
                snapshotDeadline(started, now, snapshot.snapshotAt, snapshot.validUntil) == deadline
            ) {
                active.value = AdmittedRegion(owner, permit, snapshot, deadline)
                currentStatus.value = if (snapshot.bundle == null) HazardSyncStatus.EMPTY else HazardSyncStatus.CACHED
            } else {
                row = row.removeSnapshot()
                database.replace(row, null)
                currentStatus.value = HazardSyncStatus.INVALID
            }
        }
        region = row
    }

    private fun ownerKey(owner: String, permit: String) = "${http.originKey}|$owner|$permit"

    private fun retirementBounds(row: CachedRegion): RetirementBounds =
        RetirementBounds.decode(row.retirementCutoff, row.recordedRetirements) ?: throw InvalidHazardResponse()

    private fun permit(lease: AccountLease) = account.state.value.let {
        it.cachePermit.takeIf { _ -> it.profile?.id == lease.owner && it.generation == lease.generation }
    }

    private fun bootCount(): Int? = try {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1).takeIf { it >= 0 }
    } catch (_: SecurityException) {
        null
    }

    private suspend fun inStore(action: suspend () -> Unit) = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                if (http.configured) action()
            } catch (_: SQLiteException) {
                active.value = null
                currentStatus.value = HazardSyncStatus.INVALID
            }
        }
    }
}

private class InvalidHazardResponse : IOException("Invalid hazard data")
private data class Changes(val version: Long, val truncated: Boolean, val retirements: List<Pair<String, Long>>)

private fun decodeChanges(body: String, after: Long): Changes = parseHazardJson {
    val json = JSONObject(body)
    val version = integer(json, "version")
    val truncated = json.get("invalidationsTruncated") as Boolean
    require(version >= after && json.get("refreshRequired") == (version != after))
    val invalidations = json.getJSONArray("invalidations")
    require(invalidations.length() <= 100 && (!truncated || (invalidations.length() == 0 && version > after)))
    val records = List(invalidations.length()) { index ->
        val entry = invalidations.getJSONObject(index)
        val id = entry.get("hazardId") as String
        val revision = integer(entry, "revision")
        require(isUuid(id) && revision > after && revision <= version)
        id to revision
    }
    Changes(version, truncated, records)
}

private fun integer(json: JSONObject, name: String): Long = when (val value = json.get(name)) {
    is Int -> value.toLong()
    is Long -> value
    else -> throw IllegalArgumentException()
}

private fun utc(json: JSONObject, name: String): Instant {
    val value = json.get(name) as String
    require(value.endsWith('Z'))
    return Instant.parse(value)
}

private inline fun <T> parseHazardJson(block: () -> T): T = try {
    block()
} catch (_: JSONException) {
    throw InvalidHazardResponse()
} catch (_: IllegalArgumentException) {
    throw InvalidHazardResponse()
} catch (_: ClassCastException) {
    throw InvalidHazardResponse()
} catch (_: DateTimeParseException) {
    throw InvalidHazardResponse()
}
