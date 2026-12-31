package io.github.avikulin.thud.util

import kotlin.math.abs

/**
 * Pace choices for the workout-builder dropdowns.
 *
 * Imperial: 4:00–24:00 per mile in 15-second steps (81 options).
 * Metric: 2:30–15:00 per km in 10-second steps (76 options). That range is
 * 4:00/mi (≈2:29/km) through 24:00/mi (≈14:55/km), rounded outward. 10 s/km
 * is the nearest round step to 15 s/mi (≈9.3 s/km); 5 s would make a much
 * longer list on the console.
 *
 * Stored values stay km/h. An existing pace that is not on the grid is shown
 * as its exact `M:SS` so opening the editor does not rewrite Garmin imports
 * or other off-grid targets. Picking a grid row stores that pace as km/h.
 */
object PaceDropdownOptions {

    const val IMPERIAL_FAST_SECONDS = 4 * 60
    const val IMPERIAL_SLOW_SECONDS = 24 * 60
    const val IMPERIAL_STEP_SECONDS = 15

    const val METRIC_FAST_SECONDS = 2 * 60 + 30
    const val METRIC_SLOW_SECONDS = 15 * 60
    const val METRIC_STEP_SECONDS = 10

    data class Option(
        val label: String,
        val kph: Double,
        val paceSeconds: Int,
        /** True when this row keeps the already-stored km/h (rest dash or off-grid pace). */
        val preservesStoredKph: Boolean
    )

    fun gridPaceSeconds(system: UnitSystem): List<Int> {
        val fast: Int
        val slow: Int
        val step: Int
        if (Units.isImperial(system)) {
            fast = IMPERIAL_FAST_SECONDS
            slow = IMPERIAL_SLOW_SECONDS
            step = IMPERIAL_STEP_SECONDS
        } else {
            fast = METRIC_FAST_SECONDS
            slow = METRIC_SLOW_SECONDS
            step = METRIC_STEP_SECONDS
        }
        val values = ArrayList<Int>(((slow - fast) / step) + 1)
        var seconds = fast
        while (seconds <= slow) {
            values.add(seconds)
            seconds += step
        }
        return values
    }

    fun kphForPaceSeconds(paceSeconds: Int, system: UnitSystem): Double =
        Units.kphFromPaceSeconds(paceSeconds, system)

    fun options(system: UnitSystem, currentKph: Double): List<Option> {
        val grid = gridPaceSeconds(system).map { seconds ->
            Option(
                label = Units.formatPace(seconds),
                kph = kphForPaceSeconds(seconds, system),
                paceSeconds = seconds,
                preservesStoredKph = false
            )
        }
        if (currentKph <= 0.0) {
            return listOf(
                Option(
                    label = "--:--",
                    kph = 0.0,
                    paceSeconds = 0,
                    preservesStoredKph = true
                )
            ) + grid
        }
        val displaySeconds = Units.paceSecondsFromKph(currentKph, system)
        if (grid.any { it.paceSeconds == displaySeconds }) {
            return grid
        }
        val exact = Option(
            label = WorkoutStepInput.formatPace(currentKph, system),
            kph = currentKph,
            paceSeconds = displaySeconds,
            preservesStoredKph = true
        )
        val insertAt = grid.indexOfFirst { it.paceSeconds > displaySeconds }
            .let { if (it < 0) grid.size else it }
        return grid.toMutableList().apply { add(insertAt, exact) }
    }

    fun selectedIndex(options: List<Option>, currentKph: Double): Int {
        if (options.isEmpty()) return 0
        if (currentKph <= 0.0) {
            val rest = options.indexOfFirst { it.kph <= 0.0 }
            return if (rest >= 0) rest else 0
        }
        val preserved = options.indexOfFirst {
            it.preservesStoredKph && abs(it.kph - currentKph) < 1e-12
        }
        if (preserved >= 0) return preserved
        var best = 0
        var bestDelta = Double.MAX_VALUE
        options.forEachIndexed { index, option ->
            val delta = abs(option.kph - currentKph)
            if (delta < bestDelta) {
                bestDelta = delta
                best = index
            }
        }
        return best
    }
}
