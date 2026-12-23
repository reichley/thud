package io.github.avikulin.thud.util

import kotlin.math.abs
import kotlin.math.round

/**
 * Converts course grade into a treadmill incline command.
 *
 * Pipeline: raw grade → Grade Scale (50/75/100) → clamp to console min/max →
 * quantize to 0.5% with hysteresis → emit only after a minimum interval so the
 * incline motor does not chatter.
 *
 * This class never produces a speed command.
 */
class CourseInclineEngine(
    var gradeScalePercent: Int = 100,
    var minInclinePercent: Double = -6.0,
    var maxInclinePercent: Double = 40.0,
    val quantizeStepPercent: Double = 0.5,
    val hysteresisPercent: Double = 0.2,
    val minIntervalMs: Long = 2500L,
    val minIntervalM: Double = 12.0
) {
    var lastCommandedIncline: Double? = null
        private set
    private var lastCommandAtMs: Long = 0L
    private var lastCommandDistanceM: Double = 0.0

    fun scaledGrade(rawGradePercent: Double): Double {
        val scale = when (gradeScalePercent) {
            50 -> 0.50
            75 -> 0.75
            else -> 1.00
        }
        return rawGradePercent * scale
    }

    fun clamp(gradePercent: Double): Double {
        return gradePercent.coerceIn(minInclinePercent, maxInclinePercent)
    }

    fun quantize(gradePercent: Double): Double {
        val step = quantizeStepPercent
        return round(gradePercent / step) * step
    }

    /**
     * Target incline after scale, clamp, and 0.5% quantization, without hysteresis.
     */
    fun targetIncline(rawGradePercent: Double): Double {
        return quantize(clamp(scaledGrade(rawGradePercent)))
    }

    /**
     * Apply hysteresis against the last commanded incline. The motor stays put
     * until the unquantized scaled grade moves at least half a step plus
     * [hysteresisPercent] away from the last command.
     */
    fun quantizedWithHysteresis(rawGradePercent: Double): Double {
        val scaled = clamp(scaledGrade(rawGradePercent))
        val candidate = quantize(scaled)
        val last = lastCommandedIncline ?: return candidate
        if (candidate == last) return last
        val threshold = (quantizeStepPercent / 2.0) + hysteresisPercent
        return if (abs(scaled - last) >= threshold) candidate else last
    }

    /**
     * Decide whether a new incline command should be sent.
     * Returns the incline to command, or null if the motor should stay put.
     */
    fun nextCommand(
        rawGradePercent: Double,
        nowMs: Long,
        distanceM: Double,
        force: Boolean = false
    ): Double? {
        val next = quantizedWithHysteresis(rawGradePercent)
        val last = lastCommandedIncline
        if (!force && last != null && next == last) return null
        if (!force && last != null) {
            val elapsed = nowMs - lastCommandAtMs
            val traveled = abs(distanceM - lastCommandDistanceM)
            if (elapsed < minIntervalMs && traveled < minIntervalM) return null
        }
        lastCommandedIncline = next
        lastCommandAtMs = nowMs
        lastCommandDistanceM = distanceM
        return next
    }

    fun reset() {
        lastCommandedIncline = null
        lastCommandAtMs = 0L
        lastCommandDistanceM = 0.0
    }
}
