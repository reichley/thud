package io.github.avikulin.thud.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class CourseGeometryTest {

    @Test
    fun haversineOneMillidegreeLatitudeIsAbout111Meters() {
        val meters = CourseGeometry.haversineMeters(0.0, 0.0, 0.001, 0.0)
        assertEquals(111.195, meters, 0.5)
    }

    @Test
    fun buildTrackAccumulatesDistanceAndInterpolatesMissingElevation() {
        val raw = listOf(
            GpxParser.RawPoint(0.0, 0.0, 100.0),
            GpxParser.RawPoint(0.001, 0.0, null),
            GpxParser.RawPoint(0.002, 0.0, 120.0)
        )
        val track = CourseGeometry.buildTrack(raw, "climb")
        assertEquals("climb", track.name)
        assertEquals(3, track.points.size)
        assertEquals(0.0, track.points[0].distanceM, 0.01)
        assertTrue(track.totalDistanceM > 200.0)
        assertEquals(110.0, track.points[1].rawElevationM, 0.01)
    }

    @Test
    fun smoothingReducesASingleElevationSpike() {
        val raw = (0..20).map { i ->
            val ele = if (i == 10) 180.0 else 100.0
            GpxParser.RawPoint(i * 0.0002, 0.0, ele)
        }
        val track = CourseGeometry.buildTrack(raw)
        val spike = track.points[10]
        assertTrue(
            "smoothed spike ${spike.smoothedElevationM} should sit below raw 180",
            spike.smoothedElevationM < 150.0
        )
        assertTrue(spike.smoothedElevationM > 100.0)
        assertEquals(180.0, spike.rawElevationM, 0.0)
    }

    @Test
    fun gradeAtUsesSmoothedElevationOverDistance() {
        // ~111.2 m north, +11.12 m elevation → about 10% before smoothing edge effects.
        val raw = listOf(
            GpxParser.RawPoint(0.0, 0.0, 0.0),
            GpxParser.RawPoint(0.0005, 0.0, 5.56),
            GpxParser.RawPoint(0.0010, 0.0, 11.12)
        )
        val track = CourseGeometry.buildTrack(raw)
        val grade = CourseGeometry.gradeAt(track, track.totalDistanceM / 2.0)
        assertEquals(10.0, grade, 1.5)
    }

    @Test
    fun interpolateMidpointLiesHalfwayAlongTheSegment() {
        val raw = listOf(
            GpxParser.RawPoint(0.0, 0.0, 10.0),
            GpxParser.RawPoint(0.002, 0.0, 30.0)
        )
        val track = CourseGeometry.buildTrack(raw)
        val mid = CourseGeometry.interpolate(track, track.totalDistanceM / 2.0)
        assertEquals(0.001, mid.latitude, 0.00005)
        assertEquals(0.0, mid.longitude, 0.0)
        assertEquals(track.totalDistanceM / 2.0, mid.distanceM, 0.01)
        assertTrue(mid.elevationM in 10.0..30.0)
    }

    @Test
    fun remainingDistanceShrinksAsProgressAdvances() {
        val raw = listOf(
            GpxParser.RawPoint(0.0, 0.0, 0.0),
            GpxParser.RawPoint(0.001, 0.0, 0.0)
        )
        val track = CourseGeometry.buildTrack(raw)
        val remainingStart = CourseGeometry.remainingDistanceM(track, 0.0)
        val remainingMid = CourseGeometry.remainingDistanceM(track, track.totalDistanceM / 2.0)
        assertEquals(track.totalDistanceM, remainingStart, 0.01)
        assertEquals(track.totalDistanceM / 2.0, remainingMid, 0.5)
        assertTrue(abs(CourseGeometry.remainingDistanceM(track, track.totalDistanceM + 50)) < 0.01)
    }
}
