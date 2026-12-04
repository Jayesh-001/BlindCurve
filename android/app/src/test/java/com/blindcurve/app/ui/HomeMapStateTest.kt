package com.blindcurve.app.ui

import com.blindcurve.app.domain.GeoPoint
import com.blindcurve.app.domain.GpsDiagnostics
import com.blindcurve.app.domain.GpsStatus
import com.blindcurve.app.domain.InternetStatus
import com.blindcurve.app.domain.LocationAccess
import com.blindcurve.app.domain.LocationFix
import com.blindcurve.app.domain.TripEndReason
import com.blindcurve.app.domain.TripSession
import com.blindcurve.app.domain.TripState
import com.blindcurve.app.domain.TripStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMapStateTest {
    private val time = 10_000_000_000L
    private val fix = LocationFix(GeoPoint(12.9, 80.1), 8f, time)
    private val gps = GpsDiagnostics(GpsStatus.AVAILABLE, active = true, fix = fix)

    @Test fun mapKeyAndConnectivityDetermineWhetherToMountRenderer() {
        assertEquals(MapAvailability.UNCONFIGURED, mapAvailability(false, InternetStatus.ONLINE, false))
        assertEquals(MapAvailability.CHECKING, mapAvailability(true, InternetStatus.CHECKING, false))
        assertEquals(MapAvailability.AVAILABLE, mapAvailability(true, InternetStatus.ONLINE, false))
        assertEquals(MapAvailability.OFFLINE, mapAvailability(true, InternetStatus.NO_VALIDATED_INTERNET, false))
        assertEquals(MapAvailability.OFFLINE, mapAvailability(true, InternetStatus.UNAVAILABLE, false))
    }

    @Test fun onlineMapOpensImmediatelyAndOfflineRenderingNeedsCachedMarks() {
        assertTrue(MapAvailability.AVAILABLE.canRender(false))
        assertTrue(MapAvailability.OFFLINE.canRender(true))
        assertFalse(MapAvailability.OFFLINE.canRender(false))
        assertFalse(MapAvailability.DISABLED.canRender(true))
    }

    @Test fun enteringMarkingSuspendsFollowAndLateGpsCannotResetViewport() {
        val camera = MapCameraPolicy()
        camera.recenter(fix.position)
        camera.browse()
        assertFalse(camera.acceptFrame("route selected earlier", activeTrip = true))
        assertEquals(LocationCameraAction.HOLD, camera.location(null, keepInView = false))
        assertEquals(LocationCameraAction.HOLD, camera.location(GeoPoint(14.0, 81.0), keepInView = false))
        assertFalse(camera.acceptFrame("route selected earlier", activeTrip = false))
    }

    @Test fun loadTimeoutIgnoresLateCallbacksAndNewAttemptCanRender() {
        val timedOut = MapLoad.LOADING.update(rendered = false)
        assertEquals(MapLoad.UNAVAILABLE, timedOut)
        assertEquals(MapLoad.UNAVAILABLE, timedOut.update(rendered = true))
        val rendered = MapLoad.LOADING.update(rendered = true)
        assertEquals(MapLoad.READY, rendered)
        assertEquals(MapLoad.READY, rendered.update(rendered = false))
    }

    @Test fun recenterUsesCurrentFixAndZoomsOutForHigherUncertainty() {
        val precise = mapLocation(LocationAccess.PRECISE, gps, TripState(), time)
        assertEquals(fix.position, precise.fix?.position)
        assertEquals(17f, precise.recenterZoom, 0f)
        val approximate = gps.copy(
            status = GpsStatus.APPROXIMATE,
            fix = fix.copy(horizontalAccuracyMeters = 1_500f),
        )
        val coarse = mapLocation(LocationAccess.APPROXIMATE, approximate, TripState(), time)
        assertEquals(1_500f, requireNotNull(coarse.accuracyMeters), 0f)
        assertTrue(coarse.recenterZoom < precise.recenterZoom)
    }

    @Test fun permissionLossOrDowngradeRemovesPreviousFix() {
        for (access in listOf(LocationAccess.NONE, LocationAccess.BLOCKED, LocationAccess.APPROXIMATE)) {
            val location = mapLocation(access, gps, TripState(), time)
            assertNull(location.fix)
            assertEquals(GpsStatus.PERMISSION_CHANGED, location.status)
        }
        assertEquals(fix, mapLocation(LocationAccess.PRECISE, gps, TripState(), time).fix)
    }

    @Test fun staleMissingMockAndDisabledFixesCannotAppearOrRecenter() {
        assertNull(mapLocation(LocationAccess.PRECISE, gps, TripState(), time - 1).fix)
        val stale = mapLocation(LocationAccess.PRECISE, gps, TripState(), time + 5_001_000_000L)
        assertNull(stale.fix)
        assertEquals(GpsStatus.STALE, stale.status)
        for (status in listOf(GpsStatus.WAITING, GpsStatus.MISSING, GpsStatus.DISABLED, GpsStatus.MOCK)) {
            assertNull(mapLocation(LocationAccess.PRECISE, gps.copy(status = status), TripState(), time).fix)
        }
        assertNull(mapLocation(LocationAccess.PRECISE, gps.copy(fix = null), TripState(), time).fix)
    }

    @Test fun mapFallbackDoesNotEndTripOrSwitchToIdleDiagnostics() {
        val trip = TripSession({ time }, { 0 })
        val id = requireNotNull(trip.requestStart())
        assertTrue(trip.promoted(id))
        val tracking = trip.state.value
        val offline = mapAvailability(true, InternetStatus.NO_VALIDATED_INTERNET, false)
        assertEquals(MapAvailability.OFFLINE, offline)
        assertNull(mapLocation(LocationAccess.PRECISE, gps, tracking, time).fix)
        assertTrue(trip.state.value.tracking)
        assertEquals(tracking, trip.state.value)
        val tripFix = fix.copy(position = GeoPoint(14.0, 81.0))
        assertEquals(
            tripFix,
            mapLocation(LocationAccess.PRECISE, gps, tracking.copy(gps = gps.copy(fix = tripFix)), time).fix,
        )
        trip.requestStop(id, TripEndReason.USER)
        assertNull(mapLocation(LocationAccess.PRECISE, gps, trip.state.value, time).fix)
    }

    @Test fun syntheticTripSuppressesRendererAndIgnoresLiveFix() {
        val trip = TripSession({ time }, { 0 })
        val id = requireNotNull(trip.requestStart(synthetic = true))
        assertTrue(trip.promoted(id))
        val synthetic = trip.state.value
        assertEquals(MapAvailability.DISABLED, mapAvailability(true, InternetStatus.ONLINE, synthetic.synthetic))
        assertNull(mapLocation(LocationAccess.PRECISE, gps, synthetic, time).fix)
        assertTrue(trip.state.value.synthetic && trip.state.value.tracking)
        assertFalse(showMapStudy(true, synthetic))
    }

    @Test fun temporaryFixLossAndTripBoundariesPreserveAFramedViewport() {
        val camera = MapCameraPolicy()
        assertTrue(camera.acceptFrame("route", activeTrip = false))
        assertFalse(camera.acceptFrame("route", activeTrip = true))
        assertEquals(LocationCameraAction.HOLD, camera.location(null, keepInView = true))
        assertEquals(LocationCameraAction.HOLD, camera.location(fix.position, keepInView = false))
        assertFalse(camera.acceptFrame("study", activeTrip = true)) // Route expires.
        assertFalse(camera.acceptFrame("study", activeTrip = false))
        assertFalse(camera.acceptFrame(null, activeTrip = false))
    }

    @Test fun firstValidFixInitializesAndOnlyNewRouteFramesAfterBrowse() {
        val camera = MapCameraPolicy()
        assertEquals(LocationCameraAction.HOLD, camera.location(null, keepInView = false))
        assertEquals(LocationCameraAction.INITIALIZE, camera.location(fix.position, keepInView = false))
        assertEquals(LocationCameraAction.HOLD, camera.location(fix.position, keepInView = false))
        assertTrue(camera.acceptFrame("route A", activeTrip = false))
        assertEquals(LocationCameraAction.HOLD, camera.location(fix.position, keepInView = false))
        assertFalse(camera.acceptFrame("route A", activeTrip = false))
        assertTrue(camera.acceptFrame("route B", activeTrip = false))
    }

    @Test fun recenterEnablesFollowAndGesturesSuspendIt() {
        val camera = MapCameraPolicy()
        camera.browse()
        assertFalse(camera.recenter(null))
        assertEquals(LocationCameraAction.HOLD, camera.location(fix.position, keepInView = false))
        assertTrue(camera.recenter(fix.position))
        assertEquals(LocationCameraAction.FOLLOW, camera.location(fix.position, keepInView = false))
        camera.browse()
        assertEquals(LocationCameraAction.HOLD, camera.location(fix.position, keepInView = false))
        assertEquals(LocationCameraAction.FOLLOW, camera.location(fix.position, keepInView = true))
    }

    @Test fun mapInteractionDoesNotDependOnMotionMeasurementsOrTripOwnership() {
        for (status in TripStatus.entries) {
            val state = TripState(status = status, gps = gps.copy(fix = fix.copy(speedAccuracyMetersPerSecond = null)))
            assertTrue(ordinaryMapInteraction(state))
            assertEquals(!state.ownsLocation, ordinaryMapInteraction(state.copy(synthetic = true)))
        }
    }

    @Test fun reportSourceCanReuseTheActiveGpsOwnerButRejectsSyntheticAndTransitions() {
        assertTrue(reportHasLocationSource(TripState()))
        assertTrue(reportHasLocationSource(TripState(id = "live", status = TripStatus.ACTIVE, gps = gps)))
        assertFalse(reportHasLocationSource(TripState(id = "demo", status = TripStatus.ACTIVE, synthetic = true)))
        assertFalse(reportHasLocationSource(TripState(id = "start", status = TripStatus.STARTING)))
        assertFalse(reportHasLocationSource(TripState(id = "stop", status = TripStatus.STOPPING)))
    }

    @Test fun selectedStudyPersistsForEveryLiveTransitionIndependentlyOfRoute() {
        val camera = MapCameraPolicy()
        for (status in listOf(TripStatus.IDLE, TripStatus.STARTING, TripStatus.ACTIVE, TripStatus.STOPPING, TripStatus.ENDED)) {
            val trip = TripState(status = status)
            camera.acceptFrame(status.name, trip.ownsLocation)
            assertTrue(showMapStudy(true, trip))
            assertFalse(showMapStudy(false, trip))
        }
    }

    @Test fun malformedAndFlaggedMockFixesCannotInitializeCamera() {
        for (bad in listOf(fix.copy(position = GeoPoint(95.0, 80.0)), fix.copy(isMock = true))) {
            val result = mapLocation(LocationAccess.PRECISE, gps.copy(fix = bad), TripState(), time)
            assertNull(result.fix)
            assertEquals(LocationCameraAction.HOLD, MapCameraPolicy().location(result.fix?.position, keepInView = true))
        }
    }
}
