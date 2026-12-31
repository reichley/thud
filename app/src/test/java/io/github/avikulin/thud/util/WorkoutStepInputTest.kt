package io.github.avikulin.thud.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Typed workout-editor and controller fields: pace, duration, distance,
 * incline, repeat count, and remote speed/incline increments.
 *
 * Invalid text is rejected and the previous stored value is kept. Unedited
 * display text round-trips to the exact canonical km/h, meters, or percent.
 */
class WorkoutStepInputTest {

    private val metric = UnitSystem.METRIC
    private val imperial = UnitSystem.IMPERIAL

    // Default treadmill: 2–20 km/h → 30:00–3:00 /km, and the imperial equivalents.
    private val metricFastPace = Units.paceSecondsFromKph(20.0, metric) // 3:00
    private val metricSlowPace = Units.paceSecondsFromKph(2.0, metric)  // 30:00
    private val imperialFastPace = Units.paceSecondsFromKph(20.0, imperial)
    private val imperialSlowPace = Units.paceSecondsFromKph(2.0, imperial)

    @Test
    fun paceFormatsMatchUserProfileInput() {
        assertEquals("6:00", WorkoutStepInput.formatPace(10.0, metric))
        assertEquals("9:39", WorkoutStepInput.formatPace(10.0, imperial))
        assertEquals("--:--", WorkoutStepInput.formatPace(0.0, metric))
        assertEquals(UserProfileInput.formatPace(12.0, metric), WorkoutStepInput.formatPace(12.0, metric))
    }

    @Test
    fun uneditedPaceRoundTripsExactKph() {
        val samples = listOf(2.0, 8.0, 10.0, 12.0, 20.0)
        for (kph in samples) {
            for (system in listOf(metric, imperial)) {
                val shown = WorkoutStepInput.formatPace(kph, system)
                val parsed = WorkoutStepInput.parsePaceKph(
                    shown, system, kph,
                    Units.paceSecondsFromKph(20.0, system),
                    Units.paceSecondsFromKph(2.0, system)
                )
                assertEquals(kph, parsed.requireOk(), 0.0)
            }
        }
        assertEquals(
            10.0,
            WorkoutStepInput.parsePaceKph("9:39/mi", imperial, 10.0, imperialFastPace, imperialSlowPace).requireOk(),
            0.0
        )
        assertEquals(
            10.0,
            WorkoutStepInput.parsePaceKph("6:00 /km", metric, 10.0, metricFastPace, metricSlowPace).requireOk(),
            0.0
        )
    }

    @Test
    fun paceParsesMinutesAndSecondsInsideTreadmillRange() {
        assertEquals(
            12.0,
            WorkoutStepInput.parsePaceKph("5:00", metric, 10.0, metricFastPace, metricSlowPace).requireOk(),
            1e-12
        )
        assertEquals(
            Units.kphFromPaceSeconds(9 * 60 + 5, metric),
            WorkoutStepInput.parsePaceKph("9:05", metric, 10.0, metricFastPace, metricSlowPace).requireOk(),
            1e-12
        )
        assertEquals(
            Units.kphFromPaceSeconds(imperialFastPace, imperial),
            WorkoutStepInput.parsePaceKph(
                UserProfileInput.formatPace(20.0, imperial),
                imperial, 10.0, imperialFastPace, imperialSlowPace
            ).requireOk(),
            1e-9
        )
    }

    @Test
    fun restPaceKeepsZeroAndAllowsDashDisplay() {
        assertEquals(
            0.0,
            WorkoutStepInput.parsePaceKph("--:--", metric, 0.0, metricFastPace, metricSlowPace).requireOk(),
            0.0
        )
        assertEquals(
            0.0,
            WorkoutStepInput.parsePaceKph(" --:-- ", metric, 0.0, metricFastPace, metricSlowPace).requireOk(),
            0.0
        )
        // A moving step cannot be turned into rest by typing the dash display.
        assertTrue(
            WorkoutStepInput.parsePaceKph("--:--", metric, 10.0, metricFastPace, metricSlowPace) is WorkoutStepInput.Parse.Rejected
        )
    }

    @Test
    fun outOfRangePaceIsRejectedRatherThanClamped() {
        // 1:00 /km is faster than 20 km/h. Clamping would silently command max speed.
        val tooFast = WorkoutStepInput.parsePaceKph("1:00", metric, 10.0, metricFastPace, metricSlowPace)
        assertTrue(tooFast is WorkoutStepInput.Parse.Rejected)
        assertEquals(10.0, tooFast.kept(10.0), 0.0)

        val tooSlow = WorkoutStepInput.parsePaceKph("45:00", metric, 10.0, metricFastPace, metricSlowPace)
        assertTrue(tooSlow is WorkoutStepInput.Parse.Rejected)
        assertEquals(10.0, tooSlow.kept(10.0), 0.0)

        // Typo 3:00 vs 13:00 must not jump to the fast bound.
        val stored = WorkoutStepInput.parsePaceKph("13:00", metric, 8.0, metricFastPace, metricSlowPace).requireOk()
        val typo = WorkoutStepInput.parsePaceKph("3:00", metric, stored, metricFastPace, metricSlowPace)
        // 3:00 /km is exactly 20 km/h, which is inside the default range.
        assertEquals(20.0, typo.requireOk(), 1e-9)
        val fasterTypo = WorkoutStepInput.parsePaceKph("2:00", metric, stored, metricFastPace, metricSlowPace)
        assertTrue(fasterTypo is WorkoutStepInput.Parse.Rejected)
        assertEquals(stored, fasterTypo.kept(stored), 0.0)
    }

    @Test
    fun unreadablePaceIsRejected() {
        val current = 10.0
        for (text in listOf("", "   ", "abc", "9:60", "9:99", "1:09:39", "579", "NaN", "Infinity", "5:", ":30")) {
            val parsed = WorkoutStepInput.parsePaceKph(text, metric, current, metricFastPace, metricSlowPace)
            assertTrue("expected reject for '$text'", parsed is WorkoutStepInput.Parse.Rejected)
            assertEquals(current, parsed.kept(current), 0.0)
        }
    }

    @Test
    fun durationFormatsAndParsesMmSsAndHhMmSs() {
        assertEquals("0:10", WorkoutStepInput.formatDuration(10))
        assertEquals("5:00", WorkoutStepInput.formatDuration(300))
        assertEquals("1:30:00", WorkoutStepInput.formatDuration(5400))
        assertEquals("2:00:00", WorkoutStepInput.formatDuration(7200))

        assertEquals(10, WorkoutStepInput.parseDurationSeconds("0:10", 60).requireOk())
        assertEquals(300, WorkoutStepInput.parseDurationSeconds("5:00", 60).requireOk())
        assertEquals(300, WorkoutStepInput.parseDurationSeconds("05:00", 60).requireOk())
        assertEquals(5400, WorkoutStepInput.parseDurationSeconds("1:30:00", 60).requireOk())
        assertEquals(7200, WorkoutStepInput.parseDurationSeconds("2:00:00", 60).requireOk())
        assertEquals(90 * 60, WorkoutStepInput.parseDurationSeconds("90:00", 60).requireOk())
        assertEquals(60, WorkoutStepInput.parseDurationSeconds("1:00", 90).requireOk())
    }

    @Test
    fun uneditedDurationRoundTrips() {
        for (seconds in listOf(10, 60, 300, 3599, 3600, 5400, 7200)) {
            val shown = WorkoutStepInput.formatDuration(seconds)
            assertEquals(seconds, WorkoutStepInput.parseDurationSeconds(shown, seconds).requireOk())
        }
    }

    @Test
    fun durationRejectsOutOfRangeAndInvalidText() {
        assertTrue(WorkoutStepInput.parseDurationSeconds("0:09", 60) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseDurationSeconds("2:00:01", 60) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseDurationSeconds("3:00:00", 60) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseDurationSeconds("5:60", 60) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseDurationSeconds("1:60:00", 60) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseDurationSeconds("", 60) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseDurationSeconds("abc", 60) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseDurationSeconds("NaN", 60) is WorkoutStepInput.Parse.Rejected)
        assertEquals(60, WorkoutStepInput.parseDurationSeconds("nope", 60).kept(60))
    }

    @Test
    fun distanceFormatsWithExplicitUnits() {
        assertEquals("800 m", WorkoutStepInput.formatDistance(800, metric))
        assertEquals("1.5 km", WorkoutStepInput.formatDistance(1500, metric))
        assertEquals(
            String.format(java.util.Locale.US, "%.2f mi", Units.metersToMiles(1000.0)),
            WorkoutStepInput.formatDistance(1000, imperial)
        )
    }

    @Test
    fun uneditedDistanceRoundTripsExactMeters() {
        val samples = listOf(30, 500, 800, 1000, 1500, 1609, 5000, 50_000)
        for (meters in samples) {
            for (system in listOf(metric, imperial)) {
                val shown = WorkoutStepInput.formatDistance(meters, system)
                assertEquals(
                    meters,
                    WorkoutStepInput.parseDistanceMeters(shown, system, meters).requireOk()
                )
            }
        }
    }

    @Test
    fun distanceParsesMetricAndImperialUnits() {
        assertEquals(500, WorkoutStepInput.parseDistanceMeters("500 m", metric, 1000).requireOk())
        assertEquals(500, WorkoutStepInput.parseDistanceMeters("500m", metric, 1000).requireOk())
        assertEquals(1500, WorkoutStepInput.parseDistanceMeters("1.5 km", metric, 1000).requireOk())
        assertEquals(1500, WorkoutStepInput.parseDistanceMeters("1,5km", metric, 1000).requireOk())
        assertEquals(1000, WorkoutStepInput.parseDistanceMeters("1 km", metric, 800).requireOk())

        val mile = WorkoutStepInput.parseDistanceMeters("1.00 mi", imperial, 1000).requireOk()
        assertEquals(Units.milesToMeters(1.0).toInt(), mile)
        val fromBare = WorkoutStepInput.parseDistanceMeters("1.00", imperial, 1000).requireOk()
        assertEquals(mile, fromBare)
    }

    @Test
    fun distanceRejectsOutOfRangeAndInvalidText() {
        assertTrue(WorkoutStepInput.parseDistanceMeters("10 m", metric, 1000) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseDistanceMeters("51 km", metric, 1000) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseDistanceMeters("40 mi", imperial, 1000) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseDistanceMeters("", metric, 1000) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseDistanceMeters("abc", metric, 1000) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseDistanceMeters("NaN", imperial, 1000) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseDistanceMeters("Infinity mi", imperial, 1000) is WorkoutStepInput.Parse.Rejected)
        assertEquals(1000, WorkoutStepInput.parseDistanceMeters("nope", metric, 1000).kept(1000))
    }

    @Test
    fun inclineFormatsSignedDecimalAndParsesRangeAndIncrement() {
        assertEquals("1.0", WorkoutStepInput.formatIncline(1.0))
        assertEquals("-3.0", WorkoutStepInput.formatIncline(-3.0))
        assertEquals("0.0", WorkoutStepInput.formatIncline(0.0))

        assertEquals(1.5, WorkoutStepInput.parseIncline("1.5", 1.0, -3.0, 15.0, 0.5).requireOk(), 0.0)
        assertEquals(-1.5, WorkoutStepInput.parseIncline("-1.5%", 0.0, -3.0, 15.0, 0.5).requireOk(), 0.0)
        assertEquals(0.0, WorkoutStepInput.parseIncline("0", 1.0, -3.0, 15.0, 0.5).requireOk(), 0.0)
        assertEquals(1.5, WorkoutStepInput.parseIncline("1,5", 1.0, -3.0, 15.0, 0.5).requireOk(), 0.0)
    }

    @Test
    fun uneditedInclineRoundTripsExactPercent() {
        for (value in listOf(-3.0, -0.5, 0.0, 1.0, 1.5, 15.0)) {
            val shown = WorkoutStepInput.formatIncline(value)
            assertEquals(value, WorkoutStepInput.parseIncline(shown, value, -3.0, 15.0, 0.5).requireOk(), 0.0)
        }
        // Stored 1.0 displayed as 1.0 must not rewrite a more precise stored value
        // if the field still shows the formatted text.
        assertEquals(1.04, WorkoutStepInput.parseIncline("1.0", 1.04, -3.0, 15.0, 0.5).requireOk(), 0.0)
    }

    @Test
    fun inclineRejectsOutOfRangeOffIncrementAndInvalidText() {
        assertTrue(WorkoutStepInput.parseIncline("16.0", 1.0, -3.0, 15.0, 0.5) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseIncline("-3.5", 1.0, -3.0, 15.0, 0.5) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseIncline("1.3", 1.0, -3.0, 15.0, 0.5) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseIncline("", 1.0, -3.0, 15.0, 0.5) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseIncline("abc", 1.0, -3.0, 15.0, 0.5) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseIncline("NaN", 1.0, -3.0, 15.0, 0.5) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseIncline("Infinity", 1.0, -3.0, 15.0, 0.5) is WorkoutStepInput.Parse.Rejected)
        assertEquals(1.0, WorkoutStepInput.parseIncline("nope", 1.0, -3.0, 15.0, 0.5).kept(1.0), 0.0)
    }

    @Test
    fun repeatCountParsesWholeNumbersInRange() {
        assertEquals("4", WorkoutStepInput.formatRepeat(4))
        assertEquals(2, WorkoutStepInput.parseRepeat("2", 4).requireOk())
        assertEquals(100, WorkoutStepInput.parseRepeat("100", 4).requireOk())
        assertEquals(4, WorkoutStepInput.parseRepeat("4", 4).requireOk())
        assertTrue(WorkoutStepInput.parseRepeat("1", 4) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseRepeat("101", 4) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseRepeat("2.5", 4) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseRepeat("", 4) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseRepeat("abc", 4) is WorkoutStepInput.Parse.Rejected)
        assertEquals(4, WorkoutStepInput.parseRepeat("nope", 4).kept(4))
    }

    @Test
    fun speedIncrementRoundTripsAndConvertsDisplayUnits() {
        val storedKph = Units.displaySpeedToKph(0.5, metric)
        assertEquals("0.5", WorkoutStepInput.formatSpeedIncrement(storedKph, metric))
        assertEquals(
            storedKph,
            WorkoutStepInput.parseSpeedIncrementKph("0.5", metric, storedKph).requireOk(),
            0.0
        )

        val imperialStored = Units.displaySpeedToKph(0.5, imperial)
        val shown = WorkoutStepInput.formatSpeedIncrement(imperialStored, imperial)
        assertEquals(
            imperialStored,
            WorkoutStepInput.parseSpeedIncrementKph(shown, imperial, imperialStored).requireOk(),
            0.0
        )
        assertEquals(
            Units.displaySpeedToKph(1.0, imperial),
            WorkoutStepInput.parseSpeedIncrementKph("1.0 mph", imperial, imperialStored).requireOk(),
            1e-12
        )
        assertEquals(
            0.1,
            Units.toDisplaySpeed(
                WorkoutStepInput.parseSpeedIncrementKph("0.1", metric, storedKph).requireOk(),
                metric
            ),
            1e-12
        )
        assertEquals(
            2.0,
            Units.toDisplaySpeed(
                WorkoutStepInput.parseSpeedIncrementKph("2.0", metric, storedKph).requireOk(),
                metric
            ),
            1e-12
        )
    }

    @Test
    fun speedIncrementRejectsOutOfRangeAndInvalidText() {
        val current = 0.5
        assertTrue(WorkoutStepInput.parseSpeedIncrementKph("0.05", metric, current) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseSpeedIncrementKph("2.1", metric, current) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseSpeedIncrementKph("", metric, current) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseSpeedIncrementKph("abc", metric, current) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseSpeedIncrementKph("NaN", metric, current) is WorkoutStepInput.Parse.Rejected)
        assertEquals(current, WorkoutStepInput.parseSpeedIncrementKph("nope", metric, current).kept(current), 0.0)
    }

    @Test
    fun inclineIncrementParsesRange() {
        assertEquals("0.5", WorkoutStepInput.formatInclineIncrement(0.5))
        assertEquals(0.5, WorkoutStepInput.parseInclineIncrement("0.5", 1.0).requireOk(), 0.0)
        assertEquals(5.0, WorkoutStepInput.parseInclineIncrement("5.0%", 1.0).requireOk(), 0.0)
        assertEquals(1.5, WorkoutStepInput.parseInclineIncrement("1,5", 1.0).requireOk(), 0.0)
        assertTrue(WorkoutStepInput.parseInclineIncrement("0.4", 1.0) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseInclineIncrement("5.1", 1.0) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseInclineIncrement("", 1.0) is WorkoutStepInput.Parse.Rejected)
        assertTrue(WorkoutStepInput.parseInclineIncrement("NaN", 1.0) is WorkoutStepInput.Parse.Rejected)
        assertEquals(1.0, WorkoutStepInput.parseInclineIncrement("nope", 1.0).kept(1.0), 0.0)
    }

    private fun <T> WorkoutStepInput.Parse<T>.requireOk(): T {
        assertTrue("expected Ok, got $this", this is WorkoutStepInput.Parse.Ok)
        return (this as WorkoutStepInput.Parse.Ok).value
    }

    private fun WorkoutStepInput.Parse<Double>.kept(current: Double): Double =
        if (this is WorkoutStepInput.Parse.Ok) value else current

    private fun WorkoutStepInput.Parse<Int>.kept(current: Int): Int =
        if (this is WorkoutStepInput.Parse.Ok) value else current
}
