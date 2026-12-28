package io.github.avikulin.thud.util

/**
 * Maps a touch X coordinate on the elevation profile plot to a distance
 * along the loaded course. Out-of-plot touches clamp to the course ends.
 */
object CourseElevationSeek {

    fun distanceAtPlotX(
        x: Float,
        plotLeft: Float,
        plotRight: Float,
        totalDistanceM: Double
    ): Double {
        if (totalDistanceM <= 0.0) return 0.0
        val plotWidth = plotRight - plotLeft
        if (plotWidth <= 0f) return 0.0
        val fraction = ((x - plotLeft) / plotWidth).coerceIn(0f, 1f)
        return fraction.toDouble() * totalDistanceM
    }
}
