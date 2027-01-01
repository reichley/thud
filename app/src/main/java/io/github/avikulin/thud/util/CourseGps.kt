package io.github.avikulin.thud.util

import io.github.avikulin.thud.data.model.WorkoutDataPoint
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Course-mode GPS helpers. FIT stores latitude and longitude as semicircles
 * (`degrees * 2^31 / 180`). Distance stays the treadmill / Stryd stream;
 * these coordinates only place that distance on the loaded GPX course.
 */
object CourseGps {

    /** `2^31 / 180`. FIT semicircle conversion factor. */
    const val SEMICIRCLES_PER_DEGREE = 2147483648.0 / 180.0

    /**
     * Extra meters allowed between consecutive course fixes before the jump
     * is treated as a drop-in rather than ordinary 1 Hz running.
     */
    const val TRACK_BREAK_SLACK_M = 40.0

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
     * True when [curr] is a drop-in or other teleport relative to [prev].
     * Ordinary running and a geographic loop wrap stay continuous.
     */
    fun isTrackBreak(prev: WorkoutDataPoint, curr: WorkoutDataPoint): Boolean {
        if (!hasFix(prev) || !hasFix(curr)) return false
        val runDeltaM = ((curr.distanceKm - prev.distanceKm) * 1000.0).coerceAtLeast(0.0)
        val geoM = CourseGeometry.haversineMeters(
            prev.courseLatitude!!, prev.courseLongitude!!,
            curr.courseLatitude!!, curr.courseLongitude!!
        )
        if (geoM > runDeltaM + TRACK_BREAK_SLACK_M) return true
        val prevCourse = prev.courseDistanceM ?: return false
        val currCourse = curr.courseDistanceM ?: return false
        val courseAdvanceM = currCourse - prevCourse
        // A loop wrap moves course distance backward while geography stays close.
        if (courseAdvanceM < -TRACK_BREAK_SLACK_M) return false
        return abs(courseAdvanceM - runDeltaM) > TRACK_BREAK_SLACK_M
    }

    /** Split stamped course fixes into contiguous run segments. */
    fun fixSegments(points: List<WorkoutDataPoint>): List<List<WorkoutDataPoint>> {
        val segments = mutableListOf<MutableList<WorkoutDataPoint>>()
        var previous: WorkoutDataPoint? = null
        for (point in points) {
            if (!hasFix(point)) continue
            val last = previous
            if (last == null || isTrackBreak(last, point) || segments.isEmpty()) {
                segments.add(mutableListOf(point))
            } else {
                segments.last().add(point)
            }
            previous = point
        }
        return segments
    }

    /**
     * Course-distance ranges that were actually run. Drop-in jumps leave a
     * gap instead of filling from the start of the course to the new point.
     */
    fun completedCourseRanges(
        points: List<WorkoutDataPoint>,
        currentDistanceM: Double?,
        courseTotalM: Double
    ): List<ClosedFloatingPointRange<Double>> {
        val ranges = mutableListOf<ClosedFloatingPointRange<Double>>()
        var segmentStart: Double? = null
        var segmentEnd: Double? = null
        var previous: WorkoutDataPoint? = null
        for (point in points) {
            val distance = point.courseDistanceM ?: continue
            if (!hasFix(point)) continue
            val last = previous
            if (last == null || segmentStart == null || segmentEnd == null) {
                segmentStart = distance
                segmentEnd = distance
            } else if (isWrapAdvance(last, point, courseTotalM)) {
                ranges.add(segmentStart..courseTotalM.coerceAtLeast(segmentEnd))
                segmentStart = 0.0
                segmentEnd = distance
            } else if (isTrackBreak(last, point)) {
                ranges.add(segmentStart..segmentEnd)
                segmentStart = distance
                segmentEnd = distance
            } else {
                segmentEnd = distance
            }
            previous = point
        }
        val live = currentDistanceM
        if (live != null && live.isFinite()) {
            val last = previous
            if (last == null || segmentStart == null || segmentEnd == null) {
                // Drop-in before any recorded sample: show the marker only.
            } else {
                val lastCourse = last.courseDistanceM ?: live
                val wrapped = courseTotalM > 0.0 && live + TRACK_BREAK_SLACK_M < lastCourse
                if (!wrapped && abs(live - lastCourse) > TRACK_BREAK_SLACK_M) {
                    ranges.add(segmentStart..segmentEnd)
                    ranges.add(live..live)
                } else if (wrapped) {
                    ranges.add(segmentStart..courseTotalM.coerceAtLeast(segmentEnd))
                    ranges.add(0.0..live)
                } else {
                    ranges.add(segmentStart..maxOf(segmentEnd, live))
                }
            }
            return ranges.filter { it.endInclusive - it.start >= 0.0 }
        }
        if (segmentStart != null && segmentEnd != null) {
            ranges.add(segmentStart..segmentEnd)
        }
        return ranges
    }

    /**
     * Rebuild a drawable track from stamped course fixes when the live
     * [CourseGeometry.CourseTrack] is no longer in memory. Drop-in jumps
     * are not joined; the longest contiguous segment is returned.
     */
    fun trackFromFixes(points: List<WorkoutDataPoint>, name: String? = null): CourseGeometry.CourseTrack? {
        return tracksFromFixes(points, name).maxByOrNull { it.totalDistanceM }
    }

    /** One processed track per contiguous recorded segment. */
    fun tracksFromFixes(points: List<WorkoutDataPoint>, name: String? = null): List<CourseGeometry.CourseTrack> {
        return fixSegments(points).mapNotNull { segment ->
            val raw = segment.map { point ->
                GpxParser.RawPoint(
                    latitude = point.courseLatitude!!,
                    longitude = point.courseLongitude!!,
                    elevationM = point.courseElevationM
                )
            }
            if (raw.size < 2) return@mapNotNull null
            CourseGeometry.buildTrack(raw, name).takeUnless { it.isEmpty }
        }
    }

    private fun isWrapAdvance(
        prev: WorkoutDataPoint,
        curr: WorkoutDataPoint,
        courseTotalM: Double
    ): Boolean {
        if (courseTotalM <= 0.0) return false
        val prevCourse = prev.courseDistanceM ?: return false
        val currCourse = curr.courseDistanceM ?: return false
        if (currCourse >= prevCourse) return false
        val runDeltaM = ((curr.distanceKm - prev.distanceKm) * 1000.0).coerceAtLeast(0.0)
        val wrappedAdvanceM = (courseTotalM - prevCourse) + currCourse
        return abs(wrappedAdvanceM - runDeltaM) <= TRACK_BREAK_SLACK_M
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
