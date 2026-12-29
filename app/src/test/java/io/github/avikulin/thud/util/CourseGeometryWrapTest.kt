package io.github.avikulin.thud.util

import org.junit.Assert.assertEquals
import org.junit.Test

class CourseGeometryWrapTest {

    @Test
    fun distancesInsideTheCourseAreUnchanged() {
        assertEquals(0.0, CourseGeometry.wrapDistanceM(0.0, 1_000.0), 0.0)
        assertEquals(250.0, CourseGeometry.wrapDistanceM(250.0, 1_000.0), 0.0)
        assertEquals(999.0, CourseGeometry.wrapDistanceM(999.0, 1_000.0), 0.0)
    }

    @Test
    fun exactLapBoundariesStayAtTheFinish() {
        assertEquals(1_000.0, CourseGeometry.wrapDistanceM(1_000.0, 1_000.0), 0.0)
        assertEquals(1_000.0, CourseGeometry.wrapDistanceM(2_000.0, 1_000.0), 0.0)
        assertEquals(1_000.0, CourseGeometry.wrapDistanceM(3_000.0, 1_000.0), 0.0)
    }

    @Test
    fun distancePastALapWrapsIntoTheNextLap() {
        assertEquals(1.0, CourseGeometry.wrapDistanceM(1_001.0, 1_000.0), 0.0)
        assertEquals(250.0, CourseGeometry.wrapDistanceM(2_250.0, 1_000.0), 0.0)
        assertEquals(40.0, CourseGeometry.wrapDistanceM(5_040.0, 1_000.0), 0.0)
    }

    @Test
    fun negativeDistanceClampsToTheStart() {
        assertEquals(0.0, CourseGeometry.wrapDistanceM(-25.0, 1_000.0), 0.0)
    }

    @Test
    fun emptyCourseWrapsToZero() {
        assertEquals(0.0, CourseGeometry.wrapDistanceM(100.0, 0.0), 0.0)
    }

    @Test
    fun upcomingGradeLooksAheadAcrossTheFinish() {
        val track = CourseInclineEngineTest.multiGradeTrack()
        val nearFinish = track.totalDistanceM - 40.0
        val wrappedAhead = CourseGeometry.wrapDistanceM(
            nearFinish + CourseGeometry.UPCOMING_LOOKAHEAD_M,
            track.totalDistanceM
        )
        val expected = CourseGeometry.gradeAt(track, wrappedAhead)
        assertEquals(expected, CourseGeometry.upcomingGrade(track, nearFinish), 0.01)
    }
}
