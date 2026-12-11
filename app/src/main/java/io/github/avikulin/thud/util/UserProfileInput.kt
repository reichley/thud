package io.github.avikulin.thud.util

import java.util.Locale
import kotlin.math.min

/**
 * Parsing, formatting, and bounds for the User-tab text fields that replaced
 * the Body Weight, Age, Resting HR, and LT-Pace drag spinners.
 *
 * Stored values stay canonical: kilograms, whole years, bpm, and km/h.
 * The text the user sees is display-unit mass (one decimal), an integer, or
 * `M:SS` pace. An unedited field round-trips to the stored value, so toggling
 * metric/imperial and saving does not drift the kilograms or the km/h.
 *
 * Bounds match the old spinners:
 * - Weight: 40–150 kg, expanded so an already-stored value outside that range
 *   can be kept but not moved further outside. Typed mass snaps to 0.1.
 * - Age: 18–80. Resting HR: 30–100. Both are hard clamps.
 * - LT-Pace: the pace of 20 km/h (fast) through 6 km/h (slow), expanded to
 *   include an already-stored pace outside that range.
 *
 * Blank or unreadable text keeps [the current value][parseWeightKg].
 */
object UserProfileInput {

    const val WEIGHT_MIN_KG = 40.0
    const val WEIGHT_MAX_KG = 150.0
    const val AGE_MIN = 18
    const val AGE_MAX = 80
    const val HR_REST_MIN = 30
    const val HR_REST_MAX = 100
    /** Fast end of the old pace spinner, as a speed. */
    const val PACE_FAST_KPH = 20.0
    /** Slow end of the old pace spinner, as a speed. */
    const val PACE_SLOW_KPH = 6.0

    private val WEIGHT_UNIT = Regex("""\s*(kg|lbs|lb)\s*$""")
    private val HR_UNIT = Regex("""\s*bpm\s*$""")
    private val PACE_UNIT = Regex("""\s*/\s*(mi|km)\s*$""")
    private val PACE_TEXT = Regex("""^(\d{1,3}):(\d{1,2})$""")

    fun formatWeight(kg: Double, system: UnitSystem): String =
        formatTenth(Units.toDisplayMass(kg, system))

    fun formatAge(age: Int): String = age.coerceIn(AGE_MIN, AGE_MAX).toString()

    fun formatHeartRate(bpm: Int): String = bpm.coerceIn(HR_REST_MIN, HR_REST_MAX).toString()

    /** `M:SS` with no `/km` or `/mi` suffix. Non-positive speed is `--:--`. */
    fun formatPace(kph: Double, system: UnitSystem): String =
        Units.formatPaceFromSpeed(kph, system)

    /**
     * Display-unit text → kilograms.
     * Text that still shows [currentKg] (including the same tenth) is returned
     * unchanged. Anything else is rounded to 0.1 of the display unit, clamped
     * to the spinner bounds, and converted.
     */
    fun parseWeightKg(text: String, system: UnitSystem, currentKg: Double): Double {
        val normalized = normalizeWeight(text)
        val formatted = formatWeight(currentKg, system)
        if (normalized == formatted) return currentKg
        val typed = normalized.toDoubleOrNull() ?: return currentKg
        if (!typed.isFinite()) return currentKg
        val rounded = roundDisplayTenth(typed)
        if (formatTenth(rounded) == formatted) return currentKg

        val currentDisplay = Units.toDisplayMass(currentKg, system)
        val minDisplay = minOf(Units.toDisplayMass(WEIGHT_MIN_KG, system), currentDisplay)
        val maxDisplay = maxOf(Units.toDisplayMass(WEIGHT_MAX_KG, system), currentDisplay)
        val clamped = rounded.coerceIn(minDisplay, maxDisplay)
        if (clamped == currentDisplay) return currentKg
        return Units.displayMassToKg(clamped, system)
    }

    /** Whole years. Unreadable text keeps [currentAge], clamped into 18–80. */
    fun parseAge(text: String, currentAge: Int): Int {
        val parsed = text.trim().toIntOrNull()
        if (parsed == null) return currentAge.coerceIn(AGE_MIN, AGE_MAX)
        return parsed.coerceIn(AGE_MIN, AGE_MAX)
    }

    /**
     * Whole bpm. Accepts a trailing `bpm`. Unreadable text keeps [currentBpm],
     * clamped into 30–100.
     */
    fun parseHeartRate(text: String, currentBpm: Int): Int {
        val parsed = normalizeHeartRate(text).toIntOrNull()
        if (parsed == null) return currentBpm.coerceIn(HR_REST_MIN, HR_REST_MAX)
        return parsed.coerceIn(HR_REST_MIN, HR_REST_MAX)
    }

    /**
     * `M:SS` (optional `/km` or `/mi`) → km/h.
     * The same pace the field is already showing keeps [currentKph].
     * Seconds must be 0–59. Out-of-range paces clamp to the spinner bounds.
     * Unreadable text keeps [currentKph].
     */
    fun parsePaceKph(text: String, system: UnitSystem, currentKph: Double): Double {
        val match = PACE_TEXT.matchEntire(normalizePace(text)) ?: return currentKph
        val minutes = match.groupValues[1].toIntOrNull() ?: return currentKph
        val secondsPart = match.groupValues[2].toIntOrNull() ?: return currentKph
        if (secondsPart !in 0..59) return currentKph
        val total = minutes * 60 + secondsPart
        val expected = if (currentKph > 0.0) Units.paceSecondsFromKph(currentKph, system) else 0
        val (minSec, maxSec) = paceSecondBounds(currentKph, system)
        val clamped = total.coerceIn(minSec, maxSec)
        if (clamped == expected) return currentKph
        return Units.kphFromPaceSeconds(clamped, system)
    }

    private fun paceSecondBounds(currentKph: Double, system: UnitSystem): Pair<Int, Int> {
        val fast = Units.paceSecondsFromKph(PACE_FAST_KPH, system).coerceAtLeast(1)
        val slow = Units.paceSecondsFromKph(PACE_SLOW_KPH, system).coerceAtLeast(fast)
        val current = if (currentKph > 0.0) {
            Units.paceSecondsFromKph(currentKph, system).coerceAtLeast(1)
        } else {
            fast
        }
        return min(fast, current) to maxOf(slow, current)
    }

    private fun normalizeWeight(text: String): String =
        text.trim()
            .lowercase(Locale.US)
            .replace(',', '.')
            .replace(WEIGHT_UNIT, "")
            .trim()

    private fun normalizeHeartRate(text: String): String =
        text.trim()
            .lowercase(Locale.US)
            .replace(HR_UNIT, "")
            .trim()

    private fun normalizePace(text: String): String =
        text.trim()
            .lowercase(Locale.US)
            .replace(PACE_UNIT, "")
            .replace(" ", "")

    private fun roundDisplayTenth(value: Double): Double =
        formatTenth(value).toDouble()

    private fun formatTenth(value: Double): String =
        String.format(Locale.US, "%.1f", value)
}
