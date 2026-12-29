package io.github.avikulin.thud.util

import io.github.avikulin.thud.data.entity.WorkoutStep
import io.github.avikulin.thud.domain.model.AutoAdjustMode
import io.github.avikulin.thud.domain.model.StepType
import kotlin.math.min

/**
 * Easy moving pace for Garmin rest/recovery steps that have an HR target but no pace.
 *
 * Standing/walking rests are told apart by the absence of both an HR target and a pace:
 * those keep 0.0 kph (console minimum at runtime). A rest with an explicit pace keeps it.
 */
object HrRecoveryPace {

    fun easyPaceKph(thresholdPaceKph: Double): Double {
        return WorkoutDefaults.defaultPaceKph(StepType.WARMUP, thresholdPaceKph)
    }

    fun hasHrTarget(step: WorkoutStep): Boolean {
        return step.autoAdjustMode == AutoAdjustMode.HR &&
            step.hrTargetMinPercent != null &&
            step.hrTargetMaxPercent != null
    }

    fun isRestOrRecover(step: WorkoutStep): Boolean {
        return step.type == StepType.REST || step.type == StepType.RECOVER
    }

    fun isHrOnlyRecovery(step: WorkoutStep): Boolean {
        return isRestOrRecover(step) && hasHrTarget(step)
    }

    /**
     * Easy pace, never faster than neighbouring RUN steps.
     */
    fun cappedEasyPaceKph(
        steps: List<WorkoutStep>,
        stepIndex: Int,
        thresholdPaceKph: Double
    ): Double {
        val easy = easyPaceKph(thresholdPaceKph)
        val neighbors = neighbouringRunPaces(steps, stepIndex)
        val neighborCap = neighbors.minOrNull() ?: easy
        return min(easy, neighborCap)
    }

    /**
     * Fill HR-only rest/recovery steps that still have a 0.0 pace.
     * A pace the user already set (anything above 0) is left unchanged.
     */
    fun repairSavedSteps(
        steps: List<WorkoutStep>,
        thresholdPaceKph: Double
    ): List<WorkoutStep> {
        if (steps.none { isHrOnlyRecovery(it) && it.paceTargetKph <= 0.0 }) return steps
        return steps.mapIndexed { index, step ->
            if (isHrOnlyRecovery(step) && step.paceTargetKph <= 0.0) {
                step.copy(paceTargetKph = cappedEasyPaceKph(steps, index, thresholdPaceKph))
            } else {
                step
            }
        }
    }

    /**
     * Cap HR-only rest/recovery paces that were filled with the easy default.
     * Explicit paces are left alone by the caller.
     */
    fun capAssignedEasyPaces(
        steps: List<WorkoutStep>,
        assignedEasyIndexes: Set<Int>,
        thresholdPaceKph: Double
    ): List<WorkoutStep> {
        if (assignedEasyIndexes.isEmpty()) return steps
        return steps.mapIndexed { index, step ->
            if (index in assignedEasyIndexes) {
                step.copy(paceTargetKph = cappedEasyPaceKph(steps, index, thresholdPaceKph))
            } else {
                step
            }
        }
    }

    /**
     * On Garmin re-sync, keep a rest/recovery pace the user already set in the editor.
     * Zero-pace HR recoveries take the newly converted easy pace.
     */
    fun preserveUserRecoveryPaces(
        existing: List<WorkoutStep>,
        converted: List<WorkoutStep>
    ): List<WorkoutStep> {
        if (existing.size != converted.size) return converted
        if (existing.indices.any { existing[it].type != converted[it].type }) return converted
        return converted.mapIndexed { index, step ->
            val previous = existing[index]
            if (isRestOrRecover(step) && previous.paceTargetKph > 0.0) {
                step.copy(paceTargetKph = previous.paceTargetKph)
            } else {
                step
            }
        }
    }

    internal fun neighbouringRunPaces(steps: List<WorkoutStep>, stepIndex: Int): List<Double> {
        val flat = flattenExecutableIndexes(steps)
        val positions = flat.withIndex().filter { it.value == stepIndex }.map { it.index }
        if (positions.isEmpty()) return emptyList()
        val paces = mutableListOf<Double>()
        for (pos in positions) {
            previousRunPace(steps, flat, pos)?.let { paces.add(it) }
            nextRunPace(steps, flat, pos)?.let { paces.add(it) }
        }
        return paces
    }

    private fun previousRunPace(steps: List<WorkoutStep>, flat: List<Int>, pos: Int): Double? {
        for (i in pos - 1 downTo 0) {
            val step = steps[flat[i]]
            if (step.type == StepType.RUN && step.paceTargetKph > 0.0) return step.paceTargetKph
        }
        return null
    }

    private fun nextRunPace(steps: List<WorkoutStep>, flat: List<Int>, pos: Int): Double? {
        for (i in pos + 1 until flat.size) {
            val step = steps[flat[i]]
            if (step.type == StepType.RUN && step.paceTargetKph > 0.0) return step.paceTargetKph
        }
        return null
    }

    /**
     * Expand REPEAT blocks so neighbour lookup sees the same order the belt will run.
     * Returns indexes into [steps].
     */
    internal fun flattenExecutableIndexes(steps: List<WorkoutStep>): List<Int> {
        val result = mutableListOf<Int>()
        var i = 0
        while (i < steps.size) {
            val step = steps[i]
            if (step.type == StepType.REPEAT) {
                val children = mutableListOf<Int>()
                var j = i + 1
                while (j < steps.size && steps[j].parentRepeatStepId != null) {
                    children.add(j)
                    j++
                }
                val count = (step.repeatCount ?: 1).coerceAtLeast(1)
                repeat(count) { result.addAll(children) }
                i = j
            } else if (step.parentRepeatStepId == null) {
                result.add(i)
                i++
            } else {
                i++
            }
        }
        return result
    }
}
