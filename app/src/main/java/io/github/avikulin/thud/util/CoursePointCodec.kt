package io.github.avikulin.thud.util

import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON codec for persisted course points. Canonical units: degrees and meters.
 */
object CoursePointCodec {

    fun encode(points: List<GpxParser.RawPoint>): String {
        val array = JSONArray()
        for (point in points) {
            val obj = JSONObject()
            obj.put("lat", point.latitude)
            obj.put("lon", point.longitude)
            if (point.elevationM != null) {
                obj.put("ele", point.elevationM)
            }
            array.put(obj)
        }
        return array.toString()
    }

    fun decode(json: String): List<GpxParser.RawPoint> {
        if (json.isBlank()) return emptyList()
        return try {
            val array = JSONArray(json)
            val points = ArrayList<GpxParser.RawPoint>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val lat = obj.optDouble("lat", Double.NaN)
                val lon = obj.optDouble("lon", Double.NaN)
                if (lat.isNaN() || lon.isNaN()) continue
                val ele = if (obj.has("ele") && !obj.isNull("ele")) obj.optDouble("ele") else null
                points.add(GpxParser.RawPoint(lat, lon, ele))
            }
            points
        } catch (_: Exception) {
            emptyList()
        }
    }
}
