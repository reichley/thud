package io.github.avikulin.thud.util

import io.github.avikulin.thud.data.model.WorkoutDataPoint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * End-of-run course map photo naming and summary stats.
 * The PNG sits next to screenshots so Garmin upload can find it by run.
 */
object CourseMapPhoto {

    const val FILENAME_SUFFIX = "_course.png"

    private val SANITIZE_REGEX = Regex("[^a-zA-Z0-9_-]")
    private val FILENAME_DATE_FORMAT = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)

    data class Stats(
        val courseName: String,
        val distanceM: Double,
        val durationSeconds: Int,
        val avgSpeedKph: Double,
        val elevationGainM: Double,
        val avgHeartRateBpm: Int,
        val progressM: Double,
        val courseDistanceM: Double
    )

    fun filename(workoutName: String, startTimeMs: Long): String {
        val sanitized = workoutName.replace(SANITIZE_REGEX, "_")
        val dateStr = synchronized(FILENAME_DATE_FORMAT) {
            FILENAME_DATE_FORMAT.format(Date(startTimeMs))
        }
        return "${sanitized}_${dateStr}$FILENAME_SUFFIX"
    }

    fun isCoursePhoto(filename: String): Boolean = filename.endsWith(FILENAME_SUFFIX)

    fun stats(
        workoutName: String,
        courseName: String?,
        workoutData: List<WorkoutDataPoint>,
        track: CourseGeometry.CourseTrack?
    ): Stats {
        val last = workoutData.lastOrNull()
        val distanceM = (last?.distanceKm ?: 0.0) * 1000.0
        val durationSeconds = ((last?.elapsedMs ?: 0L) / 1000L).toInt().coerceAtLeast(0)
        val avgSpeedKph = if (durationSeconds > 0) {
            (distanceM / 1000.0) / (durationSeconds / 3600.0)
        } else {
            0.0
        }
        val hrSamples = workoutData.map { it.heartRateBpm }.filter { it > 0.0 }
        val avgHr = if (hrSamples.isEmpty()) 0 else hrSamples.average().toInt()
        val progressM = last?.courseDistanceM
            ?: track?.let { distanceM.coerceIn(0.0, it.totalDistanceM) }
            ?: 0.0
        return Stats(
            courseName = courseName?.takeIf { it.isNotBlank() } ?: workoutName,
            distanceM = distanceM,
            durationSeconds = durationSeconds,
            avgSpeedKph = avgSpeedKph,
            elevationGainM = last?.elevationGainM ?: 0.0,
            avgHeartRateBpm = avgHr,
            progressM = progressM,
            courseDistanceM = track?.totalDistanceM ?: progressM
        )
    }
}
