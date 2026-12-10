package io.github.avikulin.thud.util

/**
 * Pace and distance formatting for the UI.
 * Database and calculations stay in km/h and meters. Display pace is min/km or
 * min/mile depending on [Units.current]. Conversion lives in [Units].
 *
 * Examples (metric):
 *   5:00 /km = 12.0 kph
 *   6:00 /km = 10.0 kph
 *   7:30 /km = 8.0 kph
 */
object PaceConverter {

    /**
     * Convert speed (kph) to pace in total seconds per the active distance unit
     * (per km, or per mile when imperial is selected).
     */
    fun speedToPaceSeconds(speedKph: Double): Int = Units.paceSecondsFromKph(speedKph)

    /**
     * Convert pace (seconds per km, or per mile when imperial) to speed (kph).
     */
    fun paceSecondsToSpeed(paceSeconds: Int): Double = Units.kphFromPaceSeconds(paceSeconds)

    /**
     * Format pace seconds as "M:SS" string.
     * @return Formatted string like "5:30"
     */
    fun formatPace(paceSeconds: Int): String = Units.formatPace(paceSeconds)

    /**
     * Format speed (kph) as pace string "M:SS" without suffix, in the active unit system.
     * @return Formatted string like "5:30" or "--:--" if speed is zero
     */
    fun formatPaceFromSpeed(speedKph: Double): String = Units.formatPaceFromSpeed(speedKph)

    /**
     * Format duration in seconds as "M:SS" or "H:MM:SS".
     * @param durationSeconds Duration in seconds
     * @return Formatted string
     */
    fun formatDuration(durationSeconds: Int): String {
        val hours = durationSeconds / 3600
        val minutes = (durationSeconds % 3600) / 60
        val seconds = durationSeconds % 60

        return if (hours > 0) {
            "$hours:${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
        } else {
            "$minutes:${seconds.toString().padStart(2, '0')}"
        }
    }

    /**
     * Format distance in meters for the active unit system.
     * Metric: "1.5 km" or "800 m". Imperial: "0.93 mi".
     */
    fun formatDistance(distanceMeters: Int): String = Units.formatDistance(distanceMeters)

    // ==================== Incline Conversion ====================

    /**
     * Convert incline grade percentage to sin(θ) — the physically meaningful quantity
     * for belt load force calculations and speed calibration.
     *
     * Grade % = tan(θ) × 100, so sin(θ) = sin(atan(g)) = g / sqrt(1 + g²)
     * where g = percent / 100.
     *
     * At small inclines (<5%), sin ≈ tan ≈ grade/100.
     * At 40% grade, sin(θ) = 0.371 vs grade/100 = 0.40 (7.8% difference).
     */
    fun inclinePercentToSin(percent: Double): Double {
        val g = percent / 100.0
        return g / kotlin.math.sqrt(1.0 + g * g)
    }

    // ==================== Duration/Distance Cross-Calculations ====================

    /**
     * Calculate distance in meters from duration and speed.
     * @param durationSeconds Duration in seconds
     * @param speedKph Speed in km/h
     * @return Distance in meters
     */
    fun calculateDistanceMeters(durationSeconds: Int, speedKph: Double): Double {
        if (speedKph <= 0 || durationSeconds <= 0) return 0.0
        return speedKph * (durationSeconds / 3600.0) * 1000.0
    }

    /**
     * Calculate duration in seconds from distance and speed.
     * @param distanceMeters Distance in meters
     * @param speedKph Speed in km/h
     * @return Duration in seconds
     */
    fun calculateDurationSeconds(distanceMeters: Int, speedKph: Double): Double {
        if (speedKph <= 0 || distanceMeters <= 0) return 0.0
        return (distanceMeters / 1000.0) / speedKph * 3600.0
    }

    // ==================== Workout Stats Formatting ====================

    /**
     * Format workout stats as a single-line summary string.
     * @param stepCount Number of executable steps
     * @param distanceMeters Estimated distance in meters (nullable)
     * @param durationSeconds Estimated duration in seconds (nullable)
     * @param tss Estimated Training Stress Score (nullable)
     * @return Formatted string like "Steps: 5  Distance: 4.5 km  Duration: 30:00  TSS: 45"
     */
    fun formatWorkoutStats(
        stepCount: Int,
        distanceMeters: Int?,
        durationSeconds: Int?,
        tss: Int?
    ): String {
        val distance = distanceMeters?.let { formatDistance(it) } ?: "--"
        val duration = durationSeconds?.let { formatDuration(it) } ?: "--:--"
        val tssStr = tss?.toString() ?: "--"
        return "Steps: $stepCount  Distance: $distance  Duration: $duration  TSS: $tssStr"
    }
}
