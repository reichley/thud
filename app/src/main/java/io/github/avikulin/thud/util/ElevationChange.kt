package io.github.avikulin.thud.util

/**
 * Treadmill climb and descent from distance and incline.
 * Matches WorkoutRecorder: elevation = distance_m * (incline_percent / 100),
 * with climb taking the positive part and descent the magnitude of the negative part.
 */
object ElevationChange {
    data class Meters(val gainM: Double, val lossM: Double)

    fun fromDistanceAndIncline(distanceM: Double, inclinePercent: Double): Meters {
        if (!distanceM.isFinite() || !inclinePercent.isFinite() || distanceM <= 0.0) {
            return Meters(0.0, 0.0)
        }
        val deltaM = distanceM * (inclinePercent / 100.0)
        return when {
            deltaM > 0.0 -> Meters(gainM = deltaM, lossM = 0.0)
            deltaM < 0.0 -> Meters(gainM = 0.0, lossM = -deltaM)
            else -> Meters(0.0, 0.0)
        }
    }

    /** Fake altitude for non-course FIT records: cumulative climb minus cumulative descent. */
    fun netAltitudeM(gainM: Double, lossM: Double): Double = gainM - lossM
}
