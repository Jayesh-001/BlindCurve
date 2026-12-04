package com.blindcurve.app.remote

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReportPersistenceTest {
    @Test fun reopeningDatabasePreservesExactPayloadAndIsolatesAccounts() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-reports-${UUID.randomUUID()}.db"
        val id = UUID.randomUUID().toString()
        val payload = """{"clientReportId":"$id","observedAt":"2026-12-03T00:00:00Z"}"""
        val row = LocalReport("owner-a", id, 1796256000000, payload)
        fun open() = Room.databaseBuilder(context, ReportDatabase::class.java, name).build()
        try {
            val database = open()
            try {
                assertNotEquals(-1L, database.reports().insert(row))
            } finally {
                database.close()
            }
            val reopened = open()
            try {
                val dao = reopened.reports()
                assertEquals(row, dao.pending("owner-a").single())
                assertTrue(dao.observe("owner-b").first().isEmpty())
                assertEquals(-1L, dao.insert(row.copy(body = "different")))
                assertEquals(payload, dao.find("owner-a", id)?.body)
                assertNotEquals(-1L, dao.insert(row.copy(owner = "owner-b")))
                assertEquals(1, dao.pending("owner-a").size)
                assertEquals(1, dao.pending("owner-b").size)
            } finally {
                reopened.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
        Unit
    }

    @Test fun repeatedOutagesAndAccountChangesPreserveOneRequestUntilRecovery() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-queue-${UUID.randomUUID()}.db"
        val api = QueueApi()
        val account = queueSession(api)
        val lease = checkNotNull(account.lease())
        var now = Instant.parse("2026-12-03T00:00:00Z").toEpochMilli()
        val first = UUID.randomUUID().toString()
        val second = UUID.randomUUID().toString()
        fun repository() = ReportRepository(context, account, fixtureHttp(), name) { now }
        try {
            repository().use { reports ->
                reports.enqueue(lease, first, 0.1, 0.2, 5.0, now, "fixture one", allowDemoPublication = true)
                reports.enqueue(lease, second, 0.1, 0.2, 5.0, now + 1, "fixture two")
                api.status = 429
                assertFalse(reports.sendPending(null))
                assertFalse(reports.sendPending(null))
                assertEquals(1, api.posts.size)
                api.status = 503
                repeat(9) {
                    now += 3_700_000
                    assertFalse(reports.sendPending(null))
                }
                assertEquals(setOf(first), api.posts.map { JSONObject(it).getString("clientReportId") }.toSet())
            }
            account.logout()
            api.owner = UUID.randomUUID().toString()
            account.login("other@example.test", "fixture")
            repository().use { reports ->
                val count = api.posts.size
                assertTrue(reports.sendPending(null))
                assertEquals(count, api.posts.size)
            }
            account.logout()
            api.owner = lease.owner
            account.login("first@example.test", "fixture")
            val recovered = checkNotNull(account.lease())
            repository().use { reports ->
                now += 3_700_000
                api.status = 201
                api.loseResponse = true
                assertFalse(reports.sendPending(null))
                now += 3_700_000
                assertTrue(reports.sendPending(null))
                assertEquals(setOf(first, second), api.serverRows.keys)
                val repeats = api.posts.filter { JSONObject(it).getString("clientReportId") == first }
                assertEquals(1, repeats.distinct().size)
                assertTrue(JSONObject(repeats.first()).getBoolean("allowDemoPublication"))
                assertTrue(reports.observe(recovered).first().all { it.state == "SUBMITTED" })
                assertEquals("DEMO_SUBMITTED", reports.observe(recovered).first().single { it.clientId == first }.moderation)
            }
        } finally {
            context.deleteDatabase(name)
        }
        Unit
    }

    @Test fun sameUuidWithDifferentContentsNeverReconcilesAsSubmitted() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-conflict-${UUID.randomUUID()}.db"
        val api = QueueApi()
        val account = queueSession(api)
        val lease = checkNotNull(account.lease())
        val whenObserved = Instant.parse("2026-12-03T00:00:00Z")
        val id = UUID.randomUUID().toString()
        try {
            ReportRepository(context, account, fixtureHttp(), name).use { reports ->
                reports.enqueue(lease, id, 0.1, 0.2, 5.0, whenObserved.toEpochMilli(), "local")
                api.serverRows[id] = JSONObject().put("id", UUID.randomUUID().toString())
                    .put("clientReportId", id).put("hazardType", "BLIND_TURN").put("latitude", 0.1)
                    .put("longitude", 0.2).put("horizontalAccuracyMeters", 5.0)
                    .put("observedAt", whenObserved.toString()).put("description", "other")
                    .put("status", "PENDING").put("revision", 0)
                reports.reconcileHistory(lease)
                assertEquals("PENDING", reports.observe(lease).first().single().state)
                api.status = 409
                assertTrue(reports.sendPending(null))
                reports.reconcileHistory(lease)
                assertEquals("FAILED", reports.observe(lease).first().single().state)
            }
        } finally {
            context.deleteDatabase(name)
        }
        Unit
    }

    private suspend fun queueSession(api: QueueApi) = AccountSession(api, object : AccountVault {
        override fun read(): RefreshRecord? = null
        override fun write(record: RefreshRecord) = Unit
        override fun clear() = Unit
        override fun markRefreshing() = Unit
    }).apply {
        restore()
        login("queue@example.test", "fixture")
    }

    private fun fixtureHttp() = BackendHttp("https://fixture.example.test", false)

    private class QueueApi : AccountApi {
        var owner = UUID.randomUUID().toString()
        val posts = mutableListOf<String>()
        val serverRows = linkedMapOf<String, JSONObject>()
        var status = 201
        var loseResponse = false
        override suspend fun register(email: String, displayName: String, password: String) = Unit
        override suspend fun login(email: String, password: String) = TokenPair("fixture", "refresh")
        override suspend fun refresh(token: String) = TokenPair("rotated", "refresh2")
        override suspend fun logout(token: String) = true
        override suspend fun profile(access: String) = AccountProfile(owner, "queue@example.test", "Queue", "USER")
        override suspend fun request(path: String, access: String, body: String?, maxBytes: Int): BackendResponse {
            if (body == null) return BackendResponse(200, JSONArray(serverRows.values.toList()).toString())
            posts += body
            if (status != 201) return BackendResponse(status, "{}", if (status == 429) 60L else null)
            val request = JSONObject(body)
            val id = request.getString("clientReportId")
            val exists = id in serverRows
            val response = serverRows.getOrPut(id) {
                request.put("id", UUID.randomUUID().toString()).put("status", "PENDING").put("revision", 0)
                    .put("demoReport", request.optBoolean("allowDemoPublication"))
            }
            if (loseResponse) {
                loseResponse = false
                throw IOException("Fixture lost acknowledgement")
            }
            return BackendResponse(if (exists) 200 else 201, response.toString())
        }
    }
}
