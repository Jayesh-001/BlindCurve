package com.blindcurve.app.ui

import com.blindcurve.app.domain.GeoPoint
import org.json.JSONObject

internal const val STUDY_ASSET = "dehradun_mussoorie_study.json"
internal const val STUDY_EDITION = "92075f283839de009a5cccff2422eb23540a2f70e9146533d19aa463217c0aa7"

internal enum class StudyKind(val wire: String, val label: String) {
    WITHHELD("withheld", "Withheld section"),
    BEND("geometric_bend", "Bend candidate"),
    HAIRPIN("hairpin_like", "Hairpin candidate"),
}

internal data class StudyLine(val kind: StudyKind, val points: List<GeoPoint>)

internal class StudyArea private constructor(
    val southWest: GeoPoint,
    val northEast: GeoPoint,
    val lines: List<StudyLine>,
) {
    fun count(kind: StudyKind): Int = lines.count { it.kind == kind }

    companion object {
        fun decode(data: String): StudyArea {
            require(data.length <= 65_536)
            val packet = JSONObject(data)
            require(packet.getString("edition") == STUDY_EDITION)
            val bounds = packet.getJSONArray("bounds")
            val west = bounds.getDouble(0)
            val south = bounds.getDouble(1)
            val east = bounds.getDouble(2)
            val north = bounds.getDouble(3)
            require(west in -180.0..180.0 && east in west..180.0 && east > west)
            require(south in -90.0..90.0 && north in south..90.0 && north > south)
            val rows = packet.getJSONArray("lines")
            require(rows.length() in 1..100)
            val ids = mutableSetOf<String>()
            val lines = List(rows.length()) { index ->
                val item = rows.getJSONObject(index)
                require(ids.add(item.getString("id")))
                val wireKind = item.getString("kind")
                val kind = requireNotNull(StudyKind.entries.firstOrNull { it.wire == wireKind })
                val coordinates = item.getJSONArray("points")
                require(coordinates.length() in 2..256)
                val points = List(coordinates.length()) { vertex ->
                    val pair = coordinates.getJSONArray(vertex)
                    require(pair.length() == 2)
                    val longitude = pair.getDouble(0)
                    val latitude = pair.getDouble(1)
                    require(longitude in west..east && latitude in south..north)
                    GeoPoint(latitude, longitude)
                }
                StudyLine(kind, points)
            }
            return StudyArea(GeoPoint(south, west), GeoPoint(north, east), lines.sortedBy { it.kind })
        }
    }
}
