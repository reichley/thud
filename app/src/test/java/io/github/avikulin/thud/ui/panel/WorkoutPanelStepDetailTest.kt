package io.github.avikulin.thud.ui.panel

import io.github.avikulin.thud.domain.engine.ExecutionStep
import io.github.avikulin.thud.domain.engine.WorkoutStepFlattener
import io.github.avikulin.thud.domain.model.AdjustmentType
import io.github.avikulin.thud.domain.model.AutoAdjustMode
import io.github.avikulin.thud.domain.model.DurationType
import io.github.avikulin.thud.domain.model.StepType
import io.github.avikulin.thud.data.entity.WorkoutStep
import io.github.avikulin.thud.util.PaceConverter
import io.github.avikulin.thud.util.UnitSystem
import io.github.avikulin.thud.util.Units
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Console workout from this morning: Garmin import, 12 steps, ALL_STEPS,
 * every incline 0. The panel detail must follow the step that is running.
 * Warm-up and cool-down share 9:46/mi and 143-156 bpm; RUN and REST do not.
 */
class WorkoutPanelStepDetailTest {

    private val lthrBpm = 181
    private val warmupPaceKph = 9.88415994644165
    private val runPaceKph = 15.84

    @After
    fun restoreMetric() {
        Units.current = UnitSystem.METRIC
    }

    @Test
    fun fixtureWalkChangesPaceAndHrLineOnRunAndRest() {
        Units.current = UnitSystem.IMPERIAL
        val steps = fixtureExecutionSteps()
        assertEquals(12, steps.size)

        val warmup = detail(steps[0], currentPaceKph = warmupPaceKph)
        assertEquals("Warmup", warmup.stepName)
        assertEquals("9:46/mi", warmup.paceText)
        assertEquals(143, warmup.hrMinBpm)
        assertEquals(156, warmup.hrMaxBpm)
        assertTrue(warmup.showHrLine)

        val run = detail(steps[1], currentPaceKph = runPaceKph)
        assertEquals("Run", run.stepName)
        assertEquals("6:06/mi", run.paceText)
        assertFalse(run.showHrLine)
        assertNull(run.hrMinBpm)
        assertNotEquals(warmup.paceText, run.paceText)

        val rest = detail(steps[2], currentPaceKph = 4.0)
        assertEquals("Rest", rest.stepName)
        assertEquals(PaceConverter.formatPaceFromSpeed(4.0) + "/mi", rest.paceText)
        assertTrue(rest.showHrLine)
        assertEquals(143, rest.hrMinBpm)
        assertEquals(156, rest.hrMaxBpm)
        assertFalse(rest.paceText.startsWith("--:--"))

        val cooldown = detail(steps[11], currentPaceKph = warmupPaceKph)
        assertEquals("Cooldown", cooldown.stepName)
        assertEquals("9:46/mi", cooldown.paceText)
        assertTrue(cooldown.showHrLine)
        assertEquals("2:43 / 15:00", cooldown.progressText(stepElapsedMs = 163_000, stepDistanceMeters = 0.0))
    }

    @Test
    fun carriedOverCoefficientShowsPaceInEffectAndPlan() {
        Units.current = UnitSystem.IMPERIAL
        val steps = fixtureExecutionSteps()
        val coefficient = 1.10

        val run = WorkoutPanelStepDetail.forStep(
            step = steps[1],
            speedCoefficient = coefficient,
            inclineOffset = 0.0,
            currentPaceKph = runPaceKph * coefficient,
            lthrBpm = lthrBpm
        )
        assertEquals(
            PaceConverter.formatPaceFromSpeed(runPaceKph * coefficient) + "/mi",
            run.paceText
        )
        assertTrue(run.showPlannedPace)
        assertEquals("6:06/mi", run.plannedPaceText)
        assertEquals(WorkoutPanelStepDetail.PlanRelation.SPEED_ABOVE, run.planRelation)
        assertFalse(run.showHrLine)

        val cooldown = WorkoutPanelStepDetail.forStep(
            step = steps[11],
            speedCoefficient = coefficient,
            inclineOffset = 0.0,
            currentPaceKph = warmupPaceKph * coefficient,
            lthrBpm = lthrBpm
        )
        assertEquals("Cooldown", cooldown.stepName)
        assertTrue(cooldown.showPlannedPace)
        assertEquals("9:46/mi", cooldown.plannedPaceText)
        assertEquals(WorkoutPanelStepDetail.PlanRelation.SPEED_ABOVE, cooldown.planRelation)
        assertEquals(143, cooldown.hrMinBpm)
        assertEquals(156, cooldown.hrMaxBpm)
        assertNotEquals(run.paceText, cooldown.paceText)
    }

    @Test
    fun restWithNoCurrentPaceDoesNotInventTheEditorFallback() {
        val rest = detail(fixtureExecutionSteps()[2], currentPaceKph = 0.0)
        assertEquals("--:--/km", rest.paceText)
        assertFalse(rest.showPlannedPace)
    }

    @Test
    fun unadjustedStepHidesPlanAndUsesPlanWordingOnlyWhenAdjusted() {
        val run = detail(fixtureExecutionSteps()[1], currentPaceKph = runPaceKph)
        assertFalse(run.showPlannedPace)
        assertEquals(WorkoutPanelStepDetail.PlanRelation.NONE, run.planRelation)
    }

    private fun detail(step: ExecutionStep, currentPaceKph: Double) =
        WorkoutPanelStepDetail.forStep(
            step = step,
            speedCoefficient = 1.0,
            inclineOffset = 0.0,
            currentPaceKph = currentPaceKph,
            lthrBpm = lthrBpm
        )

    private fun fixtureExecutionSteps() = WorkoutStepFlattener.flatten(fixtureSavedSteps())

    private fun fixtureSavedSteps(): List<WorkoutStep> {
        val hr = { type: StepType, seconds: Int, pace: Double ->
            WorkoutStep(
                workoutId = 1,
                orderIndex = 0,
                type = type,
                durationType = DurationType.TIME,
                durationSeconds = seconds,
                paceTargetKph = pace,
                inclineTargetPercent = 0.0,
                autoAdjustMode = AutoAdjustMode.HR,
                adjustmentType = AdjustmentType.SPEED,
                hrTargetMinPercent = 79.0,
                hrTargetMaxPercent = 86.2
            )
        }
        val run = { seconds: Int ->
            WorkoutStep(
                workoutId = 1,
                orderIndex = 0,
                type = StepType.RUN,
                durationType = DurationType.TIME,
                durationSeconds = seconds,
                paceTargetKph = runPaceKph,
                inclineTargetPercent = 0.0,
                autoAdjustMode = AutoAdjustMode.NONE
            )
        }
        val rest = { seconds: Int -> hr(StepType.REST, seconds, 0.0) }
        return listOf(
            hr(StepType.WARMUP, 780, warmupPaceKph),
            run(120), rest(60),
            run(180), rest(90),
            run(240), rest(120),
            run(180), rest(90),
            run(120), rest(120),
            hr(StepType.COOLDOWN, 900, warmupPaceKph)
        ).mapIndexed { index, step -> step.copy(orderIndex = index, id = index + 1L) }
    }
}
