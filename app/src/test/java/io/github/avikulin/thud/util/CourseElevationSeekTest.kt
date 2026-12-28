package io.github.avikulin.thud.util

import org.junit.Assert.assertEquals
import org.junit.Test

class CourseElevationSeekTest {

    @Test
    fun leftEdgeMapsToZeroMeters() {
        val distance = CourseElevationSeek.distanceAtPlotX(
            x = 10f,
            plotLeft = 10f,
            plotRight = 110f,
            totalDistanceM = 10_000.0
        )
        assertEquals(0.0, distance, 0.0)
    }

    @Test
    fun midpointMapsToHalfTheCourse() {
        val distance = CourseElevationSeek.distanceAtPlotX(
            x = 60f,
            plotLeft = 10f,
            plotRight = 110f,
            totalDistanceM = 10_000.0
        )
        assertEquals(5_000.0, distance, 0.0)
    }

    @Test
    fun rightEdgeMapsToTotalDistance() {
        val distance = CourseElevationSeek.distanceAtPlotX(
            x = 110f,
            plotLeft = 10f,
            plotRight = 110f,
            totalDistanceM = 10_000.0
        )
        assertEquals(10_000.0, distance, 0.0)
    }

    @Test
    fun touchesOutsideThePlotClampToTheCourseEnds() {
        val left = CourseElevationSeek.distanceAtPlotX(
            x = -20f,
            plotLeft = 10f,
            plotRight = 110f,
            totalDistanceM = 8_000.0
        )
        val right = CourseElevationSeek.distanceAtPlotX(
            x = 400f,
            plotLeft = 10f,
            plotRight = 110f,
            totalDistanceM = 8_000.0
        )
        assertEquals(0.0, left, 0.0)
        assertEquals(8_000.0, right, 0.0)
    }

    @Test
    fun zeroWidthPlotAndEmptyTrackReturnZero() {
        val zeroWidth = CourseElevationSeek.distanceAtPlotX(
            x = 50f,
            plotLeft = 40f,
            plotRight = 40f,
            totalDistanceM = 5_000.0
        )
        val emptyTrack = CourseElevationSeek.distanceAtPlotX(
            x = 50f,
            plotLeft = 10f,
            plotRight = 110f,
            totalDistanceM = 0.0
        )
        assertEquals(0.0, zeroWidth, 0.0)
        assertEquals(0.0, emptyTrack, 0.0)
    }
}
