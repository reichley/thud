package io.github.avikulin.thud.util

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Conversion, formatting, and the mph → km/h command → mph display round trip.
 * GlassOS is not involved: the command is the km/h value that would be sent.
 */
class UnitsTest {

    @After
    fun restoreMetric() {
        Units.current = UnitSystem.METRIC
    }

    @Test
    fun exactFactors() {
        assertEquals(1.609344, Units.KM_PER_MILE, 0.0)
        assertEquals(0.3048, Units.METERS_PER_FOOT, 0.0)
        assertEquals(1609.344, Units.METERS_PER_MILE, 0.0)
        assertEquals(1.0, Units.kphToMph(Units.KM_PER_MILE), 1e-12)
        assertEquals(1.0, Units.metersToFeet(Units.METERS_PER_FOOT), 1e-12)
        assertEquals(1.0, Units.metersToMiles(Units.METERS_PER_MILE), 1e-12)
    }

    @Test
    fun metricSpeedPaceAndDistanceAreUnchanged() {
        Units.current = UnitSystem.METRIC
        assertEquals(10.0, Units.toDisplaySpeed(10.0), 0.0)
        assertEquals(10.0, Units.displaySpeedToKph(10.0), 0.0)
        assertEquals(10.0, Units.commandKph(10.0, 1.6, 22.5), 0.0)
        assertEquals(300, Units.paceSecondsFromKph(12.0)) // 5:00 /km
        assertEquals(12.0, Units.kphFromPaceSeconds(300), 1e-12)
        assertEquals("5:00", Units.formatPaceFromSpeed(12.0))
        assertEquals("6:00", PaceConverter.formatPaceFromSpeed(10.0))
        assertEquals("1.5 km", Units.formatDistance(1500))
        assertEquals("800 m", Units.formatDistance(800))
        assertEquals("37m", Units.formatClimb(37.9))
        assertEquals("km/h", Units.speedUnitLabel())
        assertEquals("/km", Units.paceSuffix())
    }

    @Test
    fun sixMphCommandsExactKphAndDisplaysSix() {
        Units.current = UnitSystem.IMPERIAL
        val commandKph = Units.commandKph(6.0, 1.6, 22.5)
        assertEquals(6.0 * Units.KM_PER_MILE, commandKph, 0.0)
        assertEquals(9.656064, commandKph, 1e-12)

        val shown = Units.toDisplaySpeed(commandKph)
        assertEquals(6.0, shown, 1e-12)
        assertEquals("6.0", Units.formatSpeedOneDecimal(commandKph))

        // Switching the setting reformats the same command. It does not change it.
        Units.current = UnitSystem.METRIC
        assertEquals(9.656064, commandKph, 0.0)
        assertEquals("9.7", Units.formatSpeedOneDecimal(commandKph))
        Units.current = UnitSystem.IMPERIAL
        assertEquals("6.0", Units.formatSpeedOneDecimal(commandKph))
    }

    @Test
    fun speedIncrementRoundTripIsOneTenthMph() {
        Units.current = UnitSystem.IMPERIAL
        val deltaKph = Units.displayStepToKph(0.1)
        assertEquals(0.1 * Units.KM_PER_MILE, deltaKph, 1e-12)

        val beforeKph = 10.0
        val afterKph = beforeKph + deltaKph
        val shownDelta = Units.toDisplaySpeed(afterKph) - Units.toDisplaySpeed(beforeKph)
        assertEquals(0.1, shownDelta, 1e-12)
    }

    @Test
    fun paceRoundTripMinPerMile() {
        Units.current = UnitSystem.IMPERIAL
        // 6:00 /mile = 10 mph = 16.09344 km/h
        val kph = Units.kphFromPaceSeconds(360)
        assertEquals(10.0 * Units.KM_PER_MILE, kph, 1e-12)
        assertEquals(360, Units.paceSecondsFromKph(kph))
        assertEquals("6:00", Units.formatPaceFromSpeed(kph))
        assertEquals("10:00", Units.formatPaceFromSpeed(Units.mphToKph(6.0)))
    }

    @Test
    fun imperialDistanceAndClimb() {
        Units.current = UnitSystem.IMPERIAL
        assertEquals("1.00 mi", Units.formatDistance(1609))
        assertEquals("0.25 mi", Units.formatDistance(402)) // ~400 m is 0.25 mi
        assertEquals("3.11 mi", Units.formatDistance(5000))
        assertEquals("328 ft", Units.formatClimb(100.0))
        assertEquals("1 ft", Units.formatClimb(Units.METERS_PER_FOOT))
        assertEquals("0 ft", Units.formatClimb(Units.METERS_PER_FOOT - 0.0001))
        assertEquals("mi", Units.distanceUnitLabel())
        assertEquals(0.62, Units.floorHudDistance(1.0), 0.0) // 1.000 km floors to 0.62 mi
    }

    @Test
    fun presetsStayInsideConsoleRangeAndUseHalfUnitSteps() {
        val minKph = 1.6
        val maxKph = 22.5

        val metric = Units.presetSpeedsKph(minKph, maxKph, 0.5, UnitSystem.METRIC)
        assertEquals(2.0, metric.first(), 1e-12)
        assertEquals(22.5, metric.last(), 1e-12)
        assertTrue(metric.all { it in minKph..maxKph })
        assertEquals(0.5, metric[1] - metric[0], 1e-12)

        val imperial = Units.presetSpeedsKph(minKph, maxKph, 0.5, UnitSystem.IMPERIAL)
        assertTrue(imperial.isNotEmpty())
        assertTrue(imperial.all { it in minKph..maxKph })
        // 1.0 mph is the first half-mile step at or above 1.6 km/h
        assertEquals(Units.mphToKph(1.0), imperial.first(), 1e-12)
        assertEquals(Units.mphToKph(13.5), imperial.last(), 1e-9)
        assertTrue(imperial.any { kotlin.math.abs(it - Units.mphToKph(6.0)) < 1e-9 })

        // 20 mph is past this console's 22.5 km/h max, so the command clamps.
        assertEquals(22.5, Units.commandKph(20.0, minKph, maxKph, UnitSystem.IMPERIAL), 0.0)
    }

    @Test
    fun metricPresetGridMatchesHalfKphSteps() {
        val speeds = Units.presetSpeedsKph(1.6, 20.0, 0.5, UnitSystem.METRIC)
        assertEquals(2.0, speeds.first(), 0.0)
        assertEquals(20.0, speeds.last(), 0.0)
        assertEquals(37, speeds.size) // 2.0, 2.5, ... 20.0
        for (i in 1 until speeds.size) {
            assertEquals(0.5, speeds[i] - speeds[i - 1], 1e-12)
        }
    }

    @Test
    fun massRoundTripUsesExactPound() {
        assertEquals(0.45359237, Units.KG_PER_LB, 0.0)
        assertEquals(Units.KG_PER_LB, Units.lbToKg(1.0), 0.0)
        assertEquals(1.0, Units.kgToLb(Units.KG_PER_LB), 1e-12)
        assertEquals(1.0, Units.kgToLb(Units.lbToKg(1.0)), 1e-12)

        Units.current = UnitSystem.METRIC
        assertEquals(70.0, Units.toDisplayMass(70.0), 0.0)
        assertEquals(70.0, Units.displayMassToKg(70.0), 0.0)
        assertEquals("kg", Units.massUnitLabel())

        Units.current = UnitSystem.IMPERIAL
        val pounds = Units.toDisplayMass(70.0)
        assertEquals(70.0 / Units.KG_PER_LB, pounds, 1e-12)
        assertEquals(70.0, Units.displayMassToKg(pounds), 1e-9)
        assertEquals("lb", Units.massUnitLabel())
    }

    @Test
    fun metricSpeedQuantizeStaysOnTenthKph() {
        Units.current = UnitSystem.METRIC
        assertEquals(10.0, Units.quantizeToDisplayStep(10.04), 0.0)
        assertEquals(10.1, Units.quantizeToDisplayStep(10.05), 1e-12)
        assertEquals(10.0, Units.quantizeToDisplayStep(10.0), 0.0)
    }

    @Test
    fun imperialSpeedQuantizeIsExactTenthMph() {
        Units.current = UnitSystem.IMPERIAL
        val sixMph = Units.mphToKph(6.0)
        assertEquals(sixMph, Units.quantizeToDisplayStep(sixMph), 1e-12)

        val quantized = Units.quantizeToDisplayStep(10.0)
        val shown = Units.toDisplaySpeed(quantized)
        assertEquals(6.2, shown, 1e-12)
        // The command is the exact km/h of 6.2 mph, not a 0.1 km/h rounding of 10.
        assertEquals(6.2 * Units.KM_PER_MILE, quantized, 1e-12)

        val next = Units.quantizeToDisplayStep(quantized + Units.displayStepToKph(0.1))
        assertEquals(0.1, Units.toDisplaySpeed(next) - Units.toDisplaySpeed(quantized), 1e-12)
    }

    @Test
    fun freeRunStartSpeedIsOneMphOrThreeKphAndClamped() {
        assertEquals(3.0, Units.FREE_RUN_START_KPH, 0.0)
        assertEquals(1.0, Units.FREE_RUN_START_MPH, 0.0)

        val metric = Units.freeRunStartKph(UnitSystem.METRIC)
        assertEquals(3.0, metric, 0.0)
        assertEquals(3.0, Units.clampKph(metric, 1.6, 22.5), 0.0)

        val imperial = Units.freeRunStartKph(UnitSystem.IMPERIAL)
        assertEquals(1.0 * Units.KM_PER_MILE, imperial, 0.0)
        assertEquals(1.609344, imperial, 1e-12)
        assertEquals(imperial, Units.clampKph(imperial, 0.8, 22.5), 0.0)
        // A console whose range does not include 1.0 mph still wins.
        assertEquals(4.0, Units.clampKph(imperial, 4.0, 22.5), 0.0)
        assertEquals(1.0, Units.clampKph(imperial, 0.5, 1.0), 0.0)
    }

    @Test
    fun calibrationDisplayIsTheSamePhysicalFit() {
        val a = 0.92
        val b = 0.4
        val xKph = 12.0
        val yKph = a * xKph + b
        val xMph = Units.kphToMph(xKph)
        val bMph = Units.linearInterceptToDisplay(b, UnitSystem.IMPERIAL)
        val yMph = a * xMph + bMph
        assertEquals(Units.kphToMph(yKph), yMph, 1e-12)
        assertEquals(b, Units.linearInterceptFromDisplay(bMph, UnitSystem.IMPERIAL), 1e-12)
        val (minMph, maxMph) = Units.linearInterceptBounds(UnitSystem.IMPERIAL)
        assertEquals(Units.kphToMph(-5.0), minMph, 1e-12)
        assertEquals(Units.kphToMph(5.0), maxMph, 1e-12)

        val coefficients = doubleArrayOf(0.2, 0.95, 0.001, -0.00001, 0.5, 0.02)
        val sin = 0.03
        val polyKph = SpeedCalibrationManager.evaluatePolynomial(coefficients, xKph, sin)
        val displayCoeffs = Units.polynomialCoefficientsToDisplay(coefficients, UnitSystem.IMPERIAL)
        val polyMph = SpeedCalibrationManager.evaluatePolynomial(displayCoeffs, xMph, sin)
        assertEquals(Units.kphToMph(polyKph), polyMph, 1e-9)
        // C1 and C5 are unchanged; C0 and C4 are speed offsets.
        assertEquals(coefficients[1], displayCoeffs[1], 0.0)
        assertEquals(coefficients[5], displayCoeffs[5], 0.0)
        assertEquals(coefficients[0] / Units.KM_PER_MILE, displayCoeffs[0], 1e-12)
        assertEquals(coefficients[4] / Units.KM_PER_MILE, displayCoeffs[4], 1e-12)

        val metricCopy = Units.polynomialCoefficientsToDisplay(coefficients, UnitSystem.METRIC)
        assertEquals(coefficients[2], metricCopy[2], 0.0)
        assertEquals(coefficients[3], metricCopy[3], 0.0)
    }
}
