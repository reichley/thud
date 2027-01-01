package io.github.avikulin.thud.util

import com.garmin.fit.Decode
import com.garmin.fit.LapMesg
import com.garmin.fit.LapMesgListener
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
            coursePoint(start + 1000L, 1000L, 0.003, 40.015027, -105.2705, 1655.2, 3.0)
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
            assertFix(decoded.records[1], 40.015027, -105.2705, 1655.2)

            val session = decoded.sessions.single()
            assertEquals(Sport.RUNNING, session.sport)
            assertEquals(SubSport.TREADMILL, session.subSport)
            assertEquals(40.0150, CourseGps.semicirclesToDegrees(session.startPositionLat), 1e-5)
            assertEquals(-105.2705, CourseGps.semicirclesToDegrees(session.startPositionLong), 1e-5)
            assertEquals(40.015027, CourseGps.semicirclesToDegrees(session.endPositionLat), 1e-5)
            assertEquals(-105.2705, CourseGps.semicirclesToDegrees(session.endPositionLong), 1e-5)
            assertEquals(3.0f, decoded.records[1].distance, 0.05f)
            assertEquals(40.0150, CourseGps.semicirclesToDegrees(decoded.laps.single().startPositionLat), 1e-5)
        } finally {
            file.delete()
        }
    }

    @Test
    fun omittingCourseGpsKeepsWorkoutMetricsAndDropsPositions() {
        val start = 1_700_000_050_000L
        val points = listOf(
            coursePoint(start, 0L, 0.0, 40.0150, -105.2705, 1655.0, 0.0)
                .copy(heartRateBpm = 142.0, inclinePercent = 2.5, powerWatts = 240.0, elevationGainM = 0.0),
            coursePoint(start + 1000L, 1000L, 0.003, 40.0154, -105.2701, 1658.0, 50.0)
                .copy(heartRateBpm = 144.0, inclinePercent = 2.5, powerWatts = 245.0, elevationGainM = 1.2)
        )
        val file = File.createTempFile("course-gps-omitted", ".fit")
        try {
            FitFileExporter(null).writeFitFile(
                file = file,
                workoutData = points,
                workoutName = "CourseGpsOmitted",
                startTimeMs = start,
                includeCourseGps = false
            )
            val decoded = decode(file)
            assertEquals(2, decoded.records.size)
            assertNull(decoded.records[0].positionLat)
            assertNull(decoded.records[0].positionLong)
            assertNull(decoded.records[1].positionLat)
            assertNull(decoded.records[1].positionLong)
            assertEquals(142, decoded.records[0].heartRate.toInt())
            assertEquals(144, decoded.records[1].heartRate.toInt())
            assertEquals(2.5f, decoded.records[1].grade, 0.05f)
            assertEquals(240, decoded.records[0].power.toInt())
            assertEquals(3.0f, decoded.records[1].distance, 0.05f)
            assertEquals(1.2f, decoded.records[1].enhancedAltitude, 0.05f)
            assertEquals(SubSport.TREADMILL, decoded.sessions.single().subSport)
            assertNull(decoded.sessions.single().startPositionLat)
            assertNull(decoded.sessions.single().endPositionLong)
            assertNull(decoded.laps.single().startPositionLat)
            assertNull(decoded.laps.single().endPositionLat)
            assertEquals(3.0f, decoded.sessions.single().totalDistance, 0.05f)
        } finally {
            file.delete()
        }
    }

    @Test
    fun stripFixesRemovesCoordinatesWithoutChangingPaceOrHeartRate() {
        val start = 1_700_000_060_000L
        val points = listOf(
            coursePoint(start, 0L, 0.0, 40.0150, -105.2705, 1655.0, 0.0)
        )
        val stripped = CourseGps.stripFixes(points)
        assertNull(stripped.single().courseLatitude)
        assertNull(stripped.single().courseLongitude)
        assertEquals(10.0, stripped.single().speedKph, 0.0)
        assertEquals(140.0, stripped.single().heartRateBpm, 0.0)
        assertEquals(1.0, stripped.single().inclinePercent, 0.0)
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
    fun dropInJumpKeepsFitValidAndDoesNotInsertConnectorFixes() {
        val start = 1_700_000_300_000L
        val points = listOf(
            coursePoint(start, 0L, 0.000, 40.0150, -105.2705, 1655.0, 0.0),
            coursePoint(start + 1000L, 1000L, 0.003, 40.015027, -105.2705, 1655.2, 3.0),
            coursePoint(start + 2000L, 2000L, 0.006, 40.0600, -105.2705, 1700.0, 5_000.0),
            coursePoint(start + 3000L, 3000L, 0.009, 40.060027, -105.2705, 1700.2, 5_003.0)
        )
        val file = File.createTempFile("course-gps-jump", ".fit")
        try {
            FitFileExporter(null).writeFitFile(
                file = file,
                workoutData = points,
                workoutName = "CourseJump",
                startTimeMs = start
            )
            val decoded = decode(file)
            assertEquals(4, decoded.records.size)
            assertEquals(SubSport.TREADMILL, decoded.sessions.single().subSport)
            assertTrue(decode(file).records.isNotEmpty())

            val positioned = decoded.records.mapIndexedNotNull { index, record ->
                val lat = record.positionLat ?: return@mapIndexedNotNull null
                val lon = record.positionLong ?: return@mapIndexedNotNull null
                Triple(
                    index,
                    CourseGps.semicirclesToDegrees(lat),
                    CourseGps.semicirclesToDegrees(lon)
                )
            }
            assertTrue("both run segments should keep GPS, got $positioned", positioned.size >= 3)

            for (i in 1 until decoded.records.size) {
                val prev = decoded.records[i - 1]
                val curr = decoded.records[i]
                val prevLat = prev.positionLat ?: continue
                val prevLon = prev.positionLong ?: continue
                val currLat = curr.positionLat ?: continue
                val currLon = curr.positionLong ?: continue
                val gap = CourseGeometry.haversineMeters(
                    CourseGps.semicirclesToDegrees(prevLat),
                    CourseGps.semicirclesToDegrees(prevLon),
                    CourseGps.semicirclesToDegrees(currLat),
                    CourseGps.semicirclesToDegrees(currLon)
                )
                assertTrue(
                    "adjacent FIT records must not carry GPS across the drop-in jump (gap=${"%.0f".format(gap)} m)",
                    gap < 50.0
                )
            }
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
        broadcaster.addListener(LapMesgListener { decoded.laps.add(it) })
        FileInputStream(file).use { input ->
            assertTrue(decode.read(input, broadcaster, broadcaster))
        }
        return decoded
    }

    private class DecodedFit {
        val records = mutableListOf<RecordMesg>()
        val sessions = mutableListOf<SessionMesg>()
        val laps = mutableListOf<LapMesg>()
    }
}
