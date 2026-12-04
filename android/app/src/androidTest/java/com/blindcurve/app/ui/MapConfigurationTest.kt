package com.blindcurve.app.ui

import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.blindcurve.app.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MapConfigurationTest {
    @Suppress("DEPRECATION")
    @Test fun manifestMetadataAndRendererGateAgree() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manifest = context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
        val mapsKey = manifest.metaData?.getString("com.google.android.geo.API_KEY")
        assertTrue("Missing Maps SDK metadata", !mapsKey.isNullOrBlank())
        assertEquals(
            "Maps metadata and the renderer configuration differ",
            BuildConfig.BC_MAPS_CONFIGURED,
            mapsKey != "BLINDCURVE_MAPS_DISABLED",
        )
    }
}
