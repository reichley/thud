package io.github.avikulin.thud.util

import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.round

/**
 * Display unit system. Stored workouts, telemetry, and GlassOS stay in metric
 * (km/h, meters). This setting only changes formatting and user input.
 */
enum class UnitSystem {
    METRIC,
    IMPERIAL;

    fun toPref(): String = when (this) {
        METRIC -> PREF_METRIC
        IMPERIAL -> PREF_IMPERIAL
    }

    companion object {
        const val PREF_METRIC = "metric"
        const val PREF_IMPERIAL = "imperial"

        fun fromPref(value: String?): UnitSystem =
            if (value == PREF_IMPERIAL) IMPERIAL else METRIC
    }
}

/**
 * Single place that converts between canonical metric units and what the user
 * sees or types.
 *
 * Canonical / wire: km/h and meters. GlassOS, FIT, FTMS, and the database use those.
 * Display / input: km/h, km, min/km, meters — or mph, miles, min/mile, feet.
 *
 * Factors are exact: 1 mile = 1.609344 km, 1 foot = 0.3048 m.
 * Speed commands convert display speed back to km/h with [displaySpeedToKph]
 * (6.0 mph → 9.656064 km/h) and do not round to 0.1 km/h first.
 * Changing [current] only changes later formatting. It does not emit a speed.
 */
object Units {
    const val KM_PER_MILE = 1.609344
    const val METERS_PER_FOOT = 0.3048
    const val METERS_PER_MILE = 1609.344

    /** Active system. Default metric so existing installs keep current behavior. */
    @Volatile
    var current: UnitSystem = UnitSystem.METRIC

    fun isImperial(system: UnitSystem = current): Boolean = system == UnitSystem.IMPERIAL

    fun kphToMph(kph: Double): Double = kph / KM_PER_MILE

    fun mphToKph(mph: Double): Double = mph * KM_PER_MILE

    fun metersToMiles(meters: Double): Double = meters / METERS_PER_MILE

    fun milesToMeters(miles: Double): Double = miles * METERS_PER_MILE

    fun metersToFeet(meters: Double): Double = meters / METERS_PER_FOOT

    fun feetToMeters(feet: Double): Double = feet * METERS_PER_FOOT

    fun toDisplaySpeed(kph: Double, system: UnitSystem = current): Double =
        if (isImperial(system)) kphToMph(kph) else kph

    /** User-entered speed (mph or km/h) → canonical km/h. Linear through the origin. */
    fun displaySpeedToKph(displaySpeed: Double, system: UnitSystem = current): Double =
        if (isImperial(system)) mphToKph(displaySpeed) else displaySpeed

    /**
     * Display speed → km/h command, clamped to the console min/max (also km/h).
     * In-range values are returned unchanged so 6.0 mph stays exactly 6 × 1.609344.
     */
    fun commandKph(
        displaySpeed: Double,
        minKph: Double,
        maxKph: Double,
        system: UnitSystem = current
    ): Double {
        val kph = displaySpeedToKph(displaySpeed, system)
        val lo = minOf(minKph, maxKph)
        val hi = maxOf(minKph, maxKph)
        return when {
            kph < lo -> lo
            kph > hi -> hi
            else -> kph
        }
    }

    /** A display-unit step (0.1 mph or 0.1 km/h) as a km/h delta. */
    fun displayStepToKph(displayStep: Double, system: UnitSystem = current): Double =
        displaySpeedToKph(displayStep, system)

    fun paceSecondsFromKph(kph: Double, system: UnitSystem = current): Int {
        if (kph <= 0.0) return 0
        val display = toDisplaySpeed(kph, system)
        if (display <= 0.0) return 0
        return round(3600.0 / display).toInt()
    }

    fun kphFromPaceSeconds(paceSeconds: Int, system: UnitSystem = current): Double {
        if (paceSeconds <= 0) return 0.0
        return displaySpeedToKph(3600.0 / paceSeconds, system)
    }

    fun speedUnitLabel(system: UnitSystem = current): String =
        if (isImperial(system)) "mph" else "km/h"

    fun paceSuffix(system: UnitSystem = current): String =
        if (isImperial(system)) "/mi" else "/km"

    fun distanceUnitLabel(system: UnitSystem = current): String =
        if (isImperial(system)) "mi" else "km"

    fun formatPace(paceSeconds: Int): String {
        val minutes = paceSeconds / 60
        val seconds = paceSeconds % 60
        return "$minutes:${seconds.toString().padStart(2, '0')}"
    }

    fun formatPaceFromSpeed(kph: Double, system: UnitSystem = current): String {
        if (kph <= 0.0) return "--:--"
        return formatPace(paceSecondsFromKph(kph, system))
    }

    fun formatSpeedOneDecimal(kph: Double, system: UnitSystem = current): String =
        String.format(Locale.US, "%.1f", toDisplaySpeed(kph, system))

    /**
     * Distance for workout steps, summaries, and history.
     * Metric keeps the existing split: meters under 1 km, one decimal km otherwise.
     * Imperial is miles with two decimals. Elevation uses feet separately.
     */
    fun formatDistance(distanceMeters: Int, system: UnitSystem = current): String {
        if (!isImperial(system)) {
            return if (distanceMeters >= 1000) {
                val km = distanceMeters / 1000.0
                "%.1f km".format(km)
            } else {
                "$distanceMeters m"
            }
        }
        return String.format(Locale.US, "%.2f mi", metersToMiles(distanceMeters.toDouble()))
    }

    fun missingDistance(system: UnitSystem = current): String =
        if (isImperial(system)) "-- mi" else "-- m"

    /** Climb / elevation gain. Metric text matches the previous HUD ("37m"). */
    fun formatClimb(elevationM: Double, system: UnitSystem = current): String {
        if (!isImperial(system)) {
            return "${floor(elevationM).toInt()}m"
        }
        return "${floor(metersToFeet(elevationM)).toInt()} ft"
    }

    /**
     * Floor a canonical distance (km) to two decimals of the display unit.
     * Never rounds up, matching the live HUD.
     */
    fun floorHudDistance(distanceKm: Double, system: UnitSystem = current): Double {
        val display = if (isImperial(system)) metersToMiles(distanceKm * 1000.0) else distanceKm
        return floor(display * 100.0) / 100.0
    }

    /**
     * Quick-speed presets at [displayStep] of the active unit (0.5 km/h or 0.5 mph).
     * Returned values are km/h inside [minKph, maxKph] (the console range, already
     * converted to adjusted km/h by the caller).
     */
    fun presetSpeedsKph(
        minKph: Double,
        maxKph: Double,
        displayStep: Double = 0.5,
        system: UnitSystem = current
    ): List<Double> {
        if (displayStep <= 0.0 || maxKph < minKph) return emptyList()
        val minDisp = toDisplaySpeed(minKph, system)
        val maxDisp = toDisplaySpeed(maxKph, system)
        val start = ceil(minDisp / displayStep - 1e-9).toInt()
        val end = floor(maxDisp / displayStep + 1e-9).toInt()
        if (end < start) return emptyList()
        val values = ArrayList<Double>(end - start + 1)
        for (i in start..end) {
            val kph = displaySpeedToKph(i * displayStep, system)
            if (kph < minKph - 1e-6 || kph > maxKph + 1e-6) continue
            values.add(
                when {
                    kph < minKph -> minKph
                    kph > maxKph -> maxKph
                    else -> kph
                }
            )
        }
        return values
    }
}
