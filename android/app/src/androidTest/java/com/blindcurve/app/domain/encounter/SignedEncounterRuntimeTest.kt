package com.blindcurve.app.domain.encounter

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SignedEncounterRuntimeTest {
    @Test
    fun debugAssetVerifiesAndExpiresOnTheAndroidProvider() {
        assumeTrue("Requires a runtime with native Ed25519 verification", SignedBenchPeer.platformAvailable())
        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
        val fixture = assets.open("phase4b-wire.txt").bufferedReader(Charsets.US_ASCII).use { it.readLines() }
        val run = SignedSyntheticRun(fixture, 1000)
        assertEquals(EncounterKind.UNKNOWN, run.at(1899).kind)
        assertEquals(EncounterKind.ONCOMING, run.at(1900).kind)
        assertEquals(EncounterKind.UNKNOWN, run.at(2901).kind)
    }
}
