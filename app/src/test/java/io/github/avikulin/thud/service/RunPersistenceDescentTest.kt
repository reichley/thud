package io.github.avikulin.thud.service

import android.content.ContextWrapper
import io.github.avikulin.thud.data.model.WorkoutDataPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RunPersistenceDescentTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun crashRecoveryRoundTripsDescentOnRecorderAndDataPoints() {
        val dir = tempFolder.newFolder("profile")
        val manager = RunPersistenceManager(ContextWrapper(null), dir)
        val point = WorkoutDataPoint(
            timestampMs = 1_700_000_000_000L,
            elapsedMs = 1000L,
            speedKph = 10.0,
            inclinePercent = -3.0,
            heartRateBpm = 140.0,
            distanceKm = 0.05,
            elevationGainM = 0.0,
            elevationLossM = 1.5
        )
        val recorderState = RecorderState(
            workoutStartTimeMs = 1_700_000_000_000L,
            lastRecordTimeMs = 1_700_000_001_000L,
            workoutStartTreadmillSeconds = 0,
            lastTreadmillElapsedSeconds = 1,
            isRecording = true,
            calculatedDistanceKm = 0.05,
            calculatedElevationGainM = 0.0,
            calculatedElevationLossM = 1.5,
            calculatedCaloriesKcal = 2.0,
            dataPoints = listOf(point),
            pauseEvents = emptyList()
        )

        manager.persistRunState(recorderState, engineState = null, adjustmentControllerState = null, runType = PersistedRunType.FREE_RUN)
        val loaded = manager.loadPersistedRun()
        assertNotNull(loaded)
        assertEquals(1.5, loaded!!.recorderState.calculatedElevationLossM, 0.0)
        assertEquals(1.5, loaded.recorderState.dataPoints.single().elevationLossM, 0.0)
    }

    @Test
    fun pendingFitExportKeepsDescentOnDataPoints() {
        val store = PendingFitExportStore(tempFolder.newFolder("pending-profile"))
        val start = 1_700_000_200_000L
        val snapshot = RunSnapshot(
            workoutName = "Decline",
            startTimeMs = start,
            workoutData = listOf(
                WorkoutDataPoint(
                    timestampMs = start,
                    elapsedMs = 0L,
                    speedKph = 10.0,
                    inclinePercent = -2.0,
                    heartRateBpm = 130.0,
                    distanceKm = 0.0,
                    elevationGainM = 0.0,
                    elevationLossM = 0.0
                ),
                WorkoutDataPoint(
                    timestampMs = start + 1000L,
                    elapsedMs = 1000L,
                    speedKph = 10.0,
                    inclinePercent = -2.0,
                    heartRateBpm = 131.0,
                    distanceKm = 0.003,
                    elevationGainM = 0.0,
                    elevationLossM = 0.06
                )
            ),
            pauseEvents = emptyList(),
            executionSteps = null,
            originalSteps = null,
            userSettings = UserExportSettings(
                hrRest = 48,
                lthrBpm = 168,
                ftpWatts = 280,
                thresholdPaceKph = 12.5,
                fitManufacturer = 1,
                fitProductId = 4565,
                fitDeviceSerial = 123456789L,
                fitSoftwareVersion = 11
            )
        )
        store.save(snapshot)
        val loaded = store.load(start)
        assertNotNull(loaded)
        assertEquals(0.06, loaded!!.workoutData.last().elevationLossM, 0.0)
    }
}
