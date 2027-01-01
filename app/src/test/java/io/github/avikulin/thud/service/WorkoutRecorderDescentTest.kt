package io.github.avikulin.thud.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutRecorderDescentTest {

    @Test
    fun negativeInclineAccumulatesDescentAndLeavesClimbUnchanged() {
        val recorder = WorkoutRecorder()
        recorder.startRecording()
        recorder.recordDataPoint(
            adjustedSpeedKph = 10.0,
            rawSpeedKph = 10.0,
            inclinePercent = -3.0,
            heartRateBpm = 140.0
        )
        Thread.sleep(1000)
        recorder.recordDataPoint(
            adjustedSpeedKph = 10.0,
            rawSpeedKph = 10.0,
            inclinePercent = -3.0,
            heartRateBpm = 141.0
        )

        val last = recorder.getWorkoutData().last()
        assertEquals(0.0, recorder.calculatedElevationGainM, 0.0)
        assertEquals(0.0, last.elevationGainM, 0.0)
        assertTrue("descent should accumulate on decline, got ${recorder.calculatedElevationLossM}", recorder.calculatedElevationLossM > 0.05)
        assertEquals(recorder.calculatedElevationLossM, last.elevationLossM, 0.0)
        // 10 kph for ~1 s is about 2.8 m; at -3% that is about 0.08 m of descent.
        val expectedLossM = last.distanceKm * 1000.0 * 0.03
        assertEquals(expectedLossM, last.elevationLossM, 0.02)
    }

    @Test
    fun positiveInclineStillAccumulatesClimbOnly() {
        val recorder = WorkoutRecorder()
        recorder.startRecording()
        recorder.recordDataPoint(
            adjustedSpeedKph = 10.0,
            rawSpeedKph = 10.0,
            inclinePercent = 4.0,
            heartRateBpm = 140.0
        )
        Thread.sleep(1000)
        recorder.recordDataPoint(
            adjustedSpeedKph = 10.0,
            rawSpeedKph = 10.0,
            inclinePercent = 4.0,
            heartRateBpm = 141.0
        )

        val last = recorder.getWorkoutData().last()
        assertTrue(recorder.calculatedElevationGainM > 0.05)
        assertEquals(0.0, recorder.calculatedElevationLossM, 0.0)
        assertEquals(0.0, last.elevationLossM, 0.0)
        val expectedGainM = last.distanceKm * 1000.0 * 0.04
        assertEquals(expectedGainM, last.elevationGainM, 0.02)
    }

    @Test
    fun restoreKeepsAccumulatedDescent() {
        val recorder = WorkoutRecorder()
        recorder.startRecording()
        recorder.recordDataPoint(
            adjustedSpeedKph = 9.0,
            rawSpeedKph = 9.0,
            inclinePercent = -2.0,
            heartRateBpm = 130.0
        )
        Thread.sleep(1000)
        recorder.recordDataPoint(
            adjustedSpeedKph = 9.0,
            rawSpeedKph = 9.0,
            inclinePercent = -2.0,
            heartRateBpm = 131.0
        )
        val saved = recorder.exportState()
        assertTrue(saved.calculatedElevationLossM > 0.0)

        val restored = WorkoutRecorder()
        restored.restoreFromState(saved)
        assertEquals(saved.calculatedElevationLossM, restored.calculatedElevationLossM, 0.0)
        assertEquals(saved.dataPoints.last().elevationLossM, restored.getWorkoutData().last().elevationLossM, 0.0)
    }
}
