package io.github.avikulin.thud.util

import com.garmin.fit.Decode
import com.garmin.fit.MesgBroadcaster
import com.garmin.fit.RecordMesg
import com.garmin.fit.RecordMesgListener
import com.garmin.fit.SessionMesg
import com.garmin.fit.SessionMesgListener
import com.garmin.fit.Sport
import com.garmin.fit.SubSport
import io.github.avikulin.thud.data.model.WorkoutDataPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileInputStream

class CourseGpsFitExportTest {

    @Test
    fun semicircleRoundTripKeepsBoulderCoordinates() {
        val lat = 40.0150
        val lon = -105.2705
        val decodedLat = CourseGps.semicirclesToDegrees(CourseGps.degreesToSemicircles(lat))
        val decodedLon = CourseGps.semicirclesToDegrees(CourseGps.degreesToSemicircles(lon))
        assertEquals(lat, decodedLat, 1e-6)
        assertEquals(lon, decodedLon, 1e-6)
    }

    @Test
    fun courseFixesAreWrittenAndSportStaysTreadmill() {
        val start = 1_700_000_000_000L
        val points = listOf(
            coursePoint(start, 0L, 0.0, 40.0150, -105.2705, 1655.0, 0.0),
            coursePoint(start + 1000L, 1000L, 0.003, 40.0154, -105.2701, 1658.0, 50.0)
        )
        val file = File.createTempFile("course-gps", ".fit")
        try {
            FitFileExporter(null).writeFitFile(
                file = file,
                workoutData = points,
                workoutName = "CourseGps",
                startTimeMs = start
            )
            val decoded = decode(file)
            assertEquals(2, decoded.records.size)
            assertFix(decoded.records[0], 40.0150, -105.2705, 1655.0)
            assertFix(decoded.records[1], 40.0154, -105.2701, 1658.0)

            val session = decoded.sessions.single()
            assertEquals(Sport.RUNNING, session.sport)
            assertEquals(SubSport.TREADMILL, session.subSport)
            assertEquals(40.0150, CourseGps.semicirclesToDegrees(session.startPositionLat), 1e-5)
            assertEquals(-105.2705, CourseGps.semicirclesToDegrees(session.startPositionLong), 1e-5)
            assertEquals(40.0154, CourseGps.semicirclesToDegrees(session.endPositionLat), 1e-5)
            assertEquals(-105.2701, CourseGps.semicirclesToDegrees(session.endPositionLong), 1e-5)
            assertEquals(3.0f, decoded.records[1].distance, 0.05f)
        } finally {
            file.delete()
        }
    }

    @Test
    fun runsWithoutCourseFixesOmitGpsAndKeepFakeAltitude() {
        val start = 1_700_000_100_000L
        val points = listOf(
            WorkoutDataPoint(
                timestampMs = start,
                elapsedMs = 0L,
                speedKph = 10.0,
                inclinePercent = 1.0,
                heartRateBpm = 140.0,
                distanceKm = 0.0,
                elevationGainM = 0.0
            ),
            WorkoutDataPoint(
                timestampMs = start + 1000L,
                elapsedMs = 1000L,
                speedKph = 10.0,
                inclinePercent = 1.0,
                heartRateBpm = 141.0,
                distanceKm = 0.003,
                elevationGainM = 1.2
            )
        )
        val file = File.createTempFile("no-course-gps", ".fit")
        try {
            FitFileExporter(null).writeFitFile(
                file = file,
                workoutData = points,
                workoutName = "NoCourse",
                startTimeMs = start
            )
            val decoded = decode(file)
            assertNull(decoded.records[0].positionLat)
            assertNull(decoded.records[1].positionLong)
            assertEquals(1.2f, decoded.records[1].enhancedAltitude, 0.05f)
            assertNull(decoded.sessions.single().startPositionLat)
            assertEquals(SubSport.TREADMILL, decoded.sessions.single().subSport)
        } finally {
            file.delete()
        }
    }

    @Test
    fun trackFromFixesRebuildsADrawableRoute() {
        val start = 1_700_000_200_000L
        val points = listOf(
            coursePoint(start, 0L, 0.0, 40.0150, -105.2705, 1655.0, 0.0),
            coursePoint(start + 1000L, 1000L, 0.05, 40.0154, -105.2701, 1658.0, 50.0)
        )
        val track = CourseGps.trackFromFixes(points, "rebuild")
        assertTrue(track != null && !track.isEmpty)
        assertEquals("rebuild", track!!.name)
        assertEquals(40.0150, track.points.first().latitude, 0.0)
    }

    private fun assertFix(record: RecordMesg, lat: Double, lon: Double, elevationM: Double) {
        assertEquals(lat, CourseGps.semicirclesToDegrees(record.positionLat), 1e-5)
        assertEquals(lon, CourseGps.semicirclesToDegrees(record.positionLong), 1e-5)
        assertEquals(elevationM, record.enhancedAltitude.toDouble(), 0.2)
    }

    private fun coursePoint(
        timestampMs: Long,
        elapsedMs: Long,
        distanceKm: Double,
        lat: Double,
        lon: Double,
        elevationM: Double,
        courseDistanceM: Double
    ): WorkoutDataPoint {
        return WorkoutDataPoint(
            timestampMs = timestampMs,
            elapsedMs = elapsedMs,
            speedKph = 10.0,
            inclinePercent = 1.0,
            heartRateBpm = 140.0,
            distanceKm = distanceKm,
            elevationGainM = 0.0,
            courseLatitude = lat,
            courseLongitude = lon,
            courseElevationM = elevationM,
            courseDistanceM = courseDistanceM
        )
    }

    private fun decode(file: File): DecodedFit {
        val decode = Decode()
        val broadcaster = MesgBroadcaster(decode)
        val decoded = DecodedFit()
        broadcaster.addListener(RecordMesgListener { decoded.records.add(it) })
        broadcaster.addListener(SessionMesgListener { decoded.sessions.add(it) })
        FileInputStream(file).use { input ->
            assertTrue(decode.read(input, broadcaster, broadcaster))
        }
        return decoded
    }

    private class DecodedFit {
        val records = mutableListOf<RecordMesg>()
        val sessions = mutableListOf<SessionMesg>()
    }
}
