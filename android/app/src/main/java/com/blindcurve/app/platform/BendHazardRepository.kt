package com.blindcurve.app.platform

import android.content.Context
import android.content.pm.ApplicationInfo
import com.blindcurve.app.domain.GeoPoint
import com.blindcurve.app.domain.bend.BlindTurn
import com.blindcurve.app.domain.bend.BendKey
import com.blindcurve.app.domain.bend.HazardBundle
import com.blindcurve.app.domain.bend.HazardSource
import com.blindcurve.app.domain.bend.LocalFrame
import com.blindcurve.app.domain.bend.PointM
import com.blindcurve.app.domain.bend.Road
import com.blindcurve.app.domain.bend.RoadKey
import com.blindcurve.app.domain.bend.StationInterval
import java.io.IOException
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Only signed APK assets are accepted. The debug data source is never read by the trip path. */
internal class BendHazardRepository(private val context: Context) {
    fun forTrip() = load("local-hazards", HazardSource.VERIFIED_OFFLINE)

    fun forDemo(): HazardBundle? =
        if ((context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            load("synthetic-hairpin", HazardSource.SYNTHETIC_DEMO)
        } else null

    private fun load(name: String, expected: HazardSource): HazardBundle? = try {
        val bytes = context.assets.open("blindcurve/$name.json").use { it.readBytes() }
        val pin = context.assets.open("blindcurve/$name.sha256").bufferedReader().use { it.readText().trim() }
        require(bytes.size <= 512_000 && pin.matches(SHA256))
        require(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) } == pin)
        parse(JSONObject(bytes.decodeToString()), expected)
    } catch (_: IOException) {
        null
    } catch (_: JSONException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun parse(json: JSONObject, expected: HazardSource): HazardBundle {
        require(json.getInt("schema") == 1 && json.getString("source") == expected.name)
        require(json.getString("provenance").isNotBlank() && json.getString("source_digest").matches(SHA256))
        val roads = json.getJSONArray("roads").objects(64) { road ->
            val origin = road.getJSONArray("origin")
            require(origin.length() == 2)
            val frame = LocalFrame(GeoPoint(origin.getDouble(0), origin.getDouble(1)))
            val vertices = road.getJSONArray("vertices_en_station_m")
            require(vertices.length() in 2..4096)
            val points = (0 until vertices.length()).map { index ->
                val vertex = vertices.getJSONArray(index)
                require(vertex.length() == 3)
                PointM(vertex.getDouble(0), vertex.getDouble(1)) to vertex.getDouble(2)
            }
            Road(
                RoadKey(road.getString("id"), road.getString("version")), frame,
                points.map { it.first }, points.map { it.second }, road.getDouble("map_error_m"),
            )
        }
        val turns = json.getJSONArray("turns").objects(256) { turn ->
            val directions = turn.getJSONArray("directions")
            require(directions.length() in 1..2)
            BlindTurn(
                BendKey(RoadKey(turn.getString("road_id"), turn.getString("road_version")), turn.getString("zone_id")),
                StationInterval(turn.getDouble("entry_m"), turn.getDouble("exit_m")),
                (0 until directions.length()).map { directions.getInt(it) }.toSet(),
            )
        }
        return HazardBundle(expected, roads, turns)
    }

    private fun <T> JSONArray.objects(max: Int, parse: (JSONObject) -> T): List<T> {
        require(length() in 1..max)
        return (0 until length()).map { parse(getJSONObject(it)) }
    }

    private companion object {
        val SHA256 = Regex("[0-9a-f]{64}")
    }
}
