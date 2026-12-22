package io.github.avikulin.thud.service.garmin

import io.github.avikulin.thud.domain.model.AutoAdjustMode
import io.github.avikulin.thud.domain.model.DurationType
import io.github.avikulin.thud.domain.model.EarlyEndCondition
import io.github.avikulin.thud.domain.model.StepType
import io.github.avikulin.thud.util.WorkoutDefaults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GarminWorkoutConverterTest {

    private val profile = GarminWorkoutConverter.Profile(
        thresholdPaceKph = 10.0,
        lthrBpm = 170,
        ftpWatts = 250,
        minSpeedKph = 2.0,
        maxSpeedKph = 20.0
    )

    @Test
    fun paceRangeMidpointConvertsMpsToKph() {
        // 3.0 m/s and 3.4 m/s → midpoint 3.2 m/s → 11.52 kph
        val json = runningWorkout(
            stepJson(
                stepType = "interval",
                endCondition = "time",
                endValue = 600,
                targetKey = "pace.zone",
                targetOne = 3.0,
                targetTwo = 3.4
            )
        )
        val converted = GarminWorkoutConverter.convert(json, profile)!!
        val run = converted.steps.single { it.type == StepType.RUN }
        assertEquals(11.52, run.paceTargetKph, 0.001)
        assertEquals(DurationType.TIME, run.durationType)
        assertEquals(600, run.durationSeconds)
        assertEquals(0.0, run.inclineTargetPercent, 0.0)
    }

    @Test
    fun missingPaceTargetUsesEditorDefaultPace() {
        val json = runningWorkout(
            stepJson(stepType = "warmup", endCondition = "time", endValue = 300),
            stepJson(stepType = "interval", endCondition = "time", endValue = 600),
            stepJson(stepType = "recovery", endCondition = "time", endValue = 120),
            stepJson(stepType = "cooldown", endCondition = "time", endValue = 300)
        )
        val converted = GarminWorkoutConverter.convert(json, profile)!!
        assertEquals(
            WorkoutDefaults.defaultPaceKph(StepType.WARMUP, 10.0),
            converted.steps[0].paceTargetKph,
            0.001
        )
        assertEquals(
            WorkoutDefaults.defaultPaceKph(StepType.RUN, 10.0),
            converted.steps[1].paceTargetKph,
            0.001
        )
        assertEquals(
            WorkoutDefaults.defaultPaceKph(StepType.RECOVER, 10.0),
            converted.steps[2].paceTargetKph,
            0.001
        )
        assertEquals(
            WorkoutDefaults.defaultPaceKph(StepType.COOLDOWN, 10.0),
            converted.steps[3].paceTargetKph,
            0.001
        )
    }

    @Test
    fun paceIsClampedToTreadmillLimits() {
        val json = runningWorkout(
            stepJson(
                stepType = "interval",
                endCondition = "time",
                endValue = 60,
                targetKey = "speed.zone",
                targetOne = 8.0,
                targetTwo = 8.0
            )
        )
        val converted = GarminWorkoutConverter.convert(json, profile)!!
        assertEquals(20.0, converted.steps.single().paceTargetKph, 0.0)
    }

    @Test
    fun timeDistanceAndLapButtonEndConditions() {
        val json = runningWorkout(
            stepJson(stepType = "warmup", endCondition = "lap.button"),
            stepJson(stepType = "interval", endCondition = "distance", endValue = 400),
            stepJson(stepType = "recovery", endCondition = "time", endValue = 90),
            stepJson(stepType = "cooldown", endCondition = "calories", endValue = 50)
        )
        val converted = GarminWorkoutConverter.convert(json, profile)!!

        val warmup = converted.steps[0]
        assertEquals(StepType.WARMUP, warmup.type)
        assertEquals(EarlyEndCondition.OPEN, warmup.earlyEndCondition)
        assertEquals(DurationType.TIME, warmup.durationType)
        assertEquals(300, warmup.durationSeconds)

        val interval = converted.steps[1]
        assertEquals(DurationType.DISTANCE, interval.durationType)
        assertEquals(400, interval.durationMeters)
        assertEquals(EarlyEndCondition.NONE, interval.earlyEndCondition)

        val recovery = converted.steps[2]
        assertEquals(DurationType.TIME, recovery.durationType)
        assertEquals(90, recovery.durationSeconds)

        val cooldown = converted.steps[3]
        assertEquals(EarlyEndCondition.OPEN, cooldown.earlyEndCondition)
        assertEquals(300, cooldown.durationSeconds)
    }

    @Test
    fun singleLevelRepeatBecomesRepeatBlock() {
        val json = runningWorkout(
            stepJson(stepType = "warmup", endCondition = "time", endValue = 300),
            repeatJson(
                iterations = 4,
                children = listOf(
                    stepJson(stepType = "interval", endCondition = "distance", endValue = 400),
                    stepJson(stepType = "recovery", endCondition = "time", endValue = 120)
                )
            ),
            stepJson(stepType = "cooldown", endCondition = "time", endValue = 300)
        )
        val converted = GarminWorkoutConverter.convert(json, profile)!!
        val repeat = converted.steps[1]
        assertEquals(StepType.REPEAT, repeat.type)
        assertEquals(4, repeat.repeatCount)
        assertEquals(repeat.id, converted.steps[2].parentRepeatStepId)
        assertEquals(repeat.id, converted.steps[3].parentRepeatStepId)
        assertEquals(StepType.RUN, converted.steps[2].type)
        assertEquals(StepType.RECOVER, converted.steps[3].type)
        assertNull(converted.steps[0].parentRepeatStepId)
        assertNull(converted.steps[4].parentRepeatStepId)
    }

    @Test
    fun skipLastRestStepUnrollsFinalIterationWithoutTrailingRest() {
        val json = runningWorkout(
            repeatJson(
                iterations = 3,
                skipLastRest = true,
                children = listOf(
                    stepJson(stepType = "interval", endCondition = "time", endValue = 180),
                    stepJson(stepType = "rest", endCondition = "time", endValue = 60)
                )
            )
        )
        val converted = GarminWorkoutConverter.convert(json, profile)!!
        val repeat = converted.steps[0]
        assertEquals(StepType.REPEAT, repeat.type)
        assertEquals(2, repeat.repeatCount)
        assertEquals(StepType.RUN, converted.steps[1].type)
        assertEquals(StepType.REST, converted.steps[2].type)
        // Last iteration: run only, no trailing rest
        assertEquals(StepType.RUN, converted.steps[3].type)
        assertNull(converted.steps[3].parentRepeatStepId)
        assertEquals(4, converted.steps.size)
    }

    @Test
    fun nestedRepeatsAreUnrolledIntoParentRepeatChildren() {
        val inner = repeatJson(
            iterations = 2,
            children = listOf(
                stepJson(stepType = "interval", endCondition = "distance", endValue = 200),
                stepJson(stepType = "recovery", endCondition = "time", endValue = 60)
            )
        )
        val json = runningWorkout(
            repeatJson(
                iterations = 3,
                children = listOf(
                    inner,
                    stepJson(stepType = "rest", endCondition = "time", endValue = 90)
                )
            )
        )
        val converted = GarminWorkoutConverter.convert(json, profile)!!
        val repeat = converted.steps[0]
        assertEquals(StepType.REPEAT, repeat.type)
        assertEquals(3, repeat.repeatCount)
        val children = converted.steps.drop(1)
        assertEquals(5, children.size)
        assertTrue(children.all { it.parentRepeatStepId == repeat.id })
        assertEquals(
            listOf(StepType.RUN, StepType.RECOVER, StepType.RUN, StepType.RECOVER, StepType.REST),
            children.map { it.type }
        )
        assertTrue(converted.steps.none { it.type == StepType.REPEAT && it.id != repeat.id })
    }

    @Test
    fun customHrRangeMapsToPercentOfLthr() {
        val json = runningWorkout(
            stepJson(
                stepType = "interval",
                endCondition = "time",
                endValue = 600,
                targetKey = "heart.rate.zone",
                targetOne = 136.0,
                targetTwo = 153.0
            )
        )
        val converted = GarminWorkoutConverter.convert(json, profile)!!
        val step = converted.steps.single()
        assertEquals(AutoAdjustMode.HR, step.autoAdjustMode)
        assertEquals(80.0, step.hrTargetMinPercent!!, 0.05)
        assertEquals(90.0, step.hrTargetMaxPercent!!, 0.05)
    }

    @Test
    fun hrZoneNumberMapsToProfileZonePercents() {
        val json = runningWorkout(
            stepJson(
                stepType = "interval",
                endCondition = "time",
                endValue = 600,
                targetKey = "heart.rate.zone",
                zoneNumber = 3
            )
        )
        val converted = GarminWorkoutConverter.convert(json, profile)!!
        val step = converted.steps.single()
        assertEquals(AutoAdjustMode.HR, step.autoAdjustMode)
        assertEquals(profile.hrZone3StartPercent, step.hrTargetMinPercent!!, 0.0)
        assertEquals(profile.hrZone4StartPercent, step.hrTargetMaxPercent!!, 0.0)
    }

    @Test
    fun customPowerRangeMapsToPercentOfFtp() {
        val json = runningWorkout(
            stepJson(
                stepType = "interval",
                endCondition = "time",
                endValue = 300,
                targetKey = "power.zone",
                targetOne = 200.0,
                targetTwo = 225.0
            )
        )
        val converted = GarminWorkoutConverter.convert(json, profile)!!
        val step = converted.steps.single()
        assertEquals(AutoAdjustMode.POWER, step.autoAdjustMode)
        assertEquals(80.0, step.powerTargetMinPercent!!, 0.05)
        assertEquals(90.0, step.powerTargetMaxPercent!!, 0.05)
    }

    @Test
    fun powerZoneNumberMapsToProfileZonePercents() {
        val json = runningWorkout(
            stepJson(
                stepType = "interval",
                endCondition = "time",
                endValue = 300,
                targetKey = "power.zone",
                zoneNumber = 4
            )
        )
        val converted = GarminWorkoutConverter.convert(json, profile)!!
        val step = converted.steps.single()
        assertEquals(AutoAdjustMode.POWER, step.autoAdjustMode)
        assertEquals(profile.powerZone4StartPercent, step.powerTargetMinPercent!!, 0.0)
        assertEquals(profile.powerZone5StartPercent, step.powerTargetMaxPercent!!, 0.0)
    }

    @Test
    fun primaryHrTargetWinsOverSecondaryPower() {
        val step = """
            {
              "type": "ExecutableStepDTO",
              "stepType": { "stepTypeKey": "interval" },
              "endCondition": { "conditionTypeKey": "time" },
              "endConditionValue": 300,
              "targetType": { "workoutTargetTypeKey": "heart.rate.zone" },
              "zoneNumber": 2,
              "secondaryTargetType": { "workoutTargetTypeKey": "power.zone" },
              "secondaryZoneNumber": 4
            }
        """.trimIndent()
        val converted = GarminWorkoutConverter.convert(runningWorkout(step), profile)!!
        val convertedStep = converted.steps.single()
        assertEquals(AutoAdjustMode.HR, convertedStep.autoAdjustMode)
        assertNotNull(convertedStep.hrTargetMinPercent)
        assertNull(convertedStep.powerTargetMinPercent)
    }

    @Test
    fun nonRunningWorkoutIsFilteredOut() {
        val json = """
            {
              "workoutId": 99,
              "workoutName": "Bike Intervals",
              "sportType": { "sportTypeKey": "cycling" },
              "workoutSegments": [{
                "sportType": { "sportTypeKey": "cycling" },
                "workoutSteps": [
                  ${stepJson(stepType = "interval", endCondition = "time", endValue = 300)}
                ]
              }]
            }
        """.trimIndent()
        assertNull(GarminWorkoutConverter.convert(json, profile))
    }

    @Test
    fun malformedAndMissingOptionalFieldsDoNotCrash() {
        assertNull(GarminWorkoutConverter.convert("", profile))
        assertNull(GarminWorkoutConverter.convert("{", profile))
        assertNull(GarminWorkoutConverter.convert("{}", profile))

        val json = """
            {
              "workoutName": "Loose Fields",
              "sportType": { "sportTypeKey": "running" },
              "workoutSegments": [{
                "workoutSteps": [
                  {
                    "type": "ExecutableStepDTO",
                    "stepType": { "stepTypeKey": "interval" }
                  },
                  {
                    "type": "RepeatGroupDTO",
                    "workoutSteps": []
                  }
                ]
              }]
            }
        """.trimIndent()
        val converted = GarminWorkoutConverter.convert(json, profile)
        assertNotNull(converted)
        assertEquals("Loose Fields", converted!!.workout.name)
        assertEquals(1, converted.steps.size)
        assertEquals(EarlyEndCondition.OPEN, converted.steps[0].earlyEndCondition)
        assertEquals(StepType.RUN, converted.steps[0].type)
    }

    @Test
    fun scheduledDateAndGarminIdArePreserved() {
        val json = runningWorkout(
            stepJson(stepType = "interval", endCondition = "time", endValue = 60)
        )
        val converted = GarminWorkoutConverter.convert(json, profile, scheduledDate = "2026-12-23")!!
        assertEquals(42L, converted.workout.garminWorkoutId)
        assertEquals("2026-12-23", converted.workout.garminScheduledDate)
        assertEquals("Test Run", converted.workout.name)
    }

    private fun runningWorkout(vararg steps: String): String {
        return """
            {
              "workoutId": 42,
              "workoutName": "Test Run",
              "sportType": { "sportTypeKey": "running" },
              "workoutSegments": [{
                "sportType": { "sportTypeKey": "running" },
                "workoutSteps": [
                  ${steps.joinToString(",\n")}
                ]
              }]
            }
        """.trimIndent()
    }

    private fun stepJson(
        stepType: String,
        endCondition: String,
        endValue: Number? = null,
        targetKey: String? = null,
        targetOne: Double? = null,
        targetTwo: Double? = null,
        zoneNumber: Int? = null
    ): String {
        val fields = mutableListOf(
            """"type": "ExecutableStepDTO"""",
            """"stepType": { "stepTypeKey": "$stepType" }""",
            """"endCondition": { "conditionTypeKey": "$endCondition" }"""
        )
        if (endValue != null) fields.add(""""endConditionValue": $endValue""")
        if (targetKey != null) fields.add(""""targetType": { "workoutTargetTypeKey": "$targetKey" }""")
        if (targetOne != null) fields.add(""""targetValueOne": $targetOne""")
        if (targetTwo != null) fields.add(""""targetValueTwo": $targetTwo""")
        if (zoneNumber != null) fields.add(""""zoneNumber": $zoneNumber""")
        return "{ ${fields.joinToString(", ")} }"
    }

    private fun repeatJson(
        iterations: Int,
        children: List<String>,
        skipLastRest: Boolean = false
    ): String {
        return """
            {
              "type": "RepeatGroupDTO",
              "stepType": { "stepTypeKey": "repeat" },
              "numberOfIterations": $iterations,
              "skipLastRestStep": $skipLastRest,
              "workoutSteps": [ ${children.joinToString(",")} ]
            }
        """.trimIndent()
    }
}
