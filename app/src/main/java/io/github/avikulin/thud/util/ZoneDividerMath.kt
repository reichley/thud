package io.github.avikulin.thud.util

/**
 * Ordered divider positions on a closed range.
 *
 * Heart-rate and power use 4 dividers (5 zones). Minute ventilation uses 3
 * dividers (4 zones). Both sliders call this so the gap and endpoint rules
 * stay in one place.
 */
object ZoneDividerMath {

    /**
     * Push each divider into range, keeping at least [gap] between neighbors
     * and between the ends of [min]..[max]. Earlier dividers win when values
     * are bunched together.
     */
    fun coerceAll(values: DoubleArray, min: Double, max: Double, gap: Double): DoubleArray {
        val count = values.size
        val out = DoubleArray(count)
        for (i in 0 until count) {
            val minVal = if (i == 0) min + gap else out[i - 1] + gap
            val maxVal = max - (count - i) * gap
            out[i] = values[i].coerceIn(minVal, maxVal)
        }
        return out
    }

    /**
     * Clamp one dragged divider so it cannot cross its neighbors.
     * [current] is the divider array before this drag is applied.
     */
    fun clampHandle(
        index: Int,
        proposed: Double,
        current: DoubleArray,
        dividerCount: Int,
        min: Double,
        max: Double,
        gap: Double
    ): Double {
        val minVal = if (index == 0) min + gap else current[index - 1] + gap
        val maxVal = if (index == dividerCount - 1) max - gap else current[index + 1] - gap
        if (minVal > maxVal) return minVal
        return proposed.coerceIn(minVal, maxVal)
    }
}
