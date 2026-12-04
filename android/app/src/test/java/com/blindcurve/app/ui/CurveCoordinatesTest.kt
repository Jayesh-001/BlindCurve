package com.blindcurve.app.ui

import com.blindcurve.app.domain.GeoPoint
import com.blindcurve.app.domain.GpsDiagnostics
import com.blindcurve.app.domain.GpsStatus
import com.blindcurve.app.domain.LocationAccess
import com.blindcurve.app.domain.LocationFix
import com.blindcurve.app.domain.TripState
import com.blindcurve.app.domain.TripStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CurveCoordinatesTest {
    @Test
    fun clipboardCopiesOnlyThePairAndManualEntryRequiresAReference() {
        val point = GeoPoint(30.400446, 77.968105)
        for (source in listOf(CurveCoordinateSource.GOOGLE_MAP, CurveCoordinateSource.DEVICE_GPS)) {
            val selection = CurveCoordinates.from(point, source)
            val text = requireNotNull(selection.clipboardText())
            assertEquals("30.400446, 77.968105", text)
            val pasted = CurveCoordinates().edit(text)
            assertEquals(point, pasted.point)
            assertNull(pasted.saveReference("", "Device GPS"))
            assertFalse(pasted.canSaveMapPin(providerAuthorized = true))
        }
    }

    @Test
    fun parsesCoordinatePairsAndRejectsInvalidValues() {
        for (input in listOf(" -30.25, 78.0 ", "-30.25 78", "-30.25\n78", "-30.25;78")) {
            assertEquals(input, GeoPoint(-30.25, 78.0), CurveCoordinates().edit(input).point)
        }
        for (input in listOf("12", "12,,78", "12,181", "-91,78", "12,NaN", "12,78,3")) {
            assertNull(input, CurveCoordinates().edit(input).point)
        }
    }

    @Test
    fun onlyUneditedMapTapCanUseExplicitProviderCapability() {
        val selected = CurveCoordinates.from(GeoPoint(30.0, 78.0), CurveCoordinateSource.GOOGLE_MAP)
        assertFalse(selected.canSaveMapPin(providerAuthorized = false))
        assertTrue(selected.canSaveMapPin(providerAuthorized = true))
        val moved = selected.edit("31.5, -80.0")
        assertEquals(GeoPoint(31.5, -80.0), moved.point)
        assertFalse(moved.canSaveMapPin(providerAuthorized = true))
        assertNull(moved.saveReference("Survey", "Device GPS"))
    }

    @Test
    fun gpsSaveUsesAutomaticReferenceUntilCoordinatesAreEdited() {
        val gps = CurveCoordinates.from(GeoPoint(30.0, 78.0), CurveCoordinateSource.DEVICE_GPS)
        assertEquals("30.0, 78.0", gps.clipboardText())
        assertEquals("Device GPS", gps.saveReference("", "Device GPS"))
        assertEquals(CurveCoordinateSource.DEVICE_GPS, gps.edit("30.000, 78").source)
        val edited = gps.edit("31, 78")
        assertEquals(CurveCoordinateSource.INDEPENDENT, edited.source)
        assertNull(edited.saveReference("", "Device GPS"))
        assertEquals("Survey", edited.saveReference(" Survey ", "Device GPS"))
    }

    @Test
    fun gpsSelectionRequiresFreshPreciseNonMockFixFromTheCurrentOwner() {
        val fix = LocationFix(GeoPoint(30.0, 78.0), 8f, 9_000_000_000L, isMock = false)
        val gps = GpsDiagnostics(GpsStatus.AVAILABLE, active = true, fix = fix)
        val now = 10_000_000_000L
        val precise = LocationAccess.PRECISE
        val idle = TripState()
        val active = TripState(status = TripStatus.ACTIVE, gps = gps)
        assertEquals(fix.position, curveGpsPoint(precise, gps, idle, now))
        assertEquals(fix.position, curveGpsPoint(precise, GpsDiagnostics(), active, now))
        assertNull(curveGpsPoint(precise, gps, active.copy(gps = GpsDiagnostics()), now))
        assertNull(curveGpsPoint(precise, gps, active.copy(synthetic = true), now))
        assertNull(curveGpsPoint(LocationAccess.APPROXIMATE, gps, idle, now))
        assertNull(curveGpsPoint(precise, gps, idle, now + 6_000_000_000L))
        assertNull(curveGpsPoint(precise, gps.copy(fix = fix.copy(isMock = true)), idle, now))
        assertNull(curveGpsPoint(precise, gps.copy(fix = fix.copy(horizontalAccuracyMeters = 65f)), idle, now))
    }
}
