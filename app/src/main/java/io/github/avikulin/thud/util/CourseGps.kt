package io.github.avikulin.thud.util

import io.github.avikulin.thud.data.model.WorkoutDataPoint
import kotlin.math.roundToInt

/**
 * Course-mode GPS helpers. FIT stores latitude and longitude as semicircles
 * (`degrees * 2^31 / 180`). Distance stays the treadmill / Stryd stream;
 * these coordinates only place that distance on the loaded GPX course.
 */
object CourseGps {

    /** `2^31 / 180`. FIT semicircle conversion factor. */
    const val SEMICIRCLES_PER_DEGREE = 2147483648.0 / 180.0

    data class Fix(
        val latitude: Double,
        val longitude: Double,
        val elevationM: Double,
        val distanceM: Double
    )

    fun degreesToSemicircles(degrees: Double): Int {
        return (degrees * SEMICIRCLES_PER_DEGREE).roundToInt()
    }

    fun semicirclesToDegrees(semicircles: Int): Double {
        return semicircles / SEMICIRCLES_PER_DEGREE
    }

    fun hasFix(point: WorkoutDataPoint): Boolean {
        val lat = point.courseLatitude ?: return false
        val lon = point.courseLongitude ?: return false
        return lat.isFinite() && lon.isFinite()
    }

    fun firstFix(points: List<WorkoutDataPoint>): WorkoutDataPoint? {
        return points.firstOrNull { hasFix(it) }
    }

    fun lastFix(points: List<WorkoutDataPoint>): WorkoutDataPoint? {
        return points.lastOrNull { hasFix(it) }
    }

    /**
     * Rebuild a drawable track from stamped course fixes when the live
     * [CourseGeometry.CourseTrack] is no longer in memory.
     */
    fun trackFromFixes(points: List<WorkoutDataPoint>, name: String? = null): CourseGeometry.CourseTrack? {
        val raw = points.mapNotNull { point ->
            if (!hasFix(point)) return@mapNotNull null
            GpxParser.RawPoint(
                latitude = point.courseLatitude!!,
                longitude = point.courseLongitude!!,
                elevationM = point.courseElevationM
            )
        }
        if (raw.size < 2) return null
        val track = CourseGeometry.buildTrack(raw, name)
        return track.takeUnless { it.isEmpty }
    }

    /**
     * Drop course GPS stamps so FIT export writes a normal treadmill file.
     * Distance, pace, HR, power, incline, and climb stay on the original samples.
     */
    fun stripFixes(points: List<WorkoutDataPoint>): List<WorkoutDataPoint> {
        return points.map { point ->
            if (point.courseLatitude == null &&
                point.courseLongitude == null &&
                point.courseElevationM == null &&
                point.courseDistanceM == null
            ) {
                point
            } else {
                point.copy(
                    courseLatitude = null,
                    courseLongitude = null,
                    courseElevationM = null,
                    courseDistanceM = null
                )
            }
        }
    }
}
