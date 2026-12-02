package com.blindcurve.app.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class FoundationStateTest {
    @Test fun deniedPermissionsGiveNoLocationAccess() {
        assertEquals(LocationAccess.NONE, LocationAccess.fromGrants(fine = false, coarse = false))
    }

    @Test fun approximateGrantDoesNotBecomePrecise() {
        assertEquals(LocationAccess.APPROXIMATE, LocationAccess.fromGrants(fine = false, coarse = true))
    }

    @Test fun fineGrantGivesPrecisePermission() {
        assertEquals(LocationAccess.PRECISE, LocationAccess.fromGrants(fine = true, coarse = true))
    }

    @Test fun tripCanStartAndEndRepeatedly() {
        val started = TripPreview.IDLE.start()
        assertEquals(TripPreview.ACTIVE, started)
        assertEquals(started, started.start())
        assertEquals(TripPreview.IDLE, started.end())
        assertEquals(TripPreview.IDLE, started.end().end())
    }
}
