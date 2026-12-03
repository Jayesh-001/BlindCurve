package com.blindcurve.app.remote

import org.junit.Assert.assertEquals
import org.junit.Test

class ReportPolicyTest {
    @Test fun temporaryFailureBackoffStaysBoundedAfterManyAttempts() {
        assertEquals(30_000L, reportRetryDelayMillis(1, null))
        assertEquals(60_000L, reportRetryDelayMillis(2, null))
        assertEquals(3_600_000L, reportRetryDelayMillis(8, null))
        assertEquals(3_600_000L, reportRetryDelayMillis(100, null))
        assertEquals(90_000L, reportRetryDelayMillis(1, 90))
    }
}
