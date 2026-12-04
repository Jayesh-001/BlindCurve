package com.blindcurve.app.ui

import com.blindcurve.app.domain.GeoPoint
import org.junit.Assert.*
import org.junit.Test

class InformationalPinsTest {
    @Test fun validatesCoordinatesIndependentlyOfGoogleAndLocation() {
        assertEquals(GeoPoint(30.4, 78.1), independentPoint(" 30.4 ", "78.1"))
        assertEquals(GeoPoint(-90.0, 180.0), independentPoint("-90", "180"))
        for (value in listOf("", "NaN", "Infinity", "90.01")) assertNull(independentPoint(value, "78"))
        assertNull(independentPoint("30", "-180.01"))
    }

    @Test fun feedHasDistinctProvenanceAndBoundedExpiry() {
        val raw = """[{"latitude":30.4,"longitude":78.1,"category":"LANDSLIDE","description":"Reported debris","remainingSeconds":3}]"""
        val marker = decodeInformationalMarkers(raw, 1000).single()
        assertEquals(PinKind.INFORMATIONAL, marker.pin.kind)
        assertEquals("Informational hazard: Landslide", marker.pin.title)
        assertEquals(4000L, marker.deadline)
        assertEquals(16_000L, decodeInformationalMarkers(raw.replace(":3}", ":300}"), 1000).single().deadline)
        assertTrue(decodeInformationalMarkers("[]", 1000).isEmpty())
        assertThrows(IllegalArgumentException::class.java) {
            decodeInformationalMarkers(raw.replace("30.4", "91"), 1000)
        }
    }
}
