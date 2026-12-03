package com.blindcurve.app.remote

import com.blindcurve.app.remote.BackendHttp.Companion.readBounded
import java.nio.charset.CharacterCodingException
import java.time.Instant
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendHttpTest {
    @Test
    fun fixedOriginAllowsHttpsAndNormalizesApiSuffix() {
        val backend = BackendHttp("https://BACKEND.example:443/api/v1/", false)

        assertTrue(backend.configured)
        assertFalse(backend.isDebugLoopback)
        assertEquals("https://backend.example", backend.originKey)
        assertEquals("https://backend.example:8443", BackendHttp("https://backend.example:8443", false).originKey)
    }

    @Test
    fun httpAllowedOnlyForExactDebugReverseEndpoint() {
        val loopback = BackendHttp("http://127.0.0.1:8080", true)

        assertTrue(loopback.isDebugLoopback)
        assertEquals("http://127.0.0.1:8080", loopback.originKey)
        assertFalse(BackendHttp("http://127.0.0.1:8080", false).configured)
        for (url in listOf("http://127.0.0.1:8081", "http://localhost:8080", "http://[::1]:8080",
            "http://127.0.0.2:8080", "http://192.168.0.2:8080", "http://127.0.0.1:08080")) {
            assertFalse(BackendHttp(url, true).configured)
        }
    }

    @Test
    fun unconfiguredAndInvalidRequestsAreDefinitelyUnsent() {
        for (url in listOf("", "https://user@backend.example", "https://backend.example/base",
            "https://backend.example?key=value", "https://backend.example/#fragment")) {
            val backend = BackendHttp(url, false)
            assertNull(backend.originKey)
            val failure = assertThrows(BackendTransportException::class.java) {
                runBlocking { backend.request("/health") }
            }
            assertFalse(failure.requestMayHaveReachedServer)
        }

        val backend = BackendHttp("https://backend.example", false)
        for (path in listOf("//other.example/health", "https://other.example/health", "/../health",
            "/auth/%2e%2e/health", "/auth\\health", "/health#fragment", "/health?q=1#fragment")) {
            val failure = assertThrows(BackendTransportException::class.java) {
                runBlocking { backend.request(path) }
            }
            assertFalse(failure.requestMayHaveReachedServer)
        }
        val failure = assertThrows(BackendTransportException::class.java) {
            runBlocking { backend.request("/health", bearer = "bad\r\nsecret") }
        }
        assertFalse(failure.requestMayHaveReachedServer)
        assertFalse(failure.toString().contains("secret"))
    }

    @Test
    fun retryAfterSupportsDeltaSecondsAndDates() {
        val now = Instant.parse("2026-12-02T01:00:00.500Z")

        assertEquals(0L, BackendHttp.parseRetryAfter("0", now))
        assertEquals(12L, BackendHttp.parseRetryAfter("12", now))
        assertEquals(2L, BackendHttp.parseRetryAfter("Wed, 02 Dec 2026 01:00:02 GMT", now))
        assertEquals(0L, BackendHttp.parseRetryAfter("Wed, 02 Dec 2026 01:00:00 GMT", now))
        assertNull(BackendHttp.parseRetryAfter("-1", now))
        assertNull(BackendHttp.parseRetryAfter("9999999999999999999999", now))
    }

    @Test
    fun bodyLimitAppliesToKnownAndUnknownLengths() {
        assertEquals("é", "é".toResponseBody().readBounded(2))
        val known = assertThrows(BackendTransportException::class.java) {
            "é".toResponseBody().readBounded(1)
        }
        assertTrue(known.requestMayHaveReachedServer)

        val unknownLength = object : ResponseBody() {
            private val content = Buffer().writeUtf8("four")
            override fun contentType() = null
            override fun contentLength() = -1L
            override fun source() = content
        }
        assertThrows(BackendTransportException::class.java) { unknownLength.readBounded(3) }
        assertThrows(CharacterCodingException::class.java) {
            byteArrayOf(0xC3.toByte()).toResponseBody().readBounded(1)
        }
    }
}
