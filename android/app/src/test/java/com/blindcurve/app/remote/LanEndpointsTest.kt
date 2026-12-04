package com.blindcurve.app.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LanEndpointsTest {
    @Test
    fun sameHostIsUsedForBothTlsEndpoints() {
        val endpoints = checkNotNull(LanEndpoints.fromHost(" 192.168.137.1 "))
        assertEquals("https://192.168.137.1:8443", endpoints.https)
        assertEquals("ssl://192.168.137.1:8883", endpoints.mqtt)
        assertEquals(endpoints, LanEndpoints.fromHttps(endpoints.https))
        assertEquals("ssl://172.31.42.1:8883", LanEndpoints.fromHost("172.31.42.1")?.mqtt)
        assertEquals("https://10.0.0.1:8443", LanEndpoints.fromHost("10.0.0.1")?.https)
    }

    @Test
    fun rejectsPublicHostsAndNonCanonicalAddressInput() {
        for (input in listOf("127.0.0.1", "8.8.8.8", "172.32.0.1", "192.168.0.256",
            "192.168.01.1", "192.168.0.1:8443", "192.168.0.1/other", "localhost", "::1")
        ) assertNull(input, LanEndpoints.fromHost(input))
    }

    @Test
    fun rejectsNonTlsAndUnexpectedOriginComponents() {
        for (origin in listOf("http://192.168.0.1:8443", "https://192.168.0.1",
            "https://192.168.0.1:8883", "https://192.168.0.1:8443/", "https://192.168.0.1:8443?token=x",
            "https://client@192.168.0.1:8443", "https://192.168.0.1:8443#fragment")
        ) assertNull(origin, LanEndpoints.fromHttps(origin))
    }
}
