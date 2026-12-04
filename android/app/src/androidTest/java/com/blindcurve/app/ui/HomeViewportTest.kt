package com.blindcurve.app.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeViewportTest {
    @Test fun homeReentryCanReuseViewportWithoutPersistingItToANewSession() {
        val viewport = HomeViewport()
        val chosen = CameraPosition.fromLatLngZoom(LatLng(11.4, 76.7), 15f)
        viewport.camera.position = chosen
        assertEquals(chosen, viewport.camera.position)
        assertNotEquals(chosen, HomeViewport().camera.position)
    }
}
