package io.github.avikulin.thud.service.garmin

import android.util.Log
import io.github.avikulin.thud.util.GpxParser
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Reads Garmin Connect courses using the active profile's OAuth session.
 *
 * List endpoints vary by account; this client tries the documented
 * `/course-service` paths and the `/web-gateway/course/owner/` envelope,
 * then downloads GPX or falls back to course-detail geoPoints.
 */
class GarminCourseClient(private val uploader: GarminConnectUploader) {

    companion object {
        private const val TAG = "GarminCourseClient"

        fun parseCourseList(json: String): List<GarminCourseSummary> {
            if (json.isBlank()) return emptyList()
            return try {
                val array = extractCourseArray(json) ?: return emptyList()
                parseCourseArray(array)
            } catch (_: Exception) {
                emptyList()
            }
        }

        fun parseCourseArray(array: JSONArray): List<GarminCourseSummary> {
            val result = mutableListOf<GarminCourseSummary>()
            val seen = mutableSetOf<Long>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val courseId = item.optLong("courseId", 0L)
                if (courseId <= 0L || !seen.add(courseId)) continue
                val name = item.optString("courseName", "").ifEmpty {
                    item.optString("name", "Course")
                }
                val distance = firstPositive(
                    item.optDouble("distanceInMeters", Double.NaN),
                    item.optDouble("distanceMeter", Double.NaN),
                    item.optDouble("distance", Double.NaN)
                )
                val gain = firstPositive(
                    item.optDouble("elevationGainInMeters", Double.NaN),
                    item.optDouble("elevationGainMeter", Double.NaN)
                )
                result.add(
                    GarminCourseSummary(
                        courseId = courseId,
                        name = name,
                        distanceMeters = distance,
                        elevationGainMeters = gain
                    )
                )
            }
            return result
        }

        fun parseDisplayName(json: String): String? {
            if (json.isBlank()) return null
            return try {
                val obj = JSONObject(json)
                sequenceOf("displayName", "userName", "username")
                    .map { obj.optString(it, "") }
                    .firstOrNull { it.isNotBlank() }
                    ?: obj.optJSONObject("userProfile")?.optString("displayName")?.takeIf { it.isNotBlank() }
            } catch (_: Exception) {
                null
            }
        }

        /**
         * Convert Garmin course-detail JSON geoPoints into GPX-equivalent raw points.
         */
        fun parseGeoPoints(json: String): List<GpxParser.RawPoint> {
            if (json.isBlank()) return emptyList()
            return try {
                val root = JSONObject(json)
                val array = root.optJSONArray("geoPoints") ?: return emptyList()
                parseGeoPointArray(array)
            } catch (_: Exception) {
                emptyList()
            }
        }

        fun parseGeoPointArray(array: JSONArray): List<GpxParser.RawPoint> {
            val points = mutableListOf<GpxParser.RawPoint>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val lat = firstFinite(
                    item.optDouble("latitude", Double.NaN),
                    item.optDouble("lat", Double.NaN)
                ) ?: continue
                val lon = firstFinite(
                    item.optDouble("longitude", Double.NaN),
                    item.optDouble("lon", Double.NaN)
                ) ?: continue
                val ele = firstFinite(
                    item.optDouble("elevation", Double.NaN),
                    item.optDouble("elevationInMeters", Double.NaN)
                )
                points.add(GpxParser.RawPoint(lat, lon, ele))
            }
            return points
        }

        fun parseCourseName(json: String): String? {
            if (json.isBlank()) return null
            return try {
                JSONObject(json).optString("courseName", "").ifEmpty { null }
            } catch (_: Exception) {
                null
            }
        }

        fun looksLikeGpx(body: String): Boolean {
            val trimmed = body.trimStart()
            return trimmed.startsWith("<") && trimmed.contains("gpx", ignoreCase = true)
        }

        private fun extractCourseArray(json: String): JSONArray? {
            val trimmed = json.trimStart()
            if (trimmed.startsWith("[")) return JSONArray(json)
            val obj = JSONObject(json)
            return obj.optJSONArray("coursesForUser")
                ?: obj.optJSONArray("courseList")
                ?: obj.optJSONArray("courses")
                ?: obj.optJSONArray("courseSummaries")
        }

        private fun firstPositive(vararg values: Double): Double? {
            for (value in values) {
                if (!value.isNaN() && value > 0.0) return value
            }
            return null
        }

        private fun firstFinite(vararg values: Double): Double? {
            for (value in values) {
                if (!value.isNaN()) return value
            }
            return null
        }
    }

    fun isAuthenticated(): Boolean = uploader.isAuthenticated()

    fun fetchCourseList(): GarminFetchResult<List<GarminCourseSummary>> {
        if (!uploader.isAuthenticated()) return GarminFetchResult.NotSignedIn

        val merged = linkedMapOf<Long, GarminCourseSummary>()
        var lastError: GarminFetchResult.Error? = null
        var sawSuccess = false

        fun absorb(result: GarminFetchResult<String>) {
            when (result) {
                is GarminFetchResult.Success -> {
                    sawSuccess = true
                    for (course in parseCourseList(result.data)) {
                        merged.putIfAbsent(course.courseId, course)
                    }
                }
                is GarminFetchResult.NotSignedIn -> return
                is GarminFetchResult.Error -> lastError = result
            }
        }

        absorb(get("/course-service/course", allowNotFound = true))
        absorb(get("/web-gateway/course/owner/", allowNotFound = true))
        absorb(get("/course-service/course/favorites", allowNotFound = true))

        if (merged.isEmpty()) {
            val displayName = fetchDisplayName()
            if (!displayName.isNullOrBlank()) {
                val encoded = URLEncoder.encode(displayName, Charsets.UTF_8.name())
                absorb(get("/course-service/course/owner/$encoded", allowNotFound = true))
            }
        }

        if (merged.isNotEmpty() || sawSuccess) {
            return GarminFetchResult.Success(merged.values.toList())
        }
        return lastError ?: GarminFetchResult.Success(emptyList())
    }

    /**
     * Download a course as GPX when possible, otherwise reconstruct points
     * from the course-detail geoPoints payload.
     */
    fun fetchCourseTrack(courseId: Long): GarminFetchResult<GarminCourseTrackPayload> {
        if (!uploader.isAuthenticated()) return GarminFetchResult.NotSignedIn

        when (val gpx = get("/course-service/course/gpx/$courseId", allowNotFound = true)) {
            is GarminFetchResult.Success -> {
                if (looksLikeGpx(gpx.data)) {
                    val parsed = GpxParser.parse(gpx.data)
                    if (parsed.points.size >= 2) {
                        return GarminFetchResult.Success(
                            GarminCourseTrackPayload(
                                name = parsed.name,
                                gpxXml = gpx.data,
                                points = parsed.points
                            )
                        )
                    }
                }
            }
            is GarminFetchResult.NotSignedIn -> return GarminFetchResult.NotSignedIn
            is GarminFetchResult.Error -> Log.w(TAG, "GPX download failed for $courseId: ${gpx.message}")
        }

        return when (val detail = get("/course-service/course/$courseId")) {
            is GarminFetchResult.Success -> {
                val points = parseGeoPoints(detail.data)
                if (points.size < 2) {
                    GarminFetchResult.Error("Garmin course $courseId has no usable points")
                } else {
                    GarminFetchResult.Success(
                        GarminCourseTrackPayload(
                            name = parseCourseName(detail.data),
                            gpxXml = null,
                            points = points
                        )
                    )
                }
            }
            is GarminFetchResult.NotSignedIn -> GarminFetchResult.NotSignedIn
            is GarminFetchResult.Error -> detail
        }
    }

    private fun fetchDisplayName(): String? {
        val paths = listOf(
            "/userprofile-service/socialProfile",
            "/userprofile-service/userprofile/user-settings/"
        )
        for (path in paths) {
            when (val result = get(path, allowNotFound = true)) {
                is GarminFetchResult.Success -> parseDisplayName(result.data)?.let { return it }
                is GarminFetchResult.NotSignedIn -> return null
                is GarminFetchResult.Error -> Log.w(TAG, "Display name fetch failed: ${result.message}")
            }
        }
        return null
    }

    private fun get(path: String, allowNotFound: Boolean = false): GarminFetchResult<String> {
        return when (val result = uploader.authenticatedGet(path)) {
            is GarminConnectUploader.AuthenticatedGetResult.Success ->
                GarminFetchResult.Success(result.body)
            is GarminConnectUploader.AuthenticatedGetResult.Unauthenticated ->
                GarminFetchResult.NotSignedIn
            is GarminConnectUploader.AuthenticatedGetResult.HttpError -> {
                if (allowNotFound && (result.code == 404 || result.code == 204)) {
                    GarminFetchResult.Success("")
                } else {
                    GarminFetchResult.Error("Garmin request failed (HTTP ${result.code})")
                }
            }
            is GarminConnectUploader.AuthenticatedGetResult.NetworkError ->
                GarminFetchResult.Error(result.message)
        }
    }
}

data class GarminCourseSummary(
    val courseId: Long,
    val name: String,
    val distanceMeters: Double? = null,
    val elevationGainMeters: Double? = null
)

data class GarminCourseTrackPayload(
    val name: String?,
    val gpxXml: String?,
    val points: List<GpxParser.RawPoint>
)
