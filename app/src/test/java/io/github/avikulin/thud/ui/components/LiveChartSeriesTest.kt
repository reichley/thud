package io.github.avikulin.thud.ui.components

import io.github.avikulin.thud.data.model.WorkoutDataPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveChartSeriesTest {

    @Test
    fun powerLineRequiresStrydAndTheSavedToggle() {
        val togglesOn = LiveChartSeriesVisibility.Toggles(showPower = true)
        val togglesOff = LiveChartSeriesVisibility.Toggles(showPower = false)

        val connected = LiveChartSeriesVisibility.resolve(
            togglesOn,
            LiveChartSeriesVisibility.Sensors(strydConnected = true, tymewearConnected = false)
        )
        assertTrue(connected.showPower)
        assertTrue(connected.showPowerToggle)

        val disconnected = LiveChartSeriesVisibility.resolve(
            togglesOn,
            LiveChartSeriesVisibility.Sensors(strydConnected = false, tymewearConnected = false)
        )
        assertFalse(disconnected.showPower)
        assertFalse(disconnected.showPowerToggle)

        val toggledOff = LiveChartSeriesVisibility.resolve(
            togglesOff,
            LiveChartSeriesVisibility.Sensors(strydConnected = true, tymewearConnected = false)
        )
        assertFalse(toggledOff.showPower)
        assertTrue(toggledOff.showPowerToggle)
    }

    @Test
    fun minuteVentilationRequiresTymewearAndTheSavedToggle() {
        val togglesOn = LiveChartSeriesVisibility.Toggles(showMinuteVentilation = true)
        val togglesOff = LiveChartSeriesVisibility.Toggles(showMinuteVentilation = false)

        val connected = LiveChartSeriesVisibility.resolve(
            togglesOn,
            LiveChartSeriesVisibility.Sensors(strydConnected = false, tymewearConnected = true)
        )
        assertTrue(connected.showMinuteVentilation)
        assertTrue(connected.showMinuteVentilationToggle)

        val disconnected = LiveChartSeriesVisibility.resolve(
            togglesOn,
            LiveChartSeriesVisibility.Sensors(strydConnected = false, tymewearConnected = false)
        )
        assertFalse(disconnected.showMinuteVentilation)
        assertFalse(disconnected.showMinuteVentilationToggle)

        val toggledOff = LiveChartSeriesVisibility.resolve(
            togglesOff,
            LiveChartSeriesVisibility.Sensors(strydConnected = false, tymewearConnected = true)
        )
        assertFalse(toggledOff.showMinuteVentilation)
        assertTrue(toggledOff.showMinuteVentilationToggle)
    }

    @Test
    fun disconnectingASensorDoesNotClearTheSavedToggle() {
        val saved = LiveChartSeriesVisibility.Toggles(
            showSpeed = true,
            showIncline = false,
            showHr = true,
            showPower = true,
            showMinuteVentilation = true
        )
        val hidden = LiveChartSeriesVisibility.resolve(
            saved,
            LiveChartSeriesVisibility.Sensors(strydConnected = false, tymewearConnected = false)
        )
        assertFalse(hidden.showPower)
        assertFalse(hidden.showMinuteVentilation)
        assertTrue(hidden.showSpeed)
        assertFalse(hidden.showIncline)
        assertTrue(hidden.showHr)

        assertTrue(saved.showPower)
        assertTrue(saved.showMinuteVentilation)

        val restored = LiveChartSeriesVisibility.resolve(
            saved,
            LiveChartSeriesVisibility.Sensors(strydConnected = true, tymewearConnected = true)
        )
        assertTrue(restored.showPower)
        assertTrue(restored.showMinuteVentilation)
        assertFalse(restored.showIncline)
    }

    @Test
    fun sensorsDoNotGateSpeedInclineOrHeartRate() {
        val series = LiveChartSeriesVisibility.resolve(
            LiveChartSeriesVisibility.Toggles(showSpeed = true, showIncline = true, showHr = false),
            LiveChartSeriesVisibility.Sensors(strydConnected = false, tymewearConnected = false)
        )
        assertTrue(series.showSpeed)
        assertTrue(series.showIncline)
        assertFalse(series.showHr)
    }

    @Test
    fun emptyOrMissingVeSamplesUseTheRestingScale() {
        val empty = ChartVeScale.rangeFor(emptyList())
        assertEquals(ChartVeScale.INITIAL_MIN, empty.min, 0.0)
        assertEquals(ChartVeScale.INITIAL_MAX, empty.max, 0.0)

        val points = listOf(
            point(volume = 80.0, timestampTicks = -1L),
            point(volume = 0.0, timestampTicks = 10L),
            point(volume = Double.NaN, timestampTicks = 11L)
        )
        assertTrue(ChartVeScale.samples(points).isEmpty())
        val fallback = ChartVeScale.rangeFor(ChartVeScale.samples(points))
        assertEquals(0.0, fallback.min, 0.0)
        assertEquals(40.0, fallback.max, 0.0)
    }

    @Test
    fun restingVeRangeStaysTight() {
        val range = ChartVeScale.rangeFor(listOf(8.0, 12.0, 20.0))
        assertEquals(0.0, range.min, 0.0)
        assertEquals(30.0, range.max, 0.0)
        assertTrue(range.max - range.min >= ChartVeScale.MIN_SPAN)
        assertTrue(8.0 >= range.min && 20.0 <= range.max)
    }

    @Test
    fun runningVeRangeCoversTypicalEffort() {
        val range = ChartVeScale.rangeFor(listOf(45.0, 90.0, 160.0))
        assertEquals(40.0, range.min, 0.0)
        assertEquals(170.0, range.max, 0.0)
        assertTrue(45.0 >= range.min && 160.0 <= range.max)
    }

    @Test
    fun fullRestToRunWindowContainsBothEnds() {
        val values = listOf(10.0, 18.0, 45.0, 160.0)
        val range = ChartVeScale.rangeFor(values)
        assertEquals(0.0, range.min, 0.0)
        assertEquals(170.0, range.max, 0.0)
        values.forEach { value ->
            assertTrue(value >= range.min && value <= range.max)
        }
    }

    @Test
    fun veSamplesIgnorePointsWithoutATymewearTimestamp() {
        val points = listOf(
            point(volume = 12.0, timestampTicks = 4L),
            point(volume = 150.0, timestampTicks = -1L),
            point(volume = 48.0, timestampTicks = 9L)
        )
        assertEquals(listOf(12.0, 48.0), ChartVeScale.samples(points))
        val range = ChartVeScale.rangeFor(ChartVeScale.samples(points))
        assertEquals(0.0, range.min, 0.0)
        assertEquals(60.0, range.max, 0.0)
    }

    @Test
    fun tickStepMatchesRestingAndRunningSpans() {
        assertEquals(10, ChartVeScale.tickStep(0.0, 30.0))
        assertEquals(40, ChartVeScale.tickStep(40.0, 170.0))
        assertEquals(50, ChartVeScale.tickStep(0.0, 170.0))
    }

    private fun point(volume: Double, timestampTicks: Long): WorkoutDataPoint {
        return WorkoutDataPoint(
            timestampMs = 0L,
            elapsedMs = 0L,
            speedKph = 10.0,
            inclinePercent = 1.0,
            heartRateBpm = 140.0,
            distanceKm = 0.0,
            elevationGainM = 0.0,
            tymeTimestampTicks = timestampTicks,
            tymeMinuteVolume = volume
        )
    }
}
