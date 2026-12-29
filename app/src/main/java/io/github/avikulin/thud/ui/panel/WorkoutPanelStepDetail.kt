package io.github.avikulin.thud.ui.panel

import io.github.avikulin.thud.domain.engine.ExecutionStep
import io.github.avikulin.thud.domain.model.DurationType
import io.github.avikulin.thud.util.PaceConverter
import io.github.avikulin.thud.util.Units

/**
 * Current-step detail lines for the workout panel.
 *
 * Pace and incline are the values in effect for this step: planned target times
 * the carried speed coefficient, or planned incline plus the incline offset.
 * A zero planned pace (REST) has no useful plan, so the line shows the pace
 * the belt is actually running. Planned values are kept alongside when the
 * formatted text differs.
 */
object WorkoutPanelStepDetail {

    enum class PlanRelation {
        NONE,
        SPEED_ABOVE,
        SPEED_BELOW,
        INCLINE_ABOVE,
        INCLINE_BELOW
    }

    data class Lines(
        val step: ExecutionStep,
        val stepName: String,
        val paceInEffectKph: Double,
        val inclineInEffectPercent: Double,
        val plannedPaceKph: Double,
        val plannedInclinePercent: Double,
        val showPlannedPace: Boolean,
        val showPlannedIncline: Boolean,
        val hrMinBpm: Int?,
        val hrMaxBpm: Int?,
        val showHrLine: Boolean,
        val planRelation: PlanRelation,
        val paceText: String,
        val plannedPaceText: String,
        val inclineText: String,
        val plannedInclineText: String
    ) {
        fun progressText(stepElapsedMs: Long, stepDistanceMeters: Double): String =
            WorkoutPanelStepDetail.progressText(step, stepElapsedMs, stepDistanceMeters)
    }

    fun forStep(
        step: ExecutionStep,
        speedCoefficient: Double,
        inclineOffset: Double,
        currentPaceKph: Double,
        lthrBpm: Int
    ): Lines {
        val plannedPace = step.paceTargetKph
        val paceInEffect = if (plannedPace > 0.0) {
            plannedPace * speedCoefficient
        } else {
            currentPaceKph.coerceAtLeast(0.0)
        }
        val plannedIncline = step.inclineTargetPercent
        val inclineInEffect = plannedIncline + inclineOffset

        val paceText = formatPace(paceInEffect)
        val plannedPaceText = formatPace(plannedPace)
        val inclineText = formatIncline(inclineInEffect)
        val plannedInclineText = formatIncline(plannedIncline)

        val hrMin = if (step.hasHrTarget) step.getHrTargetMinBpm(lthrBpm) else null
        val hrMax = if (step.hasHrTarget) step.getHrTargetMaxBpm(lthrBpm) else null

        return Lines(
            step = step,
            stepName = step.displayName,
            paceInEffectKph = paceInEffect,
            inclineInEffectPercent = inclineInEffect,
            plannedPaceKph = plannedPace,
            plannedInclinePercent = plannedIncline,
            showPlannedPace = plannedPace > 0.0 && paceText != plannedPaceText,
            showPlannedIncline = inclineText != plannedInclineText,
            hrMinBpm = hrMin,
            hrMaxBpm = hrMax,
            showHrLine = step.hasHrTarget && hrMin != null && hrMax != null,
            planRelation = planRelation(plannedPace, speedCoefficient, inclineOffset),
            paceText = paceText,
            plannedPaceText = plannedPaceText,
            inclineText = inclineText,
            plannedInclineText = plannedInclineText
        )
    }

    fun progressText(step: ExecutionStep, stepElapsedMs: Long, stepDistanceMeters: Double): String {
        return when (step.durationType) {
            DurationType.TIME -> {
                val elapsed = PaceConverter.formatDuration((stepElapsedMs / 1000).toInt())
                val total = step.durationSeconds?.let { PaceConverter.formatDuration(it) } ?: "--:--"
                "$elapsed / $total"
            }
            DurationType.DISTANCE -> {
                val elapsed = PaceConverter.formatDistance(stepDistanceMeters.toInt())
                val total = step.durationMeters?.let { PaceConverter.formatDistance(it) } ?: Units.missingDistance()
                "$elapsed / $total"
            }
        }
    }

    private fun planRelation(
        plannedPaceKph: Double,
        speedCoefficient: Double,
        inclineOffset: Double
    ): PlanRelation {
        if (plannedPaceKph > 0.0) {
            if (speedCoefficient > 1.01) return PlanRelation.SPEED_ABOVE
            if (speedCoefficient < 0.99) return PlanRelation.SPEED_BELOW
        }
        if (inclineOffset > 0.01) return PlanRelation.INCLINE_ABOVE
        if (inclineOffset < -0.01) return PlanRelation.INCLINE_BELOW
        return PlanRelation.NONE
    }

    private fun formatPace(speedKph: Double): String =
        PaceConverter.formatPaceFromSpeed(speedKph) + Units.paceSuffix()

    private fun formatIncline(percent: Double): String =
        String.format(java.util.Locale.US, "%.1f%%", percent)
}
