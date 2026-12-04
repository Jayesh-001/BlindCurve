package com.blindcurve.app.ui

import com.blindcurve.app.domain.GeoPoint
import com.blindcurve.app.remote.LocalReport
import com.blindcurve.app.remote.AccountProfile
import com.blindcurve.app.remote.AccountState
import com.blindcurve.app.remote.BackendResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class NavigationPreviewTest {
    @Test fun separatesRouteProviderAndBackendFailures() {
        fun message(status: Int, code: String) =
            routeResponseProblem(BackendResponse(status, """{"code":"$code","detail":"ignored"}""")).orEmpty()
        assertTrue(message(401, "AUTHENTICATION_REQUIRED").contains("session expired"))
        assertTrue(message(403, "ACCOUNT_AUTHORIZATION_DENIED").contains("backend denied"))
        assertTrue(message(403, "").contains("updated backend"))
        assertTrue(message(502, "ROUTES_PROVIDER_CREDENTIAL_REJECTED").contains("server credential"))
        assertTrue(message(429, "ROUTES_PROVIDER_QUOTA").contains("Google Routes quota"))
        assertTrue(message(429, "ROUTE_RATE_LIMITED").contains("request limit"))
        assertTrue(message(503, "ROUTES_NOT_CONFIGURED").contains("not configured"))
    }
    @Test fun routeEligibilityUsesCurrentAccountAndLocation() {
        val guest = AccountState(loading = false)
        val user = guest.copy(profile = AccountProfile("id", "user@example.test", "User", "USER"))
        fun reason(state: AccountState, resumed: Boolean = true, fix: Boolean = true, cooldown: Boolean = false) =
            routeBlockReason(state, true, resumed, true, fix, false, cooldown)
        assertTrue(reason(AccountState())!!.contains("Restoring"))
        assertTrue(reason(guest)!!.contains("Sign in"))
        assertTrue(reason(guest.copy(expired = true))!!.contains("expired"))
        assertNull(reason(user))
        assertTrue(reason(user, resumed = false)!!.contains("Home"))
        assertNull(reason(user))
        assertTrue(reason(user, fix = false)!!.contains("fresh fix"))
        assertTrue(reason(user, cooldown = true)!!.contains("Wait"))
        assertTrue(reason(guest)!!.contains("Sign in"))
    }
    @Test fun rejectsOutdatedQueriesAndCancelsInFlightSearch() = runBlocking {
        var query = "Ooty"
        assertNull(debouncedDestinationResults("Coonoor", { query }, 0) { error("Obsolete query sent") })
        assertNull(debouncedDestinationResults("Ooty", { query }, 0) { query = "Coonoor"; "old results" })
        val entered = CompletableDeferred<Unit>()
        val unfinished = CompletableDeferred<String>()
        val job = async {
            debouncedDestinationResults("Coonoor", { query }, 0) {
                entered.complete(Unit)
                unfinished.await()
            }
        }
        entered.await()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
    }
    @Test fun validatesQueriesAndRotatesCompletedOrAbandonedSessions() {
        assertNull(destinationQuery(" a "))
        assertNull(destinationQuery("abc\ndef"))
        assertNull(destinationQuery("a".repeat(121)))
        assertEquals("Ooty", destinationQuery(" Ooty "))
        var count = 0
        val session = DestinationSession { ++count }
        assertEquals(1, session.token())
        assertEquals(1, session.token())
        assertEquals(1, session.finish())
        assertNull(session.finish())
        assertEquals(2, session.token())
        session.finish()
        assertEquals(3, session.token())
    }

    @Test fun checksEncodedPolylineBoundsAndCompleteness() {
        val decoded = decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq\u0060@")
        assertEquals(listOf(GeoPoint(38.5, -120.2), GeoPoint(40.7, -120.95), GeoPoint(43.252, -126.453)), decoded)
        assertThrows(IllegalArgumentException::class.java) { decodePolyline("???~") }
        assertThrows(IllegalArgumentException::class.java) { decodePolyline("?????".repeat(10_000)) }
    }

    @Test fun skipsWithdrawnAndExpiredReportsAndLabelsOwnReportUnverified() {
        val body = """{"latitude":12.0,"longitude":80.0}"""
        val now = 100_000_000L
        val report = LocalReport("owner", "id", now, body)
        assertEquals(listOf(ContextPin(GeoPoint(12.0, 80.0), PinKind.OWN_REPORT)), ownReportPins(
            listOf(report, report.copy(moderation = "WITHDRAWN"), report.copy(observedAtMillis = 1)), now,
        ))
        assertTrue(publishedPins(null, "owner", "permit", now).isEmpty())
    }
}
