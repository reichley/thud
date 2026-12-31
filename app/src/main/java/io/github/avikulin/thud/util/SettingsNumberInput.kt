package io.github.avikulin.thud.util

import java.util.Locale
import kotlin.math.abs
import kotlin.math.round

/**
 * Parsing, formatting, and bounds for Settings number fields and dropdowns
 * that replaced the remaining drag-to-tick TouchSpinners.
 *
 * Stored values stay canonical: km/h, percent, seconds, bpm, watts.
 * Unedited text that still matches the formatted current value keeps that
 * stored value, so imperial display rounding cannot rewrite km/h or flag a
 * rounded display as out of range.
 *
 * Blank, non-numeric, NaN, and infinity are rejected. Out-of-range values
 * are rejected rather than clamped. Already-stored values outside the old
 * spinner range can be kept, but a typed change cannot move further outside.
 */
object SettingsNumberInput {

    enum class Error {
        BLANK,
        NOT_NUMERIC,
        NOT_FINITE,
        OUT_OF_RANGE,
        NOT_INTEGER,
        NOT_ODD
    }

    sealed class Result {
        data class Ok(val value: Double) : Result()
        data class Err(val error: Error) : Result()

        val isOk: Boolean get() = this is Ok
        fun valueOrNull(): Double? = (this as? Ok)?.value
    }

    const val DEGREE_MIN = 1
    const val DEGREE_MAX = 3
    const val RUN_WINDOW_MIN = 5
    const val RUN_WINDOW_MAX = 90
    const val SLOPE_MIN = 0.50
    const val SLOPE_MAX = 1.50
    const val INCLINE_ADJUSTMENT_MIN = 0.0
    const val INCLINE_ADJUSTMENT_MAX = 2.0
    const val INCLINE_ADJUSTMENT_STEP = 0.5

    const val LTHR_MIN = 120
    const val LTHR_MAX = 200
    const val FTP_MIN = 100
    const val FTP_MAX = 400

    const val TREND_WINDOW_MIN = 5
    const val TREND_WINDOW_MAX = 60
    const val HR_TREND_THRESHOLD_MIN = 1.0
    const val HR_TREND_THRESHOLD_MAX = 5.0
    const val POWER_TREND_THRESHOLD_MIN = 1.0
    const val POWER_TREND_THRESHOLD_MAX = 10.0
    const val HR_SETTLING_MIN = 5
    const val HR_SETTLING_MAX = 120
    const val POWER_SETTLING_MIN = 5
    const val POWER_SETTLING_MAX = 60
    const val OUT_OF_RANGE_HOLD_MIN = 0
    const val OUT_OF_RANGE_HOLD_MAX = 60
    const val ADJ_COOLDOWN_MIN = 5
    const val ADJ_COOLDOWN_MAX = 60
    const val SPEED_ADJ_MIN_KPH = 0.1
    const val SPEED_ADJ_MAX_KPH = 1.0
    const val SPEED_URGENT_MIN_KPH = 0.2
    const val SPEED_URGENT_MAX_KPH = 2.0
    const val MAX_SPEED_ADJ_MIN_KPH = 1.0
    const val MAX_SPEED_ADJ_MAX_KPH = 5.0
    const val INCLINE_ADJ_MIN = 0.5
    const val INCLINE_ADJ_MAX = 2.0
    const val INCLINE_ADJ_STEP = 0.5
    const val INCLINE_URGENT_MIN = 1.0
    const val INCLINE_URGENT_MAX = 5.0
    const val HR_URGENT_MIN = 3
    const val HR_URGENT_MAX = 15
    const val POWER_URGENT_MIN = 5
    const val POWER_URGENT_MAX = 50
    const val MAX_INCLINE_ADJ_MIN = 1.0
    const val MAX_INCLINE_ADJ_MAX = 10.0

    const val CALC_HR_EMA_MIN = 0.01
    const val CALC_HR_EMA_MAX = 1.0
    const val CALC_HR_ARTIFACT_MIN = 0.0
    const val CALC_HR_ARTIFACT_MAX = 50.0
    const val MEDIAN_MIN = 3
    const val MEDIAN_MAX = 21
    const val DFA_WINDOW_MIN = 30
    const val DFA_WINDOW_MAX = 300
    const val DFA_ARTIFACT_MIN = 1.0
    const val DFA_ARTIFACT_MAX = 50.0
    const val DFA_EMA_MIN = 0.05
    const val DFA_EMA_MAX = 1.0
    const val CHART_ZOOM_MIN = 1
    const val CHART_ZOOM_MAX = 60

    private val UNIT_SUFFIX = Regex(
        """\s*(km/h|kph|mph|bpm|watts|watt|min|mins|minutes|minute|%|s|w)\s*$"""
    )

    fun degreeOptions(): List<Int> = (DEGREE_MIN..DEGREE_MAX).toList()

    fun inclineAdjustmentOptions(): List<Double> =
        steppedOptions(INCLINE_ADJUSTMENT_MIN, INCLINE_ADJUSTMENT_MAX, INCLINE_ADJUSTMENT_STEP)

    fun hrTrendThresholdOptions(): List<Double> =
        (HR_TREND_THRESHOLD_MIN.toInt()..HR_TREND_THRESHOLD_MAX.toInt()).map { it.toDouble() }

    fun autoInclineAdjOptions(): List<Double> =
        steppedOptions(INCLINE_ADJ_MIN, INCLINE_ADJ_MAX, INCLINE_ADJ_STEP)

    fun oddMedianOptions(): List<Int> = (MEDIAN_MIN..MEDIAN_MAX step 2).toList()

    fun isOddMedian(value: Int): Boolean =
        value in MEDIAN_MIN..MEDIAN_MAX && value % 2 != 0

    fun formatInt(value: Int): String = value.toString()

    fun formatDecimal(value: Double, decimals: Int): String =
        String.format(Locale.US, "%.${decimals}f", value)

    fun formatSlope(value: Double): String = formatDecimal(value, 3)

    fun formatOffset(interceptKph: Double, system: UnitSystem): String =
        formatDecimal(Units.linearInterceptToDisplay(interceptKph, system), 2)

    fun formatSpeed(kph: Double, system: UnitSystem): String {
        val decimals = if (Units.isImperial(system)) 2 else 1
        return formatDecimal(Units.toDisplaySpeed(kph, system), decimals)
    }

    fun formatIncline(percent: Double): String = formatDecimal(percent, 1)

    /**
     * Parse a decimal in the same units as [formattedCurrent] / [current].
     * Matching unedited text keeps [current] even when it sits outside [min, max].
     */
    fun parseDecimal(
        text: String,
        formattedCurrent: String,
        current: Double,
        min: Double,
        max: Double
    ): Result {
        if (isUnedited(text, formattedCurrent)) return Result.Ok(current)
        val parsed = parseFinite(text) ?: return parseFailure(text)
        val (lo, hi) = expandedBounds(min, max, current)
        if (parsed < lo - 1e-12 || parsed > hi + 1e-12) return Result.Err(Error.OUT_OF_RANGE)
        return Result.Ok(parsed)
    }

    fun parseInt(
        text: String,
        formattedCurrent: String,
        current: Int,
        min: Int,
        max: Int
    ): Result {
        if (isUnedited(text, formattedCurrent)) return Result.Ok(current.toDouble())
        val parsed = parseFinite(text) ?: return parseFailure(text)
        if (!isWholeNumber(parsed)) return Result.Err(Error.NOT_INTEGER)
        val value = round(parsed).toInt()
        val lo = minOf(min, current)
        val hi = maxOf(max, current)
        if (value < lo || value > hi) return Result.Err(Error.OUT_OF_RANGE)
        return Result.Ok(value.toDouble())
    }

    fun parseOddMedian(
        text: String,
        formattedCurrent: String,
        current: Int
    ): Result {
        val parsed = parseInt(text, formattedCurrent, current, MEDIAN_MIN, MEDIAN_MAX)
        if (parsed is Result.Err) return parsed
        val value = (parsed as Result.Ok).value.toInt()
        if (value == current) return parsed
        if (!isOddMedian(value)) return Result.Err(Error.NOT_ODD)
        return parsed
    }

    /**
     * Display-unit speed → km/h. Unedited imperial text keeps [currentKph].
     * Bounds are the old spinner km/h range, expanded to include [currentKph].
     */
    fun parseSpeedKph(
        text: String,
        formattedCurrent: String,
        currentKph: Double,
        minKph: Double,
        maxKph: Double,
        system: UnitSystem
    ): Result {
        if (isUnedited(text, formattedCurrent)) return Result.Ok(currentKph)
        val parsed = parseFinite(text) ?: return parseFailure(text)
        endpointCanonical(parsed, formatSpeed(minKph, system), minKph)?.let { return Result.Ok(it) }
        endpointCanonical(parsed, formatSpeed(maxKph, system), maxKph)?.let { return Result.Ok(it) }
        val kph = Units.displaySpeedToKph(parsed, system)
        if (!kph.isFinite()) return Result.Err(Error.NOT_FINITE)
        val (lo, hi) = expandedBounds(minKph, maxKph, currentKph)
        if (kph < lo - 1e-9 || kph > hi + 1e-9) return Result.Err(Error.OUT_OF_RANGE)
        return Result.Ok(kph)
    }

    /** Signed offset in the user's speed unit → km/h intercept. */
    fun parseOffsetKph(
        text: String,
        formattedCurrent: String,
        currentKph: Double,
        system: UnitSystem
    ): Result {
        if (isUnedited(text, formattedCurrent)) return Result.Ok(currentKph)
        val parsed = parseFinite(text) ?: return parseFailure(text)
        val minKph = Units.CALIBRATION_INTERCEPT_MIN_KPH
        val maxKph = Units.CALIBRATION_INTERCEPT_MAX_KPH
        endpointCanonical(parsed, formatOffset(minKph, system), minKph)?.let { return Result.Ok(it) }
        endpointCanonical(parsed, formatOffset(maxKph, system), maxKph)?.let { return Result.Ok(it) }
        val kph = Units.linearInterceptFromDisplay(parsed, system)
        if (!kph.isFinite()) return Result.Err(Error.NOT_FINITE)
        val (lo, hi) = expandedBounds(minKph, maxKph, currentKph)
        if (kph < lo - 1e-9 || kph > hi + 1e-9) return Result.Err(Error.OUT_OF_RANGE)
        return Result.Ok(kph)
    }

    fun parseSlope(
        text: String,
        formattedCurrent: String,
        current: Double
    ): Result = parseDecimal(text, formattedCurrent, current, SLOPE_MIN, SLOPE_MAX)

    fun normalize(text: String): String {
        var value = text.trim().lowercase(Locale.US).replace(',', '.')
        value = UNIT_SUFFIX.replace(value, "").trim()
        return value
    }

    private fun isUnedited(text: String, formattedCurrent: String): Boolean {
        val typed = normalize(text)
        val shown = normalize(formattedCurrent)
        return typed.isNotEmpty() && typed == shown
    }

    private fun parseFinite(text: String): Double? {
        val raw = normalize(text)
        if (raw.isEmpty() || isNonFiniteToken(raw)) return null
        val parsed = raw.toDoubleOrNull() ?: return null
        if (!parsed.isFinite()) return null
        return parsed
    }

    private fun parseFailure(text: String): Result.Err {
        val raw = normalize(text)
        if (raw.isEmpty()) return Result.Err(Error.BLANK)
        if (isNonFiniteToken(raw)) return Result.Err(Error.NOT_FINITE)
        val parsed = raw.toDoubleOrNull()
        if (parsed != null && !parsed.isFinite()) return Result.Err(Error.NOT_FINITE)
        return Result.Err(Error.NOT_NUMERIC)
    }

    private fun isNonFiniteToken(raw: String): Boolean {
        val token = raw.removePrefix("+").removePrefix("-")
        return token == "nan" || token == "infinity" || token == "inf"
    }

    private fun expandedBounds(min: Double, max: Double, current: Double): Pair<Double, Double> =
        minOf(min, current) to maxOf(max, current)

    private fun isWholeNumber(value: Double): Boolean =
        abs(value - round(value)) < 1e-9

    /**
     * Typing the rounded display of a canonical endpoint keeps that endpoint.
     * 5 km/h formats as 3.11 mph; converting 3.11 mph back is slightly over 5.
     */
    private fun endpointCanonical(typedDisplay: Double, formattedEndpoint: String, canonical: Double): Double? {
        val endpointDisplay = formattedEndpoint.toDoubleOrNull() ?: return null
        return if (abs(typedDisplay - endpointDisplay) < 1e-12) canonical else null
    }

    private fun steppedOptions(min: Double, max: Double, step: Double): List<Double> {
        val values = ArrayList<Double>()
        var current = min
        while (current <= max + 1e-9) {
            values.add(round(current * 10.0) / 10.0)
            current += step
        }
        return values
    }
}
