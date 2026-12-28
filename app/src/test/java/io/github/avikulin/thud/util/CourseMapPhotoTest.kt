package io.github.avikulin.thud.util

import io.github.avikulin.thud.data.model.WorkoutDataPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CourseMapPhotoTest {

    @Test
    fun filenameUsesWorkoutStartAndCourseSuffix() {
        val name = CourseMapPhoto.filename("Hill Repeats!", 1_700_000_000_000L)
        assertTrue(name.startsWith("Hill_Repeats_"))
        assertTrue(name.endsWith(CourseMapPhoto.FILENAME_SUFFIX))
        assertTrue(CourseMapPhoto.isCoursePhoto(name))
        assertFalse(CourseMapPhoto.isCoursePhoto("Hill_Repeats_2023-11-14_12-00-00.png"))
    }

    @Test
    fun statsPreferStampedCourseProgressOverRawDistance() {
        val start = 1_700_000_000_000L
        val points = listOf(
            point(start, 0L, 0.0, 120.0, 250.0),
            point(start + 60_000L, 60_000L, 0.2, 140.0, 450.0)
        )
        val track = CourseGeometry.buildTrack(
            listOf(
                GpxParser.RawPoint(40.0, -105.0, 1600.0),
                GpxParser.RawPoint(40.01, -105.0, 1620.0)
            ),
            "Ridge"
        )
        val stats = CourseMapPhoto.stats("Free Run", "Ridge", points, track)
        assertEquals("Ridge", stats.courseName)
        assertEquals(200.0, stats.distanceM, 0.01)
        assertEquals(60, stats.durationSeconds)
        assertEquals(12.0, stats.avgSpeedKph, 0.01)
        assertEquals(130, stats.avgHeartRateBpm)
        assertEquals(450.0, stats.progressM, 0.0)
        assertEquals(track.totalDistanceM, stats.courseDistanceM, 0.01)
    }

    @Test
    fun projectionCentersTheRouteInsideThePlot() {
        val track = CourseGeometry.buildTrack(
            listOf(
                GpxParser.RawPoint(40.0150, -105.2705, 1655.0),
                GpxParser.RawPoint(40.0160, -105.2690, 1660.0)
            )
        )
        val transform = CourseMapProjection.transform(track, width = 400f, height = 300f, pad = 8f)
        val start = transform.toView(track.points.first().latitude, track.points.first().longitude)
        val end = transform.toView(track.points.last().latitude, track.points.last().longitude)
        assertTrue(start.first in 8f..392f)
        assertTrue(start.second in 8f..292f)
        assertTrue(end.first in 8f..392f)
        assertTrue(end.second in 8f..292f)
        assertTrue(start.first != end.first || start.second != end.second)
    }

    private fun point(
        timestampMs: Long,
        elapsedMs: Long,
        distanceKm: Double,
        heartRateBpm: Double,
        courseDistanceM: Double
    ): WorkoutDataPoint {
        return WorkoutDataPoint(
            timestampMs = timestampMs,
            elapsedMs = elapsedMs,
            speedKph = 12.0,
            inclinePercent = 1.0,
            heartRateBpm = heartRateBpm,
            distanceKm = distanceKm,
            elevationGainM = 8.0,
            courseLatitude = 40.0150,
            courseLongitude = -105.2705,
            courseElevationM = 1655.0,
            courseDistanceM = courseDistanceM
        )
    }
}
