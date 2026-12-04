package com.blindcurve.app.ui

import com.blindcurve.app.domain.GeoPoint
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class StudyAreaTest {
    private val asset = sequenceOf(File("src/main/assets"), File("android/app/src/main/assets"))
        .map { File(it, STUDY_ASSET) }.first { it.isFile }.readText()

    @Test fun packagedEditionContainsSampleCountsAndLongitudesAreNotSwapped() {
        val study = StudyArea.decode(asset)
        assertEquals(23, study.count(StudyKind.BEND))
        assertEquals(1, study.count(StudyKind.HAIRPIN))
        assertEquals(48, study.count(StudyKind.WITHHELD))
        assertEquals(GeoPoint(30.43, 78.074), study.southWest)
        assertEquals(GeoPoint(30.445, 78.085), study.northEast)
        assertEquals(study.lines.sortedBy { it.kind }, study.lines)
    }

    @Test fun rejectsAnUnknownEditionOrUnsupportedSourceKind() {
        assertThrows(IllegalArgumentException::class.java) {
            StudyArea.decode(asset.replace(STUDY_EDITION, "provider"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            StudyArea.decode(asset.replace("geometric_bend", "verified"))
        }
    }

    @Test fun rejectsAnIntervalOutsideTheStudyBoundary() {
        val changed = asset.replaceFirst(Regex("""\[78\.\d+,30\.\d+]"""), "[77,30.44]")
        assertThrows(IllegalArgumentException::class.java) { StudyArea.decode(changed) }
    }
}
