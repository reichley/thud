package io.github.avikulin.thud.util

import io.github.avikulin.thud.R

/**
 * Minute ventilation zones for Tymewear VE (vol/min).
 *
 * Four zones, three thresholds:
 * - Endurance: below VT1
 * - VT1: at or above VT1 and below VT2
 * - VT2: at or above VT2 and below VO2 Max
 * - VO2 Max: at or above VO2 Max
 *
 * A non-positive or non-finite reading is "no data" (same rule as HR and power).
 * Thresholds are absolute vol/min, stored per profile.
 */
object VentilationZones {

    const val DIVIDER_COUNT = 3
    const val ZONE_COUNT = 4

    /** Slider floor. Readings below VT1 are still Endurance even under this. */
    const val MIN_VOLUME = 0.0

    /** Slider ceiling. Readings above VO2 Max are still VO2 Max past this. */
    const val MAX_VOLUME = 200.0

    /** Smallest gap between thresholds, in vol/min. Keeps every zone draggable. */
    const val MIN_GAP = 5.0

    const val DEFAULT_VT1 = 60.0
    const val DEFAULT_VT2 = 100.0
    const val DEFAULT_VO2_MAX = 140.0

    const val ZONE_NONE = 0
    const val ZONE_ENDURANCE = 1
    const val ZONE_VT1 = 2
    const val ZONE_VT2 = 3
    const val ZONE_VO2_MAX = 4

    data class Thresholds(val vt1: Double, val vt2: Double, val vo2Max: Double)

    /**
     * Snap to whole vol/min, replace non-finite inputs with the defaults, then
     * enforce [MIN_VOLUME]..[MAX_VOLUME] and [MIN_GAP].
     */
    fun coerceThresholds(vt1: Double, vt2: Double, vo2Max: Double): Thresholds {
        val snapped = doubleArrayOf(
            snap(vt1, DEFAULT_VT1),
            snap(vt2, DEFAULT_VT2),
            snap(vo2Max, DEFAULT_VO2_MAX)
        )
        val coerced = ZoneDividerMath.coerceAll(snapped, MIN_VOLUME, MAX_VOLUME, MIN_GAP)
        return Thresholds(coerced[0], coerced[1], coerced[2])
    }

    fun getZone(volumePerMin: Double, vt1: Double, vt2: Double, vo2Max: Double): Int {
        if (!volumePerMin.isFinite() || volumePerMin <= 0.0) return ZONE_NONE
        val t = coerceThresholds(vt1, vt2, vo2Max)
        return when {
            volumePerMin < t.vt1 -> ZONE_ENDURANCE
            volumePerMin < t.vt2 -> ZONE_VT1
            volumePerMin < t.vo2Max -> ZONE_VT2
            else -> ZONE_VO2_MAX
        }
    }

    /**
     * Tile and slider colors. Endurance starts at the blue zone (not Zone 1 grey)
     * so a real reading is distinct from "no data".
     */
    fun getZoneColorResId(zone: Int): Int {
        return when (zone) {
            ZONE_ENDURANCE -> R.color.hr_zone_2
            ZONE_VT1 -> R.color.hr_zone_3
            ZONE_VT2 -> R.color.hr_zone_4
            ZONE_VO2_MAX -> R.color.hr_zone_5
            else -> R.color.hr_zone_1
        }
    }

    /** English name for tests and logs. The settings slider uses the string resources. */
    fun zoneName(zone: Int): String {
        return when (zone) {
            ZONE_ENDURANCE -> "Endurance"
            ZONE_VT1 -> "VT1"
            ZONE_VT2 -> "VT2"
            ZONE_VO2_MAX -> "VO2 Max"
            else -> ""
        }
    }

    private fun snap(value: Double, fallback: Double): Double {
        if (!value.isFinite()) return fallback
        return kotlin.math.round(value).toDouble()
    }
}
