package io.github.avikulin.thud.util

import com.garmin.fit.Decode
import com.garmin.fit.File as FitFile
import com.garmin.fit.Intensity
import com.garmin.fit.LapMesg
import com.garmin.fit.LapMesgListener
import com.garmin.fit.MesgBroadcaster
import com.garmin.fit.Sport
import com.garmin.fit.SubSport
import com.garmin.fit.TrainingFileMesg
import com.garmin.fit.TrainingFileMesgListener
import com.garmin.fit.WktStepDuration
import com.garmin.fit.WorkoutMesg
import com.garmin.fit.WorkoutMesgListener
import com.garmin.fit.WorkoutStepMesg
import com.garmin.fit.WorkoutStepMesgListener
import io.github.avikulin.thud.data.entity.WorkoutStep
import io.github.avikulin.thud.data.model.WorkoutDataPoint
import io.github.avikulin.thud.domain.model.DurationType
import io.github.avikulin.thud.domain.model.StepType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileInputStream

/**
 * Garmin Connect pairs an uploaded activity to a scheduled workout when the
 * activity FIT contains a training_file whose serial_number is the Connect
 * workoutId. Structured activities also need Workout / Workout Step messages
 * so lap wkt_step_index values resolve.
 */
class FitGarminWorkoutPairingExportTest {

    @Test
    fun garminWorkoutIdIsWrittenAsTrainingFileSerial() {
        val start = 1_700_000_000_000L
        val file = export(
            points = structuredPoints(start),
            start = start,
            workoutName = "Tempo Tuesday",
            originalSteps = simpleSteps(),
            garminWorkoutId = 700_783_642L
        )
        try {
            val decoded = decode(file)
            val trainingFile = decoded.trainingFiles.single()
            assertEquals(FitFile.WORKOUT, trainingFile.type)
            assertEquals(1, trainingFile.manufacturer)
            assertEquals(65534, trainingFile.product)
            assertEquals(700_783_642L, trainingFile.serialNumber)
        } finally {
            file.delete()
        }
    }

    @Test
    fun missingGarminWorkoutIdOmitsTrainingFile() {
        val start = 1_700_000_100_000L
        val file = export(
            points = structuredPoints(start),
            start = start,
            workoutName = "Local Intervals",
            originalSteps = simpleSteps()
        )
        try {
            assertTrue(decode(file).trainingFiles.isEmpty())
        } finally {
            file.delete()
        }
    }

    @Test
    fun workoutIdLargerThanFitSerialIsOmitted() {
        val start = 1_700_000_200_000L
        val file = export(
            points = structuredPoints(start),
            start = start,
            workoutName = "Huge Id",
            originalSteps = simpleSteps(),
            garminWorkoutId = 5_000_000_000L
        )
        try {
            assertTrue(decode(file).trainingFiles.isEmpty())
        } finally {
            file.delete()
        }
    }

    @Test
    fun structuredWorkoutWritesNameAndSteps() {
        val start = 1_700_000_300_000L
        val file = export(
            points = structuredPoints(start),
            start = start,
            workoutName = "Tempo Tuesday",
            originalSteps = simpleSteps(),
            garminWorkoutId = 42L
        )
        try {
            val decoded = decode(file)
            val workout = decoded.workouts.single()
            assertEquals("Tempo Tuesday", workout.wktName)
            assertEquals(Sport.RUNNING, workout.sport)
            assertEquals(SubSport.TREADMILL, workout.subSport)
            assertEquals(2, workout.numValidSteps)

            assertEquals(2, decoded.workoutSteps.size)
            val warmup = decoded.workoutSteps[0]
            assertEquals(0, warmup.messageIndex)
            assertEquals(WktStepDuration.TIME, warmup.durationType)
            assertEquals(300_000L, warmup.durationValue)
            assertEquals(Intensity.WARMUP, warmup.intensity)

            val run = decoded.workoutSteps[1]
            assertEquals(1, run.messageIndex)
            assertEquals(WktStepDuration.TIME, run.durationType)
            assertEquals(600_000L, run.durationValue)
            assertEquals(Intensity.ACTIVE, run.intensity)
        } finally {
            file.delete()
        }
    }

    @Test
    fun repeatBlockWritesChildrenThenRepeatStep() {
        val start = 1_700_000_400_000L
        val steps = repeatWorkoutSteps()
        val points = listOf(
            point(start, 0, 0),
            point(start + 1000, 1000, 1),
            point(start + 2000, 2000, 2),
            point(start + 3000, 3000, 3),
            point(start + 4000, 4000, 4),
            point(start + 5000, 5000, 5)
        )
        val file = export(
            points = points,
            start = start,
            workoutName = "Cruise Intervals",
            originalSteps = steps
        )
        try {
            val decoded = decode(file)
            assertEquals(5, decoded.workouts.single().numValidSteps)
            assertEquals(
                listOf(
                    WktStepDuration.TIME,
                    WktStepDuration.TIME,
                    WktStepDuration.TIME,
                    WktStepDuration.REPEAT_UNTIL_STEPS_CMPLT,
                    WktStepDuration.TIME
                ),
                decoded.workoutSteps.map { it.durationType }
            )
            val repeat = decoded.workoutSteps[3]
            assertEquals(1L, repeat.durationStep)
            assertEquals(2L, repeat.repeatSteps)

            assertEquals(listOf(0, 1, 2, 1, 2, 4), decoded.laps.map { it.wktStepIndex })
        } finally {
            file.delete()
        }
    }

    @Test
    fun freeRunOmitsWorkoutMessages() {
        val start = 1_700_000_500_000L
        val file = export(
            points = listOf(point(start, 0, -1), point(start + 1000, 1000, -1)),
            start = start,
            workoutName = "Free Run"
        )
        try {
            val decoded = decode(file)
            assertTrue(decoded.workouts.isEmpty())
            assertTrue(decoded.workoutSteps.isEmpty())
            assertTrue(decoded.trainingFiles.isEmpty())
        } finally {
            file.delete()
        }
    }

    private fun export(
        points: List<WorkoutDataPoint>,
        start: Long,
        workoutName: String,
        originalSteps: List<WorkoutStep>? = null,
        garminWorkoutId: Long? = null
    ): File {
        val file = File.createTempFile("garmin-pair", ".fit")
        FitFileExporter(null).writeFitFile(
            file = file,
            workoutData = points,
            workoutName = workoutName,
            startTimeMs = start,
            originalSteps = originalSteps,
            garminWorkoutId = garminWorkoutId
        )
        return file
    }

    private fun simpleSteps(): List<WorkoutStep> = listOf(
        step(id = 1, order = 0, type = StepType.WARMUP, seconds = 300),
        step(id = 2, order = 1, type = StepType.RUN, seconds = 600)
    )

    private fun repeatWorkoutSteps(): List<WorkoutStep> = listOf(
        step(id = 1, order = 0, type = StepType.WARMUP, seconds = 60),
        step(id = 10, order = 1, type = StepType.REPEAT, seconds = null, repeatCount = 2),
        step(id = 11, order = 2, type = StepType.RUN, seconds = 60, parentRepeatStepId = 10),
        step(id = 12, order = 3, type = StepType.RECOVER, seconds = 30, parentRepeatStepId = 10),
        step(id = 20, order = 4, type = StepType.COOLDOWN, seconds = 60)
    )

    private fun structuredPoints(start: Long): List<WorkoutDataPoint> = listOf(
        point(start, 0, 0),
        point(start + 1000, 1000, 0),
        point(start + 2000, 2000, 1),
        point(start + 3000, 3000, 1)
    )

    private fun step(
        id: Long,
        order: Int,
        type: StepType,
        seconds: Int?,
        repeatCount: Int? = null,
        parentRepeatStepId: Long? = null
    ): WorkoutStep = WorkoutStep(
        id = id,
        workoutId = 1,
        orderIndex = order,
        type = type,
        durationType = DurationType.TIME,
        durationSeconds = seconds,
        paceTargetKph = 10.0,
        inclineTargetPercent = 0.0,
        repeatCount = repeatCount,
        parentRepeatStepId = parentRepeatStepId
    )

    private fun point(timestampMs: Long, elapsedMs: Long, stepIndex: Int): WorkoutDataPoint {
        return WorkoutDataPoint(
            timestampMs = timestampMs,
            elapsedMs = elapsedMs,
            speedKph = 10.0,
            inclinePercent = 0.0,
            heartRateBpm = 140.0,
            distanceKm = elapsedMs / 1000.0 * 10.0 / 3600.0,
            elevationGainM = 0.0,
            stepIndex = stepIndex
        )
    }

    private data class Decoded(
        val trainingFiles: List<TrainingFileMesg>,
        val workouts: List<WorkoutMesg>,
        val workoutSteps: List<WorkoutStepMesg>,
        val laps: List<LapMesg>
    )

    private fun decode(file: File): Decoded {
        val trainingFiles = mutableListOf<TrainingFileMesg>()
        val workouts = mutableListOf<WorkoutMesg>()
        val workoutSteps = mutableListOf<WorkoutStepMesg>()
        val laps = mutableListOf<LapMesg>()
        FileInputStream(file).use { input ->
            val broadcaster = MesgBroadcaster(Decode())
            broadcaster.addListener(TrainingFileMesgListener { trainingFiles.add(it) })
            broadcaster.addListener(WorkoutMesgListener { workouts.add(it) })
            broadcaster.addListener(WorkoutStepMesgListener { workoutSteps.add(it) })
            broadcaster.addListener(LapMesgListener { laps.add(it) })
            broadcaster.run(input)
        }
        return Decoded(trainingFiles, workouts, workoutSteps, laps)
    }
}
