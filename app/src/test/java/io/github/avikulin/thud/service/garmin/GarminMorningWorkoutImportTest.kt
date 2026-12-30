package io.github.avikulin.thud.service.garmin

import io.github.avikulin.thud.domain.model.AutoAdjustMode
import io.github.avikulin.thud.domain.model.StepType
import io.github.avikulin.thud.util.WorkoutDefaults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reconstructs the Garmin payload shape that produced this morning's 12-step
 * console workout: HR targets on warm-up/rest/cool-down, a pace range on RUN,
 * and no stored incline.
 */
class GarminMorningWorkoutImportTest {

    private val thresholdPaceKph = 9.88415994644165 / 0.65
    private val profile = GarminWorkoutConverter.Profile(
        thresholdPaceKph = thresholdPaceKph,
        lthrBpm = 181,
        minSpeedKph = 1.6,
        maxSpeedKph = 20.0
    )

    @Test
    fun morningWorkoutKeepsRunPaceRangeAsMidpointAndGivesHrRestTheEasyPace() {
        val converted = GarminWorkoutConverter.convert(morningWorkoutJson(), profile)!!
        val steps = converted.steps
        assertEquals(12, steps.size)

        val warmup = steps[0]
        assertEquals(StepType.WARMUP, warmup.type)
        assertEquals(780, warmup.durationSeconds)
        assertEquals(WorkoutDefaults.defaultPaceKph(StepType.WARMUP, thresholdPaceKph), warmup.paceTargetKph, 1e-9)
        assertEquals(0.0, warmup.inclineTargetPercent, 0.0)
        assertEquals(AutoAdjustMode.HR, warmup.autoAdjustMode)
        assertEquals(79.0, warmup.hrTargetMinPercent!!, 0.05)
        assertEquals(86.2, warmup.hrTargetMaxPercent!!, 0.05)

        val run = steps[1]
        assertEquals(StepType.RUN, run.type)
        assertEquals(120, run.durationSeconds)
        assertEquals(15.84664794188862, run.paceTargetKph, 0.01)
        assertEquals(AutoAdjustMode.NONE, run.autoAdjustMode)
        assertNull(run.hrTargetMinPercent)
        assertEquals(0.0, run.inclineTargetPercent, 0.0)

        val rest = steps[2]
        assertEquals(StepType.REST, rest.type)
        assertEquals(60, rest.durationSeconds)
        // HR-only recoveries take the warm-up easy pace so the belt does not crawl at 0.0.
        assertEquals(warmup.paceTargetKph, rest.paceTargetKph, 1e-9)
        assertEquals(AutoAdjustMode.HR, rest.autoAdjustMode)
        assertEquals(79.0, rest.hrTargetMinPercent!!, 0.05)
        assertEquals(86.2, rest.hrTargetMaxPercent!!, 0.05)

        val cooldown = steps[11]
        assertEquals(StepType.COOLDOWN, cooldown.type)
        assertEquals(900, cooldown.durationSeconds)
        assertEquals(warmup.paceTargetKph, cooldown.paceTargetKph, 1e-9)
        assertEquals(warmup.hrTargetMinPercent, cooldown.hrTargetMinPercent)
        assertEquals(warmup.hrTargetMaxPercent, cooldown.hrTargetMaxPercent)

        assertTrue(converted.workout.description!!.contains("1%"))
        assertTrue(steps.all { it.inclineTargetPercent == 0.0 })
    }

    @Test
    fun garminInclineFieldsAreIgnoredEvenWhenPresent() {
        val json = """
            {
              "workoutName": "Grade note",
              "description": "Run at 1% grade",
              "sportType": { "sportTypeKey": "running" },
              "workoutSegments": [{
                "workoutSteps": [{
                  "type": "ExecutableStepDTO",
                  "stepType": { "stepTypeKey": "interval" },
                  "endCondition": { "conditionTypeKey": "time" },
                  "endConditionValue": 120,
                  "targetType": { "workoutTargetTypeKey": "pace.zone" },
                  "targetValueOne": 4.25752380952381,
                  "targetValueTwo": 4.546169491525424,
                  "incline": 1.0,
                  "grade": 1.0,
                  "targetIncline": 1.0
                }]
              }]
            }
        """.trimIndent()
        val step = GarminWorkoutConverter.convert(json, profile)!!.steps.single()
        assertEquals(0.0, step.inclineTargetPercent, 0.0)
    }

    private fun morningWorkoutJson(): String {
        val warmup = hrStep("warmup", 780)
        val cooldown = hrStep("cooldown", 900)
        val runSeconds = listOf(120, 180, 240, 180, 120)
        val restSeconds = listOf(60, 90, 120, 90, 120)
        val middle = runSeconds.zip(restSeconds).joinToString(",") { (run, rest) ->
            "${runStep(run)},${hrStep("rest", rest)}"
        }
        return """
            {
              "workoutId": 42,
              "workoutName": "Morning Intervals",
              "description": "Keep 1% grade",
              "sportType": { "sportTypeKey": "running" },
              "workoutSegments": [{
                "workoutSteps": [ $warmup, $middle, $cooldown ]
              }]
            }
        """.trimIndent()
    }

    private fun hrStep(type: String, seconds: Int): String = """
        {
          "type": "ExecutableStepDTO",
          "stepType": { "stepTypeKey": "$type" },
          "endCondition": { "conditionTypeKey": "time" },
          "endConditionValue": $seconds,
          "targetType": { "workoutTargetTypeKey": "heart.rate.zone" },
          "targetValueOne": 143,
          "targetValueTwo": 156
        }
    """.trimIndent()

    private fun runStep(seconds: Int): String = """
        {
          "type": "ExecutableStepDTO",
          "stepType": { "stepTypeKey": "interval" },
          "endCondition": { "conditionTypeKey": "time" },
          "endConditionValue": $seconds,
          "targetType": { "workoutTargetTypeKey": "pace.zone" },
          "targetValueOne": 4.25752380952381,
          "targetValueTwo": 4.546169491525424
        }
    """.trimIndent()
}
