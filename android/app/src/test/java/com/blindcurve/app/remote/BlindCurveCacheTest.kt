package com.blindcurve.app.remote

import com.blindcurve.app.domain.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BlindCurveCacheTest {
    private val id = "7bd69080-7b40-4619-9b5a-bb615c06f177"
    private val mark = """{"id":"$id","latitude":30.43,"longitude":78.08}"""

    @Test
    fun onlyValidBoundedFeedCanReplaceTheSnapshot() {
        assertEquals(listOf(BlindCurveMark(id, GeoPoint(30.43, 78.08))), decodeBlindCurveMarks("[$mark]"))
        assertEquals(emptyList<BlindCurveMark>(), decodeBlindCurveMarks("[]"))
        assertNull(decodeBlindCurveMarks("[$mark,$mark]"))
        assertNull(decodeBlindCurveMarks("[$mark,{}]"))
        assertNull(decodeBlindCurveMarks("[${mark.replace("30.43", "91.0")}]"))
        assertNull(decodeBlindCurveMarks(List(101) { mark }.joinToString(",", "[", "]")))
    }

    @Test
    fun offlineSnapshotRequiresTheSameSessionAndAnUnexpiredTimestamp() {
        val savedAt = 1000L
        val snapshot = BlindCurveSnapshot(savedAt, listOf(BlindCurveMark(id, GeoPoint(30.43, 78.08))))
        val body = encodeBlindCurveSnapshot("original-session", snapshot)
        assertEquals(snapshot, decodeBlindCurveSnapshot(body, "original-session", savedAt + 1))
        assertNull(decodeBlindCurveSnapshot(body, "new-session", savedAt + 1))
        assertNull(decodeBlindCurveSnapshot(body, "original-session", savedAt - 1))
        assertNull(decodeBlindCurveSnapshot(body, "original-session", savedAt + BLIND_CURVE_CACHE_MILLIS))
        assertNull(decodeBlindCurveSnapshot("{invalid", "original-session", savedAt))
    }
}
