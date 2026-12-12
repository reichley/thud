package io.github.avikulin.thud.ui.components

import io.github.avikulin.thud.data.model.WorkoutDataPoint
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Which series the live streaming chart draws.
 *
 * Saved on/off toggles are per profile (same SharedPreferences as the other chart
 * toggles) and are not modified here. Power is drawn only while Stryd is connected.
 * Minute ventilation is drawn only while a Tymewear Vital Pro is connected.
 * The workout editor preview is not a streaming chart and does not use this gate.
 */
object LiveChartSeriesVisibility {
    data class Toggles(
        val showSpeed: Boolean = true,
        val showIncline: Boolean = true,
        val showHr: Boolean = true,
        val showPower: Boolean = true,
        val showMinuteVentilation: Boolean = true
    )

    data class Sensors(
        val strydConnected: Boolean = false,
        val tymewearConnected: Boolean = false
    )

    data class Series(
        val showSpeed: Boolean,
        val showIncline: Boolean,
        val showHr: Boolean,
        val showPower: Boolean,
        val showMinuteVentilation: Boolean,
        /** Power toggle is shown only while Stryd is attached. The saved toggle is separate. */
        val showPowerToggle: Boolean,
        /** VE toggle is shown only while Tymewear is attached. The saved toggle is separate. */
        val showMinuteVentilationToggle: Boolean
    )

    fun resolve(toggles: Toggles, sensors: Sensors): Series {
        return Series(
            showSpeed = toggles.showSpeed,
            showIncline = toggles.showIncline,
            showHr = toggles.showHr,
            showPower = toggles.showPower && sensors.strydConnected,
            showMinuteVentilation = toggles.showMinuteVentilation && sensors.tymewearConnected,
            showPowerToggle = sensors.strydConnected,
            showMinuteVentilationToggle = sensors.tymewearConnected
        )
    }
}

/**
 * Y-axis range for Tymewear minute ventilation (vol/min).
 *
 * Resting values are about 8–20 and running values about 45–160. The range hugs the
 * samples in view (same idea as the other live series) instead of a fixed 0–160 scale,
 * with a floor at 0 and a minimum span so a tight cluster still has room.
 */
object ChartVeScale {
    const val INITIAL_MIN = 0.0
    /** Covers a resting trace before any running samples arrive. */
    const val INITIAL_MAX = 40.0
    const val STEP = 10.0
    const val MARGIN = 5.0
    const val MIN_SPAN = 30.0

    data class Range(val min: Double, val max: Double)

    fun isPlottable(point: WorkoutDataPoint): Boolean {
        return point.hasTymewearSample() && point.tymeMinuteVolume.isFinite() && point.tymeMinuteVolume > 0.0
    }

    fun samples(points: List<WorkoutDataPoint>): List<Double> {
        return points.mapNotNull { point ->
            if (isPlottable(point)) point.tymeMinuteVolume else null
        }
    }

    fun rangeFor(values: List<Double>): Range {
        val samples = values.filter { it.isFinite() && it > 0.0 }
        if (samples.isEmpty()) return Range(INITIAL_MIN, INITIAL_MAX)

        val dataMin = samples.min()
        val dataMax = samples.max()
        var minValue = floor((dataMin - MARGIN) / STEP) * STEP
        if (minValue < 0.0) minValue = 0.0
        var maxValue = ceil((dataMax + MARGIN) / STEP) * STEP
        if (maxValue <= minValue) maxValue = minValue + STEP
        if (maxValue - minValue < MIN_SPAN) {
            maxValue = minValue + MIN_SPAN
        }
        return Range(minValue, maxValue)
    }

    /** Tick spacing that yields about four labels across [min, max]. */
    fun tickStep(min: Double, max: Double): Int {
        val span = (max - min).coerceAtLeast(STEP)
        val rough = span / 4.0
        val candidates = intArrayOf(5, 10, 20, 25, 40, 50)
        return candidates.firstOrNull { it >= rough } ?: (((rough / 50.0).toInt() + 1) * 50)
    }
}
