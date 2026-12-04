package com.blindcurve.app.remote

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.io.IOException
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal class ReportRepository(
    private val context: Context,
    private val account: AccountSession,
    private val http: BackendHttp,
    private val databaseName: String = "reports.db",
    private val nowMillis: () -> Long = System::currentTimeMillis,
) : AutoCloseable {
    private val sync = Mutex()
    private val databaseHandle = lazy { Room.databaseBuilder(context, ReportDatabase::class.java, databaseName).build() }
    private val database by databaseHandle
    private val dao get() = database.reports()
    private val work get() = WorkManager.getInstance(context)
    private val constraints get() = Constraints.Builder()
        .setRequiredNetworkType(if (http.isDebugLoopback) NetworkType.NOT_REQUIRED else NetworkType.CONNECTED).build()

    fun observe(lease: AccountLease): Flow<List<LocalReport>> =
        if (account.isCurrent(lease)) dao.observe(key(lease)) else flowOf(emptyList())

    suspend fun enqueue(
        lease: AccountLease,
        id: String,
        latitude: Double,
        longitude: Double,
        accuracy: Double,
        observedAtMillis: Long,
        description: String,
        allowDemoPublication: Boolean = false,
    ) {
        requireActive(lease)
        if (!isUuid(id) || latitude !in -90.0..90.0 || longitude !in -180.0..180.0 || accuracy !in 0.001..50.0 ||
            observedAtMillis <= 0 || description.length > 500
        ) throw IOException("The observation is invalid.")
        val body = JSONObject().put("clientReportId", id).put("hazardType", "BLIND_TURN")
            .put("latitude", latitude).put("longitude", longitude).put("horizontalAccuracyMeters", accuracy)
            .put("observedAt", Instant.ofEpochMilli(observedAtMillis).toString())
            .put("description", description.trim().takeUnless(String::isEmpty) ?: JSONObject.NULL)
        if (allowDemoPublication) body.put("allowDemoPublication", true)
        val row = LocalReport(key(lease), id, observedAtMillis, body.toString())
        database.withTransaction {
            requireActive(lease)
            if (dao.insert(row) == -1L) {
                val existing = dao.find(row.owner, row.clientId)
                if (existing?.body != row.body) throw IOException("This report ID already has different contents.")
            }
        }
    }

    suspend fun refresh(lease: AccountLease) {
        requireActive(lease)
        dao.resume(key(lease))
        schedule(lease)
        reconcileHistory(lease)
    }

    internal suspend fun reconcileHistory(lease: AccountLease) {
        for (offset in 0 until 100 step REPORT_PAGE_SIZE) {
            val response = account.authorized(lease, "/hazard-reports/me?limit=$REPORT_PAGE_SIZE&offset=$offset")
            if (response.status != 200) throw IOException("Report history is temporarily unavailable.")
            val history = parseHistory(response.body)
            database.withTransaction {
                requireActive(lease)
                history.forEach { merge(key(lease), it) }
            }
            if (history.size < REPORT_PAGE_SIZE) break
        }
    }

    suspend fun refreshDetails(lease: AccountLease, clientId: String) {
        requireActive(lease)
        val owner = key(lease)
        val serverId = dao.find(owner, clientId)?.serverId ?: return
        val response = account.authorized(lease, "/hazard-reports/$serverId")
        if (response.status != 200) throw IOException("Report details are temporarily unavailable.")
        val report = parseSubmission(response.body, clientId)?.takeIf { it.id == serverId }
            ?: throw IOException("The backend returned invalid report details.")
        database.withTransaction {
            requireActive(lease)
            merge(owner, report)
        }
    }

    fun schedule(lease: AccountLease) {
        if (!http.configured || !account.isCurrent(lease)) return
        val request = OneTimeWorkRequestBuilder<ReportSyncWorker>()
            .setInputData(workDataOf("owner" to key(lease)))
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        try {
            work.enqueueUniqueWork("report-sync-${lease.owner}", ExistingWorkPolicy.KEEP, request)
        } catch (_: IllegalStateException) {
            // The Room row is durable. The periodic repair or next launch can schedule it again.
        }
    }

    fun repairSchedule() {
        if (!http.configured) return
        val request = PeriodicWorkRequestBuilder<ReportSyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        try {
            work.enqueueUniquePeriodicWork("report-outbox-repair", ExistingPeriodicWorkPolicy.UPDATE, request)
        } catch (_: IllegalStateException) {
            // Existing report data and manual refresh remain available.
        }
    }

    suspend fun sendPending(expectedOwner: String?): Boolean = sync.withLock {
        val lease = account.lease() ?: return true
        val owner = key(lease)
        if (expectedOwner != null && expectedOwner != owner) return true
        dao.resume(owner)
        val pending = dao.pending(owner)
        if (pending.isNotEmpty() && dao.cooldown(owner)?.let { it > nowMillis() } == true) return false
        var retryNeeded = pending.size == 20
        for (row in pending) {
            if (!account.isCurrent(lease)) return true
            if (row.retryAfterMillis > nowMillis()) {
                retryNeeded = true
                continue
            }
            val body = row.body
            if (body == null) {
                updatePending(row.copy(state = "FAILED", failure = "Saved report is unreadable"))
                continue
            }
            val response = try {
                account.authorized(lease, "/hazard-reports", body)
            } catch (error: IOException) {
                if (!account.isCurrent(lease)) return true
                val limited = (error as? AccountException)?.status == 429
                delayRetry(row, if (limited) 60L else null, endpointLimited = limited)
                retryNeeded = true
                break
            }
            if (!account.isCurrent(lease)) return true
            when (response.status) {
                200, 201 -> {
                    val report = parseSubmission(response.body, row.clientId)
                    if (report == null || !matchesPayload(body, report.contents)) {
                        delayRetry(row, null)
                        retryNeeded = true
                        break
                    }
                    database.withTransaction { if (account.isCurrent(lease)) merge(owner, report) }
                }
                408, 429, in 500..599 -> {
                    val limit = response.status == 429
                    val retryAfter = response.retryAfterSeconds ?: if (limit) 60 else null
                    delayRetry(row, retryAfter, endpointLimited = limit)
                    retryNeeded = true
                    break
                }
                else -> updatePending(row.copy(
                    state = "FAILED",
                    failure = when (response.status) {
                        409 -> "The server has a different report with this ID"
                        403 -> "This account cannot submit reports"
                        else -> "The server rejected this observation"
                    },
                ))
            }
        }
        !retryNeeded
    }

    private suspend fun delayRetry(row: LocalReport, seconds: Long?, endpointLimited: Boolean = false) {
        val attempts = minOf(row.attempts + 1, 8)
        val now = nowMillis()
        val next = now + reportRetryDelayMillis(attempts, seconds)
        database.withTransaction {
            if (endpointLimited) dao.setCooldown(ReportThrottle(row.owner, now + maxOf(1, seconds ?: 60).coerceAtMost(86_400) * 1_000))
            if (dao.find(row.owner, row.clientId)?.state == "PENDING") dao.update(row.copy(
                attempts = attempts,
                retryAfterMillis = next,
            ))
        }
    }

    private suspend fun updatePending(row: LocalReport) = database.withTransaction {
        if (dao.find(row.owner, row.clientId)?.state == "PENDING") dao.update(row)
    }

    private suspend fun merge(owner: String, report: ServerReport) {
        val old = dao.find(owner, report.clientId)
        if (old != null && (old.revision > report.revision || old.serverId?.let { it != report.id } == true)) return
        if (old?.body?.let { !matchesPayload(it, report.contents) } == true) return
        val row = (old ?: LocalReport(owner, report.clientId, report.observedAtMillis, null)).copy(
            state = "SUBMITTED", serverId = report.id, moderation = report.status, revision = report.revision,
            failure = null, attempts = 0, retryAfterMillis = 0,
        )
        if (old == null) dao.insert(row) else dao.update(row)
    }

    private fun key(lease: AccountLease) = "${http.originKey}|${lease.owner}"

    private fun requireActive(lease: AccountLease) {
        if (!account.isCurrent(lease)) throw AccountException("Sign in again to continue.", 401)
    }

    override fun close() {
        if (databaseHandle.isInitialized()) database.close()
    }
}

class ReportSyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    // Previously queued work may run after an in-place upgrade. Preserve its Room rows.
    override suspend fun doWork(): Result = Result.success()
}

private data class ServerReport(
    val id: String, val clientId: String, val status: String, val revision: Int, val observedAtMillis: Long,
    val contents: ReportContents,
)

private const val REPORT_PAGE_SIZE = 20

private fun parseHistory(body: String): List<ServerReport> = parseReportJson {
    val history = JSONArray(body)
    require(history.length() <= REPORT_PAGE_SIZE)
    List(history.length()) { decodeReport(history.getJSONObject(it)) }
} ?: throw IOException("The backend returned an invalid report history.")

private fun parseSubmission(body: String, expectedId: String) = parseReportJson {
    decodeReport(JSONObject(body)).takeIf { it.clientId == expectedId }
}

private fun decodeReport(json: JSONObject): ServerReport {
    val id = json.get("id") as String
    val clientId = json.get("clientReportId") as String
    val status = json.get("status") as String
    val revision = json.get("revision")
    require(isUuid(id) && isUuid(clientId) && json.get("hazardType") == "BLIND_TURN")
    require(status in setOf("PENDING", "UNDER_REVIEW", "NEEDS_EVIDENCE", "REVIEWED", "REJECTED", "VERIFIED", "WITHDRAWN"))
    require(revision is Int && revision >= 0)
    val contents = decodeContents(json)
    val presentation = if (json.optBoolean("demoReport")) "DEMO_SUBMITTED" else status
    return ServerReport(id, clientId, presentation, revision, contents.observedAt.toEpochMilli(), contents)
}

private fun matchesPayload(body: String, contents: ReportContents): Boolean =
    parseReportJson { decodeContents(JSONObject(body)) } == contents

private fun decodeContents(json: JSONObject): ReportContents = ReportContents(
    (json.get("latitude") as Number).toDouble(), (json.get("longitude") as Number).toDouble(),
    if (json.isNull("horizontalAccuracyMeters")) null else (json.get("horizontalAccuracyMeters") as Number).toDouble(),
    Instant.parse(json.get("observedAt") as String),
    if (json.isNull("description")) null else json.get("description") as String,
    json.optBoolean("allowDemoPublication"),
)

private inline fun <T> parseReportJson(block: () -> T): T? = try {
    block()
} catch (_: JSONException) {
    null
} catch (_: IllegalArgumentException) {
    null
} catch (_: ClassCastException) {
    null
} catch (_: DateTimeParseException) {
    null
} catch (_: ArithmeticException) {
    null
}

