package io.github.avikulin.thud.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Settings number fields: parsing, bounds, unit conversion, and odd-only medians.
 */
class SettingsNumberInputTest {

    @Test
    fun rejectsBlankNonNumericNanAndInfinity() {
        assertEquals(
            SettingsNumberInput.Error.BLANK,
            err(SettingsNumberInput.parseDecimal("  ", "1.0", 1.0, 0.0, 2.0))
        )
        assertEquals(
            SettingsNumberInput.Error.NOT_NUMERIC,
            err(SettingsNumberInput.parseDecimal("abc", "1.0", 1.0, 0.0, 2.0))
        )
        assertEquals(
            SettingsNumberInput.Error.NOT_FINITE,
            err(SettingsNumberInput.parseDecimal("NaN", "1.0", 1.0, 0.0, 2.0))
        )
        assertEquals(
            SettingsNumberInput.Error.NOT_FINITE,
            err(SettingsNumberInput.parseDecimal("nan", "1.0", 1.0, 0.0, 2.0))
        )
        assertEquals(
            SettingsNumberInput.Error.NOT_FINITE,
            err(SettingsNumberInput.parseDecimal("Infinity", "1.0", 1.0, 0.0, 2.0))
        )
        assertEquals(
            SettingsNumberInput.Error.NOT_FINITE,
            err(SettingsNumberInput.parseDecimal("-Infinity", "1.0", 1.0, 0.0, 2.0))
        )
        assertEquals(
            SettingsNumberInput.Error.BLANK,
            err(SettingsNumberInput.parseInt("", "30", 30, 5, 90))
        )
    }

    @Test
    fun keepsSameBoundsAndDoesNotClamp() {
        assertEquals(
            5.0,
            ok(SettingsNumberInput.parseInt("5", "30", 30, 5, 90)),
            0.0
        )
        assertEquals(
            90.0,
            ok(SettingsNumberInput.parseInt("90", "30", 30, 5, 90)),
            0.0
        )
        assertEquals(
            SettingsNumberInput.Error.OUT_OF_RANGE,
            err(SettingsNumberInput.parseInt("4", "30", 30, 5, 90))
        )
        assertEquals(
            SettingsNumberInput.Error.OUT_OF_RANGE,
            err(SettingsNumberInput.parseInt("91", "30", 30, 5, 90))
        )
        assertEquals(
            SettingsNumberInput.Error.OUT_OF_RANGE,
            err(SettingsNumberInput.parseSlope("0.49", "1.000", 1.0))
        )
        assertEquals(
            SettingsNumberInput.Error.OUT_OF_RANGE,
            err(SettingsNumberInput.parseSlope("1.51", "1.000", 1.0))
        )
        assertEquals(0.50, ok(SettingsNumberInput.parseSlope("0.50", "1.000", 1.0)), 0.0)
        assertEquals(1.50, ok(SettingsNumberInput.parseSlope("1.50", "1.000", 1.0)), 0.0)
    }

    @Test
    fun uneditedOutOfRangeStoredValueIsKept() {
        assertEquals(
            3.0,
            ok(SettingsNumberInput.parseInt("3", "3", 3, 5, 90)),
            0.0
        )
        assertEquals(
            SettingsNumberInput.Error.OUT_OF_RANGE,
            err(SettingsNumberInput.parseInt("2", "3", 3, 5, 90))
        )
        assertEquals(
            4.0,
            ok(SettingsNumberInput.parseInt("4", "3", 3, 5, 90)),
            0.0
        )
    }

    @Test
    fun commaDecimalAndUnitSuffixAreAccepted() {
        assertEquals(
            1.25,
            ok(SettingsNumberInput.parseDecimal("1,25", "1.00", 1.0, 0.5, 1.5)),
            1e-12
        )
        assertEquals(
            12.0,
            ok(SettingsNumberInput.parseInt("12 s", "30", 30, 5, 60)),
            0.0
        )
        assertEquals(
            0.0,
            ok(SettingsNumberInput.parseDecimal("0%", "20", 20.0, 0.0, 50.0)),
            0.0
        )
    }

    @Test
    fun integerFieldsRejectFractions() {
        assertEquals(
            SettingsNumberInput.Error.NOT_INTEGER,
            err(SettingsNumberInput.parseInt("12.5", "12", 12, 5, 90))
        )
        assertEquals(
            12.0,
            ok(SettingsNumberInput.parseInt("12.0", "12", 12, 5, 90)),
            0.0
        )
    }

    @Test
    fun oddMedianAcceptsOddsAndRejectsEvens() {
        assertEquals(listOf(3, 5, 7, 9, 11, 13, 15, 17, 19, 21), SettingsNumberInput.oddMedianOptions())
        assertTrue(SettingsNumberInput.isOddMedian(11))
        assertFalse(SettingsNumberInput.isOddMedian(10))
        assertFalse(SettingsNumberInput.isOddMedian(1))
        assertFalse(SettingsNumberInput.isOddMedian(23))
        assertEquals(
            11.0,
            ok(SettingsNumberInput.parseOddMedian("11", "11", 11)),
            0.0
        )
        assertEquals(
            SettingsNumberInput.Error.NOT_ODD,
            err(SettingsNumberInput.parseOddMedian("10", "11", 11))
        )
        assertEquals(
            SettingsNumberInput.Error.OUT_OF_RANGE,
            err(SettingsNumberInput.parseOddMedian("23", "11", 11))
        )
        // Already-stored even median can be kept until the user changes it.
        assertEquals(
            10.0,
            ok(SettingsNumberInput.parseOddMedian("10", "10", 10)),
            0.0
        )
    }

    @Test
    fun uneditedImperialSpeedKeepsCanonicalKph() {
        val kph = 0.1
        val shown = SettingsNumberInput.formatSpeed(kph, UnitSystem.IMPERIAL)
        assertEquals("0.06", shown)
        assertEquals(
            kph,
            ok(
                SettingsNumberInput.parseSpeedKph(
                    shown, shown, kph,
                    SettingsNumberInput.SPEED_ADJ_MIN_KPH,
                    SettingsNumberInput.SPEED_ADJ_MAX_KPH,
                    UnitSystem.IMPERIAL
                )
            ),
            0.0
        )
        // Display rounding of 0.1 km/h is 0.06 mph, which is below 0.1 km/h.
        // Unedited text must not be flagged out of range.
        val converted = Units.displaySpeedToKph(0.06, UnitSystem.IMPERIAL)
        assertTrue(converted < SettingsNumberInput.SPEED_ADJ_MIN_KPH)
    }

    @Test
    fun typedImperialSpeedConvertsToKphAndHonorsBounds() {
        val parsed = ok(
            SettingsNumberInput.parseSpeedKph(
                "0.50 mph",
                SettingsNumberInput.formatSpeed(0.1, UnitSystem.IMPERIAL),
                0.1,
                SettingsNumberInput.SPEED_ADJ_MIN_KPH,
                SettingsNumberInput.SPEED_ADJ_MAX_KPH,
                UnitSystem.IMPERIAL
            )
        )
        assertEquals(Units.mphToKph(0.50), parsed, 1e-12)
        assertEquals(
            SettingsNumberInput.Error.OUT_OF_RANGE,
            err(
                SettingsNumberInput.parseSpeedKph(
                    "0.01",
                    "0.10",
                    0.1,
                    SettingsNumberInput.SPEED_ADJ_MIN_KPH,
                    SettingsNumberInput.SPEED_ADJ_MAX_KPH,
                    UnitSystem.METRIC
                )
            )
        )
    }

    @Test
    fun signedOffsetUsesDisplayUnitsAndKeepsUneditedKph() {
        val kph = -1.0
        val imperial = SettingsNumberInput.formatOffset(kph, UnitSystem.IMPERIAL)
        assertEquals(
            kph,
            ok(SettingsNumberInput.parseOffsetKph(imperial, imperial, kph, UnitSystem.IMPERIAL)),
            0.0
        )
        assertEquals(
            -2.0,
            ok(SettingsNumberInput.parseOffsetKph("-2.00", "0.00", 0.0, UnitSystem.METRIC)),
            0.0
        )
        assertEquals(
            SettingsNumberInput.Error.OUT_OF_RANGE,
            err(SettingsNumberInput.parseOffsetKph("-5.01", "0.00", 0.0, UnitSystem.METRIC))
        )
        assertEquals(
            SettingsNumberInput.Error.OUT_OF_RANGE,
            err(SettingsNumberInput.parseOffsetKph("5.01", "0.00", 0.0, UnitSystem.METRIC))
        )
        val shownMax = SettingsNumberInput.formatOffset(5.0, UnitSystem.IMPERIAL)
        assertEquals("3.11", shownMax)
        assertEquals(
            5.0,
            ok(
                SettingsNumberInput.parseOffsetKph(
                    shownMax,
                    "0.00",
                    0.0,
                    UnitSystem.IMPERIAL
                )
            ),
            0.0
        )
        assertEquals(
            SettingsNumberInput.Error.OUT_OF_RANGE,
            err(SettingsNumberInput.parseOffsetKph("3.12", "0.00", 0.0, UnitSystem.IMPERIAL))
        )
    }

    @Test
    fun typedImperialMinSpeedEndpointKeepsCanonicalMin() {
        val shownMin = SettingsNumberInput.formatSpeed(
            SettingsNumberInput.SPEED_ADJ_MIN_KPH,
            UnitSystem.IMPERIAL
        )
        assertEquals(
            SettingsNumberInput.SPEED_ADJ_MIN_KPH,
            ok(
                SettingsNumberInput.parseSpeedKph(
                    shownMin,
                    "0.50",
                    0.8,
                    SettingsNumberInput.SPEED_ADJ_MIN_KPH,
                    SettingsNumberInput.SPEED_ADJ_MAX_KPH,
                    UnitSystem.IMPERIAL
                )
            ),
            0.0
        )
    }

    @Test
    fun dropdownOptionListsMatchOldSpinnerSteps() {
        assertEquals(listOf(1, 2, 3), SettingsNumberInput.degreeOptions())
        assertEquals(listOf(0.0, 0.5, 1.0, 1.5, 2.0), SettingsNumberInput.inclineAdjustmentOptions())
        assertEquals(listOf(1.0, 2.0, 3.0, 4.0, 5.0), SettingsNumberInput.hrTrendThresholdOptions())
        assertEquals(listOf(0.5, 1.0, 1.5, 2.0), SettingsNumberInput.autoInclineAdjOptions())
    }

    @Test
    fun specialZeroMeaningsStayInRange() {
        assertEquals(
            0.0,
            ok(SettingsNumberInput.parseInt("0", "10", 10, 0, 60)),
            0.0
        )
        assertEquals(
            0.0,
            ok(SettingsNumberInput.parseDecimal("0", "20", 20.0, 0.0, 50.0)),
            0.0
        )
    }

    @Test
    fun lthrAndFtpBoundsMatchOldSpinners() {
        assertEquals(170.0, ok(SettingsNumberInput.parseInt("170", "170", 170, 120, 200)), 0.0)
        assertEquals(
            SettingsNumberInput.Error.OUT_OF_RANGE,
            err(SettingsNumberInput.parseInt("119", "170", 170, 120, 200))
        )
        assertEquals(
            SettingsNumberInput.Error.OUT_OF_RANGE,
            err(SettingsNumberInput.parseInt("401", "250", 250, 100, 400))
        )
        assertEquals(100.0, ok(SettingsNumberInput.parseInt("100", "250", 250, 100, 400)), 0.0)
    }

    private fun ok(result: SettingsNumberInput.Result): Double {
        assertTrue("expected Ok, got $result", result is SettingsNumberInput.Result.Ok)
        return (result as SettingsNumberInput.Result.Ok).value
    }

    private fun err(result: SettingsNumberInput.Result): SettingsNumberInput.Error {
        assertTrue("expected Err, got $result", result is SettingsNumberInput.Result.Err)
        return (result as SettingsNumberInput.Result.Err).error
    }
}
