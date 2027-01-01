package io.github.avikulin.thud.service

import io.github.avikulin.thud.data.entity.WorkoutStep
import io.github.avikulin.thud.data.model.WorkoutDataPoint
import io.github.avikulin.thud.domain.engine.ExecutionStep
import io.github.avikulin.thud.domain.model.AdjustmentType
import io.github.avikulin.thud.domain.model.AutoAdjustMode
import io.github.avikulin.thud.domain.model.DurationType
import io.github.avikulin.thud.domain.model.EarlyEndCondition
import io.github.avikulin.thud.domain.model.StepType
import io.github.avikulin.thud.util.CourseGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PendingFitExportStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun saveThenLoadRoundTripsExportSnapshotIncludingStrydAndSteps() {
        val store = PendingFitExportStore(tempFolder.newFolder("profile"))
        val snapshot = sampleSnapshot(startTimeMs = 1_700_000_000_000L)

        assertTrue(store.save(snapshot))

        val loaded = store.load(snapshot.startTimeMs)
        assertNotNull(loaded)
        assertEquals(snapshot.workoutName, loaded!!.workoutName)
        assertEquals(snapshot.startTimeMs, loaded.startTimeMs)
        assertEquals(snapshot.workoutData.size, loaded.workoutData.size)
        assertEquals(11.2, loaded.workoutData[0].strydSpeedKph, 0.0)
        assertEquals(10.8, loaded.workoutData[0].rawTreadmillSpeedKph, 0.0)
        assertEquals(1.5, loaded.workoutData[0].rawTreadmillInclinePercent, 0.0)
        assertEquals(snapshot.pauseEvents, loaded.pauseEvents)
        assertEquals(snapshot.executionSteps, loaded.executionSteps)
        assertEquals(snapshot.originalSteps, loaded.originalSteps)
        assertEquals(snapshot.garminWorkoutId, loaded.garminWorkoutId)
        assertEquals(snapshot.userSettings, loaded.userSettings)
        assertEquals(snapshot.hrSensors, loaded.hrSensors)
        assertEquals(snapshot.rrIntervalsBySensor, loaded.rrIntervalsBySensor)
        assertEquals(snapshot.activeDfaSensorMac, loaded.activeDfaSensorMac)
        assertEquals(snapshot.tymewearId, loaded.tymewearId)
        assertEquals(snapshot.courseName, loaded.courseName)
        assertEquals(snapshot.courseTopoEnabled, loaded.courseTopoEnabled)
        assertEquals(snapshot.courseTrack?.points?.size, loaded.courseTrack?.points?.size)
        assertEquals(snapshot.courseTrack?.totalDistanceM, loaded.courseTrack?.totalDistanceM)
        assertEquals(snapshot.includeCourseGps, loaded.includeCourseGps)
    }

    @Test
    fun pendingSnapshotKeepsTheCourseGpsChoiceAcrossReload() {
        val store = PendingFitExportStore(tempFolder.newFolder("profile"))
        val undecided = sampleSnapshot(startTimeMs = 55L)
        assertTrue(store.save(undecided))
        assertEquals(null, store.load(55L)!!.includeCourseGps)

        val decided = undecided.copy(includeCourseGps = false)
        assertTrue(store.save(decided))
        assertEquals(false, store.load(55L)!!.includeCourseGps)
        assertTrue(store.hasPending())
    }

    @Test
    fun failedExportMustNotClearPendingSnapshot() {
        val store = PendingFitExportStore(tempFolder.newFolder("profile"))
        val snapshot = sampleSnapshot(startTimeMs = 42L)
        assertTrue(store.save(snapshot))

        val lifecycle = FitExportLifecycle(store)
        val decision = lifecycle.onAttemptResult(
            startTimeMs = snapshot.startTimeMs,
            success = false,
            attempt = FitExportLifecycle.MAX_ATTEMPTS
        )

        assertEquals(FitExportDecision.KEEP_AND_NOTIFY, decision)
        assertTrue(store.hasPending())
        assertNotNull(store.load(snapshot.startTimeMs))
    }

    @Test
    fun successfulExportClearsOnlyThatPendingSnapshot() {
        val store = PendingFitExportStore(tempFolder.newFolder("profile"))
        val first = sampleSnapshot(startTimeMs = 100L, workoutName = "First")
        val second = sampleSnapshot(startTimeMs = 200L, workoutName = "Second")
        assertTrue(store.save(first))
        assertTrue(store.save(second))

        val lifecycle = FitExportLifecycle(store)
        val decision = lifecycle.onAttemptResult(startTimeMs = 100L, success = true, attempt = 1)

        assertEquals(FitExportDecision.CLEARED, decision)
        assertNull(store.load(100L))
        assertNotNull(store.load(200L))
        assertTrue(store.hasPending())
    }

    @Test
    fun retryKeepsPendingUntilAttemptsAreExhausted() {
        val store = PendingFitExportStore(tempFolder.newFolder("profile"))
        val snapshot = sampleSnapshot(startTimeMs = 7L)
        assertTrue(store.save(snapshot))
        val lifecycle = FitExportLifecycle(store)

        assertEquals(
            FitExportDecision.RETRY,
            lifecycle.onAttemptResult(snapshot.startTimeMs, success = false, attempt = 1)
        )
        assertEquals(
            FitExportDecision.RETRY,
            lifecycle.onAttemptResult(snapshot.startTimeMs, success = false, attempt = 2)
        )
        assertTrue(store.hasPending())
        assertEquals(
            FitExportDecision.KEEP_AND_NOTIFY,
            lifecycle.onAttemptResult(
                snapshot.startTimeMs,
                success = false,
                attempt = FitExportLifecycle.MAX_ATTEMPTS
            )
        )
        assertNotNull(store.load(snapshot.startTimeMs))
    }

    @Test
    fun listPendingReturnsOldestFirst() {
        val store = PendingFitExportStore(tempFolder.newFolder("profile"))
        store.save(sampleSnapshot(startTimeMs = 300L, workoutName = "Later"))
        store.save(sampleSnapshot(startTimeMs = 100L, workoutName = "Earlier"))

        val pending = store.listPending()
        assertEquals(listOf(100L, 300L), pending.map { it.startTimeMs })
        assertEquals(listOf("Earlier", "Later"), pending.map { it.workoutName })
    }

    @Test
    fun missingOrCorruptFileIsNotTreatedAsASavedRun() {
        val dir = tempFolder.newFolder("profile")
        val store = PendingFitExportStore(dir)
        assertFalse(store.hasPending())
        assertNull(store.load(1L))

        dir.resolve("pending_fit_exports").mkdirs()
        dir.resolve("pending_fit_exports/1.json").writeText("{not-json")
        assertNull(store.load(1L))
    }

    private fun sampleSnapshot(
        startTimeMs: Long,
        workoutName: String = "Tempo"
    ): RunSnapshot {
        val point = WorkoutDataPoint(
            timestampMs = startTimeMs,
            elapsedMs = 0L,
            speedKph = 11.0,
            inclinePercent = 1.0,
            heartRateBpm = 140.0,
            distanceKm = 0.0,
            elevationGainM = 0.0,
            caloriesKcal = 1.0,
            powerWatts = 220.0,
            rawPowerWatts = 210.0,
            inclinePowerWatts = 10.0,
            cadenceSpm = 170,
            strydSpeedKph = 11.2,
            rawTreadmillSpeedKph = 10.8,
            rawTreadmillInclinePercent = 1.5,
            stepIndex = 0,
            stepName = "Run",
            allHrSensors = mapOf(0 to 140),
            primaryHrIndex = 0,
            dfaAlpha1BySensor = mapOf(0 to 0.82),
            tymeTimestampTicks = 9L,
            tymeBreathRateBrpm = 28.0,
            tymeTidalVolume = 1200,
            tymeMinuteVolume = 40.0,
            tymeDeviceName = "Tyme",
            courseLatitude = 40.1,
            courseLongitude = -105.2,
            courseElevationM = 1600.0,
            courseDistanceM = 12.0
        )
        val execution = ExecutionStep(
            stepId = 9L,
            type = StepType.RUN,
            durationType = DurationType.TIME,
            durationSeconds = 600,
            durationMeters = null,
            paceTargetKph = 11.0,
            paceEndTargetKph = 12.0,
            inclineTargetPercent = 1.0,
            autoAdjustMode = AutoAdjustMode.HR,
            adjustmentType = AdjustmentType.SPEED,
            hrTargetMinPercent = 80.0,
            hrTargetMaxPercent = 90.0,
            earlyEndCondition = EarlyEndCondition.NONE,
            repeatIteration = null,
            repeatTotal = null,
            displayName = "Run",
            stepIdentityKey = "s0"
        )
        val original = WorkoutStep(
            id = 9L,
            workoutId = 3L,
            orderIndex = 0,
            type = StepType.RUN,
            durationType = DurationType.TIME,
            durationSeconds = 600,
            paceTargetKph = 11.0,
            paceEndTargetKph = 12.0,
            inclineTargetPercent = 1.0,
            autoAdjustMode = AutoAdjustMode.HR,
            adjustmentType = AdjustmentType.SPEED,
            hrTargetMinPercent = 80.0,
            hrTargetMaxPercent = 90.0
        )
        return RunSnapshot(
            workoutName = workoutName,
            startTimeMs = startTimeMs,
            workoutData = listOf(point),
            pauseEvents = listOf(PauseEvent(startTimeMs + 10_000L, true)),
            executionSteps = listOf(execution),
            originalSteps = listOf(original),
            garminWorkoutId = 55L,
            userSettings = UserExportSettings(
                hrRest = 48,
                lthrBpm = 168,
                ftpWatts = 280,
                thresholdPaceKph = 12.5,
                fitManufacturer = 1,
                fitProductId = 4565,
                fitDeviceSerial = 123456789L,
                fitSoftwareVersion = 11
            ),
            hrSensors = listOf("AA:BB" to "Chest"),
            rrIntervalsBySensor = mapOf("AA:BB" to listOf(startTimeMs to 800f)),
            activeDfaSensorMac = "AA:BB",
            tymewearId = "Tyme",
            courseTrack = CourseGeometry.CourseTrack(
                name = "Loop",
                points = listOf(
                    CourseGeometry.TrackPoint(40.1, -105.2, 0.0, 1600.0, 1600.0),
                    CourseGeometry.TrackPoint(40.2, -105.3, 100.0, 1610.0, 1608.0)
                ),
                totalDistanceM = 100.0,
                elevationGainM = 8.0
            ),
            courseName = "Loop",
            courseTopoEnabled = false
        )
    }
}
