package io.github.avikulin.thud.service.garmin

import io.github.avikulin.thud.domain.model.AutoAdjustMode
import io.github.avikulin.thud.domain.model.DurationType
import io.github.avikulin.thud.domain.model.EarlyEndCondition
import io.github.avikulin.thud.domain.model.StepType
import io.github.avikulin.thud.util.HrRecoveryPace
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

    /**
     * Morning interval workout: HR-only recoveries were imported as REST at 0.0 kph,
     * so the belt crawled. They should get the same easy pace as the HR warm-up.
     * This assertion fails on current main.
     */
    @Test
    fun hrOnlyRestsInIntervalWorkoutUseWarmupEasyPace() {
        val morningProfile = profile.copy(thresholdPaceKph = THRESHOLD_FOR_EASY_PACE)
        val json = morningIntervalWorkout()
        val converted = GarminWorkoutConverter.convert(json, morningProfile)!!
        val easy = WorkoutDefaults.defaultPaceKph(StepType.WARMUP, morningProfile.thresholdPaceKph)

        val warmup = converted.steps.first { it.type == StepType.WARMUP }
        val cooldown = converted.steps.first { it.type == StepType.COOLDOWN }
        assertEquals(13 * 60, warmup.durationSeconds)
        assertEquals(15 * 60, cooldown.durationSeconds)
        assertEquals(AutoAdjustMode.HR, warmup.autoAdjustMode)
        assertEquals(easy, warmup.paceTargetKph, 0.001)
        assertEquals(easy, cooldown.paceTargetKph, 0.001)

        val runs = converted.steps.filter { it.type == StepType.RUN }
        assertEquals(listOf(120, 180, 240, 180, 120), runs.map { it.durationSeconds })
        runs.forEach { assertEquals(INTERVAL_PACE_KPH, it.paceTargetKph, 0.001) }

        val rests = converted.steps.filter { it.type == StepType.REST }
        assertEquals(listOf(60, 90, 120, 90, 120), rests.map { it.durationSeconds })
        rests.forEach { rest ->
            assertEquals(AutoAdjustMode.HR, rest.autoAdjustMode)
            assertEquals(79.0, rest.hrTargetMinPercent!!, 0.05)
            assertEquals(86.2, rest.hrTargetMaxPercent!!, 0.05)
            assertEquals(
                "HR-only rest should use the warm-up easy pace, not 0.0",
                easy,
                rest.paceTargetKph,
                0.001
            )
            assertTrue(rest.paceTargetKph <= easy + 0.001)
            assertTrue(rest.paceTargetKph <= INTERVAL_PACE_KPH + 0.001)
        }
    }

    @Test
    fun hrOnlyRecoveryWithoutPaceUsesWarmupEasyPace() {
        val json = runningWorkout(
            hrStep("warmup", 300),
            paceStep("interval", 120, INTERVAL_MPS),
            hrStep("recovery", 90),
            hrStep("cooldown", 300)
        )
        val converted = GarminWorkoutConverter.convert(json, profile)!!
        val easy = WorkoutDefaults.defaultPaceKph(StepType.WARMUP, profile.thresholdPaceKph)
        val recovery = converted.steps.single { it.type == StepType.RECOVER }
        assertEquals(AutoAdjustMode.HR, recovery.autoAdjustMode)
        assertEquals(easy, recovery.paceTargetKph, 0.001)
        assertTrue(recovery.paceTargetKph <= easy + 0.001)
    }

    @Test
    fun restWithExplicitPaceKeepsThatPace() {
        val json = runningWorkout(
            hrStep("warmup", 300),
            paceStep("interval", 120, INTERVAL_MPS),
            stepJson(
                stepType = "rest",
                endCondition = "time",
                endValue = 60,
                targetKey = "pace.zone",
                targetOne = 1.8,
                targetTwo = 1.8
            ),
            hrStep("cooldown", 300)
        )
        val converted = GarminWorkoutConverter.convert(json, profile)!!
        val rest = converted.steps.single { it.type == StepType.REST }
        assertEquals(1.8 * 3.6, rest.paceTargetKph, 0.001)
    }

    @Test
    fun restWithNoTargetAndNoPaceStaysAtZero() {
        val json = runningWorkout(
            stepJson(stepType = "warmup", endCondition = "time", endValue = 300),
            stepJson(stepType = "interval", endCondition = "time", endValue = 120),
            stepJson(stepType = "rest", endCondition = "time", endValue = 60),
            stepJson(stepType = "cooldown", endCondition = "time", endValue = 300)
        )
        val converted = GarminWorkoutConverter.convert(json, profile)!!
        val rest = converted.steps.single { it.type == StepType.REST }
        assertEquals(AutoAdjustMode.NONE, rest.autoAdjustMode)
        assertEquals(0.0, rest.paceTargetKph, 0.0)
    }

    @Test
    fun hrOnlyRestsInsideRepeatGroupsUseEasyPace() {
        val json = runningWorkout(
            hrStep("warmup", 780),
            repeatJson(
                iterations = 5,
                children = listOf(
                    paceStep("interval", 120, INTERVAL_MPS),
                    hrStep("rest", 60)
                )
            ),
            hrStep("cooldown", 900)
        )
        val converted = GarminWorkoutConverter.convert(json, profile)!!
        val easy = WorkoutDefaults.defaultPaceKph(StepType.WARMUP, profile.thresholdPaceKph)
        val rest = converted.steps.single { it.type == StepType.REST }
        assertEquals(StepType.REPEAT, converted.steps[1].type)
        assertEquals(AutoAdjustMode.HR, rest.autoAdjustMode)
        assertEquals(easy, rest.paceTargetKph, 0.001)
        assertTrue(rest.paceTargetKph <= INTERVAL_PACE_KPH)
    }

    @Test
    fun hrOnlyRestPaceIsCappedBySlowerNeighbouringRun() {
        val slowRunMps = 1.5 // 5.4 kph, below the 6.5 kph easy default
        val json = runningWorkout(
            hrStep("warmup", 300),
            paceStep("interval", 120, slowRunMps),
            hrStep("rest", 60),
            hrStep("cooldown", 300)
        )
        val converted = GarminWorkoutConverter.convert(json, profile)!!
        val rest = converted.steps.single { it.type == StepType.REST }
        val easy = WorkoutDefaults.defaultPaceKph(StepType.WARMUP, profile.thresholdPaceKph)
        assertTrue(rest.paceTargetKph <= easy + 0.001)
        assertEquals(slowRunMps * 3.6, rest.paceTargetKph, 0.001)
    }

    @Test
    fun alreadySavedZeroHrRestsAreRepairedWithoutOverwritingUserPace() {
        val easy = WorkoutDefaults.defaultPaceKph(StepType.WARMUP, profile.thresholdPaceKph)
        val saved = listOf(
            savedStep(1, 0, StepType.WARMUP, 780, easy, hr = true),
            savedStep(2, 1, StepType.RUN, 120, INTERVAL_PACE_KPH),
            savedStep(3, 2, StepType.REST, 60, 0.0, hr = true),
            savedStep(4, 3, StepType.RUN, 180, INTERVAL_PACE_KPH),
            savedStep(5, 4, StepType.REST, 90, 8.0, hr = true),
            savedStep(6, 5, StepType.REST, 60, 0.0, hr = false),
            savedStep(7, 6, StepType.COOLDOWN, 900, easy, hr = true)
        )
        val repaired = HrRecoveryPace.repairSavedSteps(saved, profile.thresholdPaceKph)
        assertEquals(easy, repaired[2].paceTargetKph, 0.001)
        assertEquals(8.0, repaired[4].paceTargetKph, 0.0)
        assertEquals(0.0, repaired[5].paceTargetKph, 0.0)
        assertEquals(INTERVAL_PACE_KPH, repaired[1].paceTargetKph, 0.0)
    }

    @Test
    fun alreadySavedHrRestsInsideRepeatAreRepaired() {
        val easy = WorkoutDefaults.defaultPaceKph(StepType.WARMUP, profile.thresholdPaceKph)
        val saved = listOf(
            savedStep(1, 0, StepType.WARMUP, 780, easy, hr = true),
            savedStep(10, 1, StepType.REPEAT, null, 0.0, repeatCount = 5),
            savedStep(11, 2, StepType.RUN, 120, INTERVAL_PACE_KPH, parentRepeatStepId = 10),
            savedStep(12, 3, StepType.REST, 60, 0.0, hr = true, parentRepeatStepId = 10),
            savedStep(20, 4, StepType.COOLDOWN, 900, easy, hr = true)
        )
        val repaired = HrRecoveryPace.repairSavedSteps(saved, profile.thresholdPaceKph)
        assertEquals(easy, repaired.single { it.type == StepType.REST }.paceTargetKph, 0.001)
        assertEquals(0.0, repaired.single { it.type == StepType.REPEAT }.paceTargetKph, 0.0)
    }

    @Test
    fun resyncKeepsUserSetRecoveryPaceAndFillsZeroHrRest() {
        val easy = WorkoutDefaults.defaultPaceKph(StepType.WARMUP, profile.thresholdPaceKph)
        val existing = listOf(
            savedStep(1, 0, StepType.RUN, 120, INTERVAL_PACE_KPH),
            savedStep(2, 1, StepType.REST, 60, 8.0, hr = true),
            savedStep(3, 2, StepType.REST, 90, 0.0, hr = true)
        )
        val converted = listOf(
            savedStep(0, 0, StepType.RUN, 120, INTERVAL_PACE_KPH),
            savedStep(0, 1, StepType.REST, 60, easy, hr = true),
            savedStep(0, 2, StepType.REST, 90, easy, hr = true)
        )
        val merged = HrRecoveryPace.preserveUserRecoveryPaces(existing, converted)
        assertEquals(8.0, merged[1].paceTargetKph, 0.0)
        assertEquals(easy, merged[2].paceTargetKph, 0.001)
    }

    private fun morningIntervalWorkout(): String {
        val hrOne = 170 * 0.790
        val hrTwo = 170 * 0.862
        return runningWorkout(
            hrStep("warmup", 13 * 60, hrOne, hrTwo),
            paceStep("interval", 120, INTERVAL_MPS),
            hrStep("rest", 60, hrOne, hrTwo),
            paceStep("interval", 180, INTERVAL_MPS),
            hrStep("rest", 90, hrOne, hrTwo),
            paceStep("interval", 240, INTERVAL_MPS),
            hrStep("rest", 120, hrOne, hrTwo),
            paceStep("interval", 180, INTERVAL_MPS),
            hrStep("rest", 90, hrOne, hrTwo),
            paceStep("interval", 120, INTERVAL_MPS),
            hrStep("rest", 120, hrOne, hrTwo),
            hrStep("cooldown", 15 * 60, hrOne, hrTwo)
        )
    }

    private fun hrStep(
        stepType: String,
        endValue: Int,
        hrOne: Double = 134.3,
        hrTwo: Double = 146.5
    ): String = stepJson(
        stepType = stepType,
        endCondition = "time",
        endValue = endValue,
        targetKey = "heart.rate.zone",
        targetOne = hrOne,
        targetTwo = hrTwo
    )

    private fun paceStep(stepType: String, endValue: Int, mps: Double): String = stepJson(
        stepType = stepType,
        endCondition = "time",
        endValue = endValue,
        targetKey = "pace.zone",
        targetOne = mps,
        targetTwo = mps
    )

    private fun savedStep(
        id: Long,
        order: Int,
        type: StepType,
        seconds: Int?,
        pace: Double,
        hr: Boolean = false,
        repeatCount: Int? = null,
        parentRepeatStepId: Long? = null
    ) = io.github.avikulin.thud.data.entity.WorkoutStep(
        id = id,
        workoutId = 1,
        orderIndex = order,
        type = type,
        durationType = DurationType.TIME,
        durationSeconds = seconds,
        paceTargetKph = pace,
        inclineTargetPercent = 0.0,
        autoAdjustMode = if (hr) AutoAdjustMode.HR else AutoAdjustMode.NONE,
        adjustmentType = if (hr) io.github.avikulin.thud.domain.model.AdjustmentType.SPEED else null,
        hrTargetMinPercent = if (hr) 79.0 else null,
        hrTargetMaxPercent = if (hr) 86.2 else null,
        repeatCount = repeatCount,
        parentRepeatStepId = parentRepeatStepId
    )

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

    companion object {
        // 15.84 kph = 4.4 m/s ≈ 6:06/mi
        private const val INTERVAL_MPS = 4.4
        private const val INTERVAL_PACE_KPH = 15.84
        // 9.884 / 0.65 so the HR warm-up easy pace matches the reported import
        private const val THRESHOLD_FOR_EASY_PACE = 9.884 / 0.65
    }
}
