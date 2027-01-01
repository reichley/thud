package io.github.avikulin.thud.util

import io.github.avikulin.thud.data.model.WorkoutDataPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CourseGpsSegmentTest {

    @Test
    fun continuousFixesStayInOneSegment() {
        val points = listOf(
            fix(0, 0.000, 40.0000, -105.0, 0.0),
            fix(1_000, 0.003, 40.000027, -105.0, 3.0),
            fix(2_000, 0.006, 40.000054, -105.0, 6.0)
        )

        val segments = CourseGps.fixSegments(points)

        assertEquals(1, segments.size)
        assertEquals(3, segments.single().size)
        assertFalse(CourseGps.isTrackBreak(points[0], points[1]))
    }

    @Test
    fun continuousRunHighlightsFromStartToCurrentDistance() {
        val points = listOf(
            fix(0, 0.000, 40.0000, -105.0, 0.0),
            fix(1_000, 0.003, 40.000027, -105.0, 3.0)
        )

        val ranges = CourseGps.completedCourseRanges(
            points = points,
            currentDistanceM = 3.0,
            courseTotalM = 8_000.0
        )

        assertEquals(1, ranges.size)
        assertEquals(0.0, ranges.single().start, 0.01)
        assertEquals(3.0, ranges.single().endInclusive, 0.01)
    }

    @Test
    fun dropInJumpSplitsFixesIntoSeparateSegments() {
        val points = listOf(
            fix(0, 0.000, 40.0000, -105.0, 0.0),
            fix(1_000, 0.003, 40.000027, -105.0, 3.0),
            fix(2_000, 0.006, 40.0450, -105.0, 5_000.0),
            fix(3_000, 0.009, 40.045027, -105.0, 5_003.0)
        )

        val segments = CourseGps.fixSegments(points)

        assertEquals(2, segments.size)
        assertEquals(listOf(0.0, 3.0), segments[0].map { it.courseDistanceM })
        assertEquals(listOf(5_000.0, 5_003.0), segments[1].map { it.courseDistanceM })
        assertTrue(CourseGps.isTrackBreak(points[1], points[2]))
        assertFalse(CourseGps.isTrackBreak(points[2], points[3]))
    }

    @Test
    fun completedRangesDoNotFillTheSkippedCourseBetweenDropIns() {
        val points = listOf(
            fix(0, 0.000, 40.0000, -105.0, 0.0),
            fix(1_000, 0.200, 40.0018, -105.0, 200.0),
            fix(2_000, 0.203, 40.0450, -105.0, 5_000.0),
            fix(3_000, 0.250, 40.04545, -105.0, 5_050.0)
        )

        val ranges = CourseGps.completedCourseRanges(
            points = points,
            currentDistanceM = 5_050.0,
            courseTotalM = 8_000.0
        )

        assertEquals(2, ranges.size)
        assertEquals(0.0, ranges[0].start, 0.01)
        assertEquals(200.0, ranges[0].endInclusive, 0.01)
        assertEquals(5_000.0, ranges[1].start, 0.01)
        assertEquals(5_050.0, ranges[1].endInclusive, 0.01)
    }

    @Test
    fun dropInBeforeAnyRunningDoesNotMarkTheSkippedPrefixComplete() {
        val ranges = CourseGps.completedCourseRanges(
            points = emptyList(),
            currentDistanceM = 5_000.0,
            courseTotalM = 8_000.0
        )

        assertTrue(
            "a drop-in with no recorded running must not highlight 0..drop-in, got $ranges",
            ranges.isEmpty() || ranges.all { it.endInclusive - it.start < 1.0 }
        )
    }

    @Test
    fun trackFromFixesDoesNotJoinADropInJumpIntoOnePolyline() {
        val points = listOf(
            fix(0, 0.000, 40.0000, -105.0, 0.0),
            fix(1_000, 0.050, 40.00045, -105.0, 50.0),
            fix(2_000, 0.053, 40.0450, -105.0, 5_000.0),
            fix(3_000, 0.103, 40.04545, -105.0, 5_050.0)
        )

        val tracks = CourseGps.tracksFromFixes(points, "split")

        assertEquals(2, tracks.size)
        tracks.forEach { track ->
            assertTrue(!track.isEmpty)
            val span = CourseGeometry.haversineMeters(
                track.points.first().latitude,
                track.points.first().longitude,
                track.points.last().latitude,
                track.points.last().longitude
            )
            assertTrue("each rebuilt segment should stay local, span=$span", span < 200.0)
        }
        val joined = CourseGps.trackFromFixes(points, "joined")
        assertTrue(joined == null || joined.points.none { point ->
            point.distanceM > 80.0 && point.distanceM < 4_000.0
        })
    }

    private fun fix(
        elapsedMs: Long,
        distanceKm: Double,
        lat: Double,
        lon: Double,
        courseDistanceM: Double
    ): WorkoutDataPoint {
        return WorkoutDataPoint(
            timestampMs = 1_700_000_000_000L + elapsedMs,
            elapsedMs = elapsedMs,
            speedKph = 10.8,
            inclinePercent = 1.0,
            heartRateBpm = 140.0,
            distanceKm = distanceKm,
            elevationGainM = 0.0,
            courseLatitude = lat,
            courseLongitude = lon,
            courseElevationM = 1_600.0,
            courseDistanceM = courseDistanceM
        )
    }
}
