package io.github.avikulin.thud.util

import com.garmin.fit.Decode
import com.garmin.fit.LapMesg
import com.garmin.fit.LapMesgListener
import com.garmin.fit.MesgBroadcaster
import com.garmin.fit.SessionMesg
import com.garmin.fit.SessionMesgListener
import io.github.avikulin.thud.data.model.WorkoutDataPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileInputStream

class FitTotalAscentTest {

    @Test
    fun fractionalMeterRoundsInsteadOfTruncating() {
        assertEquals(1, FitFileExporter.totalAscentMeters(0.9))
        assertEquals(0, FitFileExporter.totalAscentMeters(0.4))
        assertEquals(2, FitFileExporter.totalAscentMeters(1.5))
        assertEquals(0, FitFileExporter.totalAscentMeters(-0.6))
        assertEquals(0, FitFileExporter.totalAscentMeters(Double.NaN))
    }

    @Test
    fun lapAndSessionKeepASubMeterClimb() {
        val start = 1_700_000_000_000L
        val points = listOf(
            point(start, 0L, 0.0),
            point(start + 1000L, 1000L, 0.9)
        )
        val file = File.createTempFile("ascent-fit", ".fit")
        try {
            FitFileExporter(null).writeFitFile(
                file = file,
                workoutData = points,
                workoutName = "Climb",
                startTimeMs = start
            )
            val decoded = decode(file)
            assertEquals(1, decoded.laps.single().totalAscent)
            assertEquals(1, decoded.sessions.single().totalAscent)
        } finally {
            file.delete()
        }
    }

    private fun point(timestampMs: Long, elapsedMs: Long, elevationGainM: Double): WorkoutDataPoint {
        return WorkoutDataPoint(
            timestampMs = timestampMs,
            elapsedMs = elapsedMs,
            speedKph = 8.0,
            inclinePercent = 1.0,
            heartRateBpm = 120.0,
            distanceKm = elapsedMs / 1000.0 * 8.0 / 3600.0,
            elevationGainM = elevationGainM
        )
    }

    private fun decode(file: File): Decoded {
        val decode = Decode()
        val broadcaster = MesgBroadcaster(decode)
        val decoded = Decoded()
        broadcaster.addListener(LapMesgListener { decoded.laps.add(it) })
        broadcaster.addListener(SessionMesgListener { decoded.sessions.add(it) })
        FileInputStream(file).use { input ->
            assertTrue(decode.read(input, broadcaster, broadcaster))
        }
        return decoded
    }

    private class Decoded {
        val laps = mutableListOf<LapMesg>()
        val sessions = mutableListOf<SessionMesg>()
    }
}
