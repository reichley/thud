package io.github.avikulin.thud.util

import com.garmin.fit.Decode
import com.garmin.fit.LapMesg
import com.garmin.fit.LapMesgListener
import com.garmin.fit.MesgBroadcaster
import com.garmin.fit.RecordMesg
import com.garmin.fit.RecordMesgListener
import com.garmin.fit.SessionMesg
import com.garmin.fit.SessionMesgListener
import io.github.avikulin.thud.data.model.WorkoutDataPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileInputStream

class FitTotalDescentTest {

    @Test
    fun fractionalMeterRoundsInsteadOfTruncating() {
        assertEquals(1, FitFileExporter.totalDescentMeters(0.9))
        assertEquals(0, FitFileExporter.totalDescentMeters(0.4))
        assertEquals(2, FitFileExporter.totalDescentMeters(1.5))
        assertEquals(0, FitFileExporter.totalDescentMeters(-0.6))
        assertEquals(0, FitFileExporter.totalDescentMeters(Double.NaN))
    }

    @Test
    fun lapAndSessionWriteStandardTotalDescentAndAltitudeDrops() {
        val start = 1_700_000_000_000L
        val points = listOf(
            point(start, 0L, gainM = 0.0, lossM = 0.0, incline = -3.0),
            point(start + 1000L, 1000L, gainM = 0.0, lossM = 0.9, incline = -3.0),
            point(start + 2000L, 2000L, gainM = 1.2, lossM = 0.9, incline = 2.0)
        )
        val file = File.createTempFile("descent-fit", ".fit")
        try {
            FitFileExporter(null).writeFitFile(
                file = file,
                workoutData = points,
                workoutName = "Decline",
                startTimeMs = start
            )
            val decoded = decode(file)
            assertEquals(1, decoded.laps.single().totalDescent)
            assertEquals(1, decoded.sessions.single().totalDescent)
            assertEquals(1, decoded.laps.single().totalAscent)
            assertEquals(1, decoded.sessions.single().totalAscent)

            // Garmin standard FIT fields: session total_descent=23, lap total_descent=22.
            assertEquals(23, SessionMesg.TotalDescentFieldNum)
            assertEquals(22, LapMesg.TotalDescentFieldNum)
            assertNotNull(decoded.sessions.single().getField(SessionMesg.TotalDescentFieldNum))
            assertNotNull(decoded.laps.single().getField(LapMesg.TotalDescentFieldNum))

            // FIT altitude scale is 5, so values quantize to 0.2 m.
            assertEquals(0.0f, decoded.records[0].enhancedAltitude, 0.2f)
            assertEquals(-0.9f, decoded.records[1].enhancedAltitude, 0.2f)
            assertEquals(0.3f, decoded.records[2].enhancedAltitude, 0.2f)
            assertEquals(-0.9f, decoded.records[1].altitude, 0.2f)
        } finally {
            file.delete()
        }
    }

    @Test
    fun structuredLapsKeepPerLapDescent() {
        val start = 1_700_000_100_000L
        val points = listOf(
            point(start, 0L, gainM = 0.0, lossM = 0.0, incline = -2.0, stepIndex = 0),
            point(start + 1000L, 1000L, gainM = 0.0, lossM = 2.0, incline = -2.0, stepIndex = 0),
            point(start + 2000L, 2000L, gainM = 0.0, lossM = 2.0, incline = -4.0, stepIndex = 1),
            point(start + 3000L, 3000L, gainM = 0.0, lossM = 6.0, incline = -4.0, stepIndex = 1)
        )
        val file = File.createTempFile("descent-laps", ".fit")
        try {
            FitFileExporter(null).writeFitFile(
                file = file,
                workoutData = points,
                workoutName = "DeclineLaps",
                startTimeMs = start
            )
            val decoded = decode(file)
            assertEquals(2, decoded.laps.size)
            assertEquals(2, decoded.laps[0].totalDescent)
            assertEquals(4, decoded.laps[1].totalDescent)
            assertEquals(6, decoded.sessions.single().totalDescent)
        } finally {
            file.delete()
        }
    }

    @Test
    fun strydSpeedRecalcAlsoAccumulatesDescent() {
        val start = 1_700_000_200_000L
        val points = listOf(
            point(start, 0L, gainM = 0.0, lossM = 0.0, incline = -5.0, speedKph = 8.0, strydKph = 10.0),
            point(start + 3600_000L, 3600_000L, gainM = 0.0, lossM = 0.0, incline = -5.0, speedKph = 8.0, strydKph = 10.0)
        )
        val recalculated = FitFileExporter(null).recalculateWithStrydSpeed(points)
        assertEquals(10.0, recalculated.last().distanceKm, 0.001)
        assertEquals(0.0, recalculated.last().elevationGainM, 0.0)
        assertEquals(500.0, recalculated.last().elevationLossM, 0.001)
    }

    private fun point(
        timestampMs: Long,
        elapsedMs: Long,
        gainM: Double,
        lossM: Double,
        incline: Double,
        stepIndex: Int = -1,
        speedKph: Double = 8.0,
        strydKph: Double = 0.0
    ): WorkoutDataPoint {
        return WorkoutDataPoint(
            timestampMs = timestampMs,
            elapsedMs = elapsedMs,
            speedKph = speedKph,
            inclinePercent = incline,
            heartRateBpm = 120.0,
            distanceKm = elapsedMs / 1000.0 * speedKph / 3600.0,
            elevationGainM = gainM,
            elevationLossM = lossM,
            strydSpeedKph = strydKph,
            stepIndex = stepIndex
        )
    }

    private fun decode(file: File): Decoded {
        val decode = Decode()
        val broadcaster = MesgBroadcaster(decode)
        val decoded = Decoded()
        broadcaster.addListener(LapMesgListener { decoded.laps.add(it) })
        broadcaster.addListener(SessionMesgListener { decoded.sessions.add(it) })
        broadcaster.addListener(RecordMesgListener { decoded.records.add(it) })
        FileInputStream(file).use { input ->
            assertTrue(decode.read(input, broadcaster, broadcaster))
        }
        return decoded
    }

    private class Decoded {
        val laps = mutableListOf<LapMesg>()
        val sessions = mutableListOf<SessionMesg>()
        val records = mutableListOf<RecordMesg>()
    }
}
