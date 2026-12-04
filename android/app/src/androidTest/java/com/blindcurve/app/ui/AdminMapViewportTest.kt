package com.blindcurve.app.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.blindcurve.app.domain.GeoPoint
import com.blindcurve.app.domain.GpsStatus
import com.blindcurve.app.domain.LocationFix
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AdminMapViewportTest {
    @Test fun reportAndAuthoringSelectionsFocusTheirRecordedCoordinates() {
        val report = GeoPoint(30.4, 78.1)
        val preview = AdminMapPreview(GeoPoint(30.42, 78.07)).reposition(GeoPoint(30.45, 78.09))
        val camera = newAdminViewport()
        camera.position = adminFocusPosition(report)
        assertEquals(report.latitude, camera.position.target.latitude, 0.0)
        assertEquals(report.longitude, camera.position.target.longitude, 0.0)
        camera.position = adminFocusPosition(preview.point)
        assertEquals(preview.point.latitude, camera.position.target.latitude, 0.0)
        assertEquals(preview.point.longitude, camera.position.target.longitude, 0.0)
        assertEquals(15f, camera.position.zoom, 0f)
    }

    @Test fun approximateRecenterUsesCoarserZoomAndPermissionResetUsesPublicViewport() {
        val fix = LocationFix(GeoPoint(30.4, 78.1), 5f, 5_000_000_000)
        val precise = requireNotNull(MapLocation(GpsStatus.AVAILABLE, fix).adminRecenterPosition())
        val approx = requireNotNull(MapLocation(GpsStatus.APPROXIMATE,
            fix.copy(horizontalAccuracyMeters = 1500f)).adminRecenterPosition())
        val viewport = newAdminViewport()
        viewport.position = approx
        assertEquals(approx, viewport.position)
        assertTrue(approx.zoom < precise.zoom)
        assertNull(MapLocation(GpsStatus.PERMISSION_CHANGED).adminRecenterPosition())
        assertNotEquals(approx.target, newAdminViewport().position.target)
    }
}
