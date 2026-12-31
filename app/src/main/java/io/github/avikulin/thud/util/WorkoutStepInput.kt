package io.github.avikulin.thud.util

import java.util.Locale
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * Parsing and formatting for the workout-editor and controller typed fields
 * that replace drag-to-tick spinners.
 *
 * Stored values stay canonical: km/h, meters, seconds, incline percent, and
 * whole repeat counts. Display text uses the active unit system. Unedited text
 * round-trips to the stored value so imperial rounding cannot rewrite a step
 * the user did not change.
 *
 * Invalid, blank, non-finite, or out-of-range text is [Parse.Rejected]. Callers
 * keep the previous value. Out-of-range paces are never clamped: a typo must
 * not become a much faster target.
 */
object WorkoutStepInput {

    const val DURATION_MIN_SECONDS = 10
    const val DURATION_MAX_SECONDS = 7200
    const val DISTANCE_MIN_METERS = 30
    const val DISTANCE_MAX_METERS = 50_000
    const val REPEAT_MIN = 2
    const val REPEAT_MAX = 100
    const val SPEED_INCREMENT_MIN = 0.1
    const val SPEED_INCREMENT_MAX = 2.0
    const val INCLINE_INCREMENT_MIN = 0.5
    const val INCLINE_INCREMENT_MAX = 5.0

    sealed class Parse<out T> {
        data class Ok<T>(val value: T) : Parse<T>()
        data class Rejected(val reason: Reason) : Parse<Nothing>()
    }

    enum class Reason {
        BLANK,
        NOT_NUMERIC,
        INVALID_FORMAT,
        OUT_OF_RANGE,
        NOT_ON_INCREMENT
    }

    private val PACE_UNIT = Regex("""\s*/\s*(mi|km)\s*$""")
    private val PACE_TEXT = Regex("""^(\d{1,3}):(\d{1,2})$""")
    private val DURATION_HMS = Regex("""^(\d{1,2}):(\d{1,2}):(\d{1,2})$""")
    private val DURATION_MS = Regex("""^(\d{1,3}):(\d{1,2})$""")
    private val DISTANCE_UNIT = Regex("""\s*(km|mi|miles|mile|m)\s*$""")
    private val SPEED_UNIT = Regex("""\s*(km/h|kph|mph)\s*$""")
    private val PERCENT_UNIT = Regex("""\s*%\s*$""")

    fun formatPace(kph: Double, system: UnitSystem): String =
        UserProfileInput.formatPace(kph, system)

    fun formatDuration(seconds: Int): String = PaceConverter.formatDuration(seconds)

    fun formatDistance(meters: Int, system: UnitSystem): String =
        Units.formatDistance(meters, system)

    fun formatDistanceNumber(meters: Int, system: UnitSystem): String {
        if (Units.isImperial(system)) {
            return String.format(Locale.US, "%.2f", Units.metersToMiles(meters.toDouble()))
        }
        return if (meters >= 1000) {
            String.format(Locale.US, "%.1f", meters / 1000.0)
        } else {
            meters.toString()
        }
    }

    fun distanceUnitLabel(meters: Int, system: UnitSystem): String {
        if (Units.isImperial(system)) return "mi"
        return if (meters >= 1000) "km" else "m"
    }

    fun formatIncline(percent: Double): String =
        String.format(Locale.US, "%.1f", percent)

    fun formatRepeat(count: Int): String = count.toString()

    fun formatSpeedIncrement(kph: Double, system: UnitSystem): String {
        val display = Units.toDisplaySpeed(kph, system)
        return if (Units.isImperial(system)) {
            String.format(Locale.US, "%.2f", display)
        } else {
            String.format(Locale.US, "%.1f", display)
        }
    }

    fun formatInclineIncrement(percent: Double): String =
        String.format(Locale.US, "%.1f", percent)

    /**
     * `M:SS` (optional `/km` or `/mi`) → km/h.
     * Rest steps at zero speed accept `--:--` and keep 0.
     * [minPaceSeconds] is the fastest allowed pace, [maxPaceSeconds] the slowest.
     */
    fun parsePaceKph(
        text: String,
        system: UnitSystem,
        currentKph: Double,
        minPaceSeconds: Int,
        maxPaceSeconds: Int
    ): Parse<Double> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return Parse.Rejected(Reason.BLANK)
        if (isNonFiniteToken(trimmed)) return Parse.Rejected(Reason.NOT_NUMERIC)
        if (isRestDash(trimmed)) {
            return if (currentKph <= 0.0) Parse.Ok(0.0) else Parse.Rejected(Reason.INVALID_FORMAT)
        }
        if (currentKph > 0.0 && normalizePace(trimmed) == formatPace(currentKph, system)) {
            return Parse.Ok(currentKph)
        }
        val match = PACE_TEXT.matchEntire(normalizePace(trimmed))
            ?: return Parse.Rejected(Reason.INVALID_FORMAT)
        val minutes = match.groupValues[1].toIntOrNull()
            ?: return Parse.Rejected(Reason.NOT_NUMERIC)
        val secondsPart = match.groupValues[2].toIntOrNull()
            ?: return Parse.Rejected(Reason.NOT_NUMERIC)
        if (secondsPart !in 0..59) return Parse.Rejected(Reason.INVALID_FORMAT)
        val total = minutes * 60 + secondsPart
        if (total <= 0) return Parse.Rejected(Reason.OUT_OF_RANGE)
        val fast = minOf(minPaceSeconds, maxPaceSeconds).coerceAtLeast(1)
        val slow = maxOf(minPaceSeconds, maxPaceSeconds)
        if (total < fast || total > slow) return Parse.Rejected(Reason.OUT_OF_RANGE)
        return Parse.Ok(Units.kphFromPaceSeconds(total, system))
    }

    fun parseDurationSeconds(text: String, currentSeconds: Int): Parse<Int> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return Parse.Rejected(Reason.BLANK)
        if (isNonFiniteToken(trimmed)) return Parse.Rejected(Reason.NOT_NUMERIC)
        if (trimmed == formatDuration(currentSeconds)) return Parse.Ok(currentSeconds)
        val compact = trimmed.replace(" ", "")
        val total = parseDurationParts(compact) ?: return Parse.Rejected(Reason.INVALID_FORMAT)
        if (total < DURATION_MIN_SECONDS || total > DURATION_MAX_SECONDS) {
            return Parse.Rejected(Reason.OUT_OF_RANGE)
        }
        return Parse.Ok(total)
    }

    fun parseDistanceMeters(text: String, system: UnitSystem, currentMeters: Int): Parse<Int> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return Parse.Rejected(Reason.BLANK)
        if (isNonFiniteToken(trimmed)) return Parse.Rejected(Reason.NOT_NUMERIC)
        if (normalizeDistance(trimmed) == normalizeDistance(formatDistance(currentMeters, system)) ||
            bareNumber(trimmed) == formatDistanceNumber(currentMeters, system)
        ) {
            return Parse.Ok(currentMeters)
        }
        val parsed = parseDistanceToMeters(trimmed, system, currentMeters)
            ?: return Parse.Rejected(Reason.NOT_NUMERIC)
        if (!parsed.isFinite()) return Parse.Rejected(Reason.NOT_NUMERIC)
        val meters = parsed.roundToInt()
        if (meters < DISTANCE_MIN_METERS || meters > DISTANCE_MAX_METERS) {
            return Parse.Rejected(Reason.OUT_OF_RANGE)
        }
        return Parse.Ok(meters)
    }

    fun parseIncline(
        text: String,
        currentPercent: Double,
        minPercent: Double,
        maxPercent: Double,
        stepPercent: Double
    ): Parse<Double> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return Parse.Rejected(Reason.BLANK)
        if (normalizeIncline(trimmed) == formatIncline(currentPercent)) {
            return Parse.Ok(currentPercent)
        }
        val typed = parseSignedDecimal(trimmed, PERCENT_UNIT)
            ?: return Parse.Rejected(if (isNonFiniteToken(trimmed)) Reason.NOT_NUMERIC else Reason.NOT_NUMERIC)
        if (!typed.isFinite()) return Parse.Rejected(Reason.NOT_NUMERIC)
        val lo = minOf(minPercent, maxPercent)
        val hi = maxOf(minPercent, maxPercent)
        if (typed < lo - 1e-9 || typed > hi + 1e-9) return Parse.Rejected(Reason.OUT_OF_RANGE)
        if (stepPercent > 0.0 && !onIncrement(typed, stepPercent) && abs(typed - currentPercent) > 1e-9) {
            return Parse.Rejected(Reason.NOT_ON_INCREMENT)
        }
        return Parse.Ok(typed)
    }

    fun parseRepeat(text: String, currentCount: Int): Parse<Int> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return Parse.Rejected(Reason.BLANK)
        if (trimmed == formatRepeat(currentCount)) return Parse.Ok(currentCount)
        if (trimmed.contains('.') || trimmed.contains(',')) {
            return Parse.Rejected(Reason.INVALID_FORMAT)
        }
        val parsed = trimmed.toIntOrNull() ?: return Parse.Rejected(Reason.NOT_NUMERIC)
        if (parsed < REPEAT_MIN || parsed > REPEAT_MAX) return Parse.Rejected(Reason.OUT_OF_RANGE)
        return Parse.Ok(parsed)
    }

    fun parseSpeedIncrementKph(text: String, system: UnitSystem, currentKph: Double): Parse<Double> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return Parse.Rejected(Reason.BLANK)
        if (normalizeSpeed(trimmed) == formatSpeedIncrement(currentKph, system) ||
            bareNumber(normalizeSpeed(trimmed)) == formatSpeedIncrement(currentKph, system)
        ) {
            return Parse.Ok(currentKph)
        }
        val typed = parseSignedDecimal(trimmed, SPEED_UNIT)
            ?: return Parse.Rejected(Reason.NOT_NUMERIC)
        if (!typed.isFinite()) return Parse.Rejected(Reason.NOT_NUMERIC)
        val currentDisplay = Units.toDisplaySpeed(currentKph, system)
        val lo = minOf(SPEED_INCREMENT_MIN, currentDisplay)
        val hi = maxOf(SPEED_INCREMENT_MAX, currentDisplay)
        if (typed < lo - 1e-9 || typed > hi + 1e-9) return Parse.Rejected(Reason.OUT_OF_RANGE)
        return Parse.Ok(Units.displaySpeedToKph(typed, system))
    }

    fun parseInclineIncrement(text: String, currentPercent: Double): Parse<Double> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return Parse.Rejected(Reason.BLANK)
        if (normalizeIncline(trimmed) == formatInclineIncrement(currentPercent)) {
            return Parse.Ok(currentPercent)
        }
        val typed = parseSignedDecimal(trimmed, PERCENT_UNIT)
            ?: return Parse.Rejected(Reason.NOT_NUMERIC)
        if (!typed.isFinite()) return Parse.Rejected(Reason.NOT_NUMERIC)
        val lo = minOf(INCLINE_INCREMENT_MIN, currentPercent)
        val hi = maxOf(INCLINE_INCREMENT_MAX, currentPercent)
        if (typed < lo - 1e-9 || typed > hi + 1e-9) return Parse.Rejected(Reason.OUT_OF_RANGE)
        return Parse.Ok(typed)
    }

    private fun parseDurationParts(compact: String): Int? {
        DURATION_HMS.matchEntire(compact)?.let { match ->
            val hours = match.groupValues[1].toIntOrNull() ?: return null
            val minutes = match.groupValues[2].toIntOrNull() ?: return null
            val seconds = match.groupValues[3].toIntOrNull() ?: return null
            if (minutes !in 0..59 || seconds !in 0..59) return null
            return hours * 3600 + minutes * 60 + seconds
        }
        DURATION_MS.matchEntire(compact)?.let { match ->
            val minutes = match.groupValues[1].toIntOrNull() ?: return null
            val seconds = match.groupValues[2].toIntOrNull() ?: return null
            if (seconds !in 0..59) return null
            return minutes * 60 + seconds
        }
        return null
    }

    private fun parseDistanceToMeters(text: String, system: UnitSystem, currentMeters: Int): Double? {
        val normalized = text.trim().lowercase(Locale.US).replace(',', '.')
        val unitMatch = DISTANCE_UNIT.find(normalized)
        val unit = unitMatch?.groupValues?.get(1)
        val numberText = if (unitMatch != null) {
            normalized.substring(0, unitMatch.range.first).trim()
        } else {
            normalized
        }
        val number = numberText.toDoubleOrNull() ?: return null
        if (!number.isFinite()) return Double.NaN
        return when (unit) {
            "km" -> number * 1000.0
            "m" -> number
            "mi", "mile", "miles" -> Units.milesToMeters(number)
            null -> when {
                Units.isImperial(system) -> Units.milesToMeters(number)
                currentMeters >= 1000 -> number * 1000.0
                else -> number
            }
            else -> null
        }
    }

    private fun parseSignedDecimal(text: String, unit: Regex): Double? {
        val normalized = text.trim()
            .lowercase(Locale.US)
            .replace(',', '.')
            .replace(unit, "")
            .trim()
        if (normalized.isEmpty()) return null
        return normalized.toDoubleOrNull()
    }

    private fun onIncrement(value: Double, step: Double): Boolean {
        val steps = value / step
        return abs(steps - round(steps)) < 1e-6
    }

    private fun normalizePace(text: String): String =
        text.trim()
            .lowercase(Locale.US)
            .replace(PACE_UNIT, "")
            .replace(" ", "")

    private fun normalizeDistance(text: String): String =
        text.trim().lowercase(Locale.US).replace(',', '.').replace(" ", "")

    private fun normalizeSpeed(text: String): String =
        text.trim()
            .lowercase(Locale.US)
            .replace(',', '.')
            .replace(SPEED_UNIT, "")
            .trim()

    private fun normalizeIncline(text: String): String =
        text.trim()
            .lowercase(Locale.US)
            .replace(',', '.')
            .replace(PERCENT_UNIT, "")
            .trim()

    private fun bareNumber(text: String): String =
        text.trim().lowercase(Locale.US).replace(',', '.').let { raw ->
            DISTANCE_UNIT.replace(raw, "").let { SPEED_UNIT.replace(it, "") }.trim()
        }

    private fun isRestDash(text: String): Boolean =
        text.replace(" ", "") == "--:--"

    private fun isNonFiniteToken(text: String): Boolean {
        val token = text.trim().lowercase(Locale.US)
        return token == "nan" || token == "infinity" || token == "+infinity" ||
            token == "-infinity" || token == "inf" || token == "+inf" || token == "-inf"
    }
}
