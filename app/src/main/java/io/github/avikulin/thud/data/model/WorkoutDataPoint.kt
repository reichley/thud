package io.github.avikulin.thud.data.model

/**
 * Data point for workout recording (for GPX/charting)
 */
data class WorkoutDataPoint(
    val timestampMs: Long,
    val elapsedMs: Long,
    val speedKph: Double,
    val inclinePercent: Double,
    val heartRateBpm: Double,
    val distanceKm: Double,
    val elevationGainM: Double,
    val elevationLossM: Double = 0.0,  // Cumulative descent from negative incline
    val caloriesKcal: Double = 0.0,  // Cumulative calories burned
    // Stryd foot pod metrics
    val powerWatts: Double = 0.0,           // Total adjusted power (raw + incline)
    val rawPowerWatts: Double = 0.0,        // Raw power from Stryd
    val inclinePowerWatts: Double = 0.0,    // Incline power contribution (for calibration)
    val cadenceSpm: Int = 0,
    val strydSpeedKph: Double = 0.0,       // Raw instantaneous speed from Stryd foot pod
    val rawTreadmillSpeedKph: Double = 0.0, // Raw treadmill speed before calibration model
    val rawTreadmillInclinePercent: Double = 0.0, // Raw treadmill incline before adjustment (for calibration)
    // Workout step tracking for FIT lap export
    val stepIndex: Int = -1,
    val stepName: String = "",
    // Multi-sensor HR: full snapshot of all sensors at this moment (index from WorkoutRecorder registry)
    val allHrSensors: Map<Int, Int> = emptyMap(),  // sensorIndex → bpm
    val primaryHrIndex: Int = -1,                   // active primary sensor index (-1 = none/average)
    // Per-sensor DFA alpha1: latest value for each RR-capable sensor (carry-forward between ~5s computations)
    val dfaAlpha1BySensor: Map<Int, Double> = emptyMap(),  // sensorIndex → alpha1 (-1.0 = no data)
    // Tymewear Vital Pro breath summary. timestampTicks < 0 means this sample has no Tymewear data.
    val tymeTimestampTicks: Long = -1L,
    val tymeBreathRateBrpm: Double = 0.0,
    val tymeTidalVolume: Int = 0,
    val tymeMinuteVolume: Double = 0.0,
    val tymeDeviceName: String = "",
    // Course Mode GPS stamped at record time so FIT export and the end-of-run
    // map follow the live route, including a mid-run drop-in seek.
    val courseLatitude: Double? = null,
    val courseLongitude: Double? = null,
    val courseElevationM: Double? = null,
    val courseDistanceM: Double? = null
) {
    fun hasTymewearSample(): Boolean = tymeTimestampTicks >= 0L
}
