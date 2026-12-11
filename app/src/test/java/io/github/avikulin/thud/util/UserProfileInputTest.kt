package io.github.avikulin.thud.util

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Body Weight, Age, Resting HR, and LT-Pace text fields: formatting, parsing,
 * and the bounds the drag spinners used to enforce.
 */
class UserProfileInputTest {

    @Test
    fun weightFormatsOneDecimalInTheActiveUnit() {
        assertEquals("70.0", UserProfileInput.formatWeight(70.0, UnitSystem.METRIC))
        assertEquals("40.0", UserProfileInput.formatWeight(UserProfileInput.WEIGHT_MIN_KG, UnitSystem.METRIC))
        assertEquals("150.0", UserProfileInput.formatWeight(UserProfileInput.WEIGHT_MAX_KG, UnitSystem.METRIC))

        val pounds = UserProfileInput.formatWeight(70.0, UnitSystem.IMPERIAL)
        assertEquals("154.3", pounds)
        assertEquals(
            String.format(java.util.Locale.US, "%.1f", 70.0 / Units.KG_PER_LB),
            pounds
        )
    }

    @Test
    fun uneditedWeightRoundTripsExactKilogramsInBothUnits() {
        val samples = listOf(40.0, 70.0, 70.25, 150.0, 30.0, 180.0)
        for (kg in samples) {
            val imperial = UserProfileInput.formatWeight(kg, UnitSystem.IMPERIAL)
            val keptImperial = UserProfileInput.parseWeightKg(imperial, UnitSystem.IMPERIAL, kg)
            assertEquals(kg, keptImperial, 0.0)

            val metric = UserProfileInput.formatWeight(keptImperial, UnitSystem.METRIC)
            val keptMetric = UserProfileInput.parseWeightKg(metric, UnitSystem.METRIC, keptImperial)
            assertEquals(kg, keptMetric, 0.0)
        }
    }

    @Test
    fun weightAcceptsUnitSuffixCommaAndSameDisplayedTenth() {
        assertEquals(70.0, UserProfileInput.parseWeightKg("154.3 lb", UnitSystem.IMPERIAL, 70.0), 0.0)
        assertEquals(70.0, UserProfileInput.parseWeightKg("154.3lb", UnitSystem.IMPERIAL, 70.0), 0.0)
        // 70.04 kg displays as 70.0. Typing that tenth, with a comma or a unit, keeps 70.04.
        assertEquals(70.04, UserProfileInput.parseWeightKg("70,0 kg", UnitSystem.METRIC, 70.04), 0.0)
        assertEquals(70.5, UserProfileInput.parseWeightKg("70,5", UnitSystem.METRIC, 70.0), 1e-9)
        // 70.14 kg displays as 70.1. Typing that tenth must not snap to 70.1.
        assertEquals(
            70.14,
            UserProfileInput.parseWeightKg("70.1", UnitSystem.METRIC, 70.14),
            0.0
        )
        assertEquals(70.1, UserProfileInput.parseWeightKg("70.14", UnitSystem.METRIC, 70.0), 1e-9)
    }

    @Test
    fun editedImperialWeightUsesExactPound() {
        val kg = UserProfileInput.parseWeightKg("160.0", UnitSystem.IMPERIAL, 70.0)
        assertEquals(160.0 * Units.KG_PER_LB, kg, 1e-9)
        assertEquals(160.0 * Units.KG_PER_LB, UserProfileInput.parseWeightKg("160 lbs", UnitSystem.IMPERIAL, 70.0), 1e-9)

        // Formatting the edited value and reading it back keeps that edit.
        val shown = UserProfileInput.formatWeight(kg, UnitSystem.METRIC)
        assertEquals(kg, UserProfileInput.parseWeightKg(shown, UnitSystem.METRIC, kg), 0.0)
    }

    @Test
    fun weightClampsToSpinnerBoundsAndKeepsStoredOutliers() {
        assertEquals(
            UserProfileInput.WEIGHT_MIN_KG,
            UserProfileInput.parseWeightKg("10", UnitSystem.METRIC, 70.0),
            1e-9
        )
        assertEquals(
            UserProfileInput.WEIGHT_MAX_KG,
            UserProfileInput.parseWeightKg("500", UnitSystem.METRIC, 70.0),
            1e-9
        )
        assertEquals(
            UserProfileInput.WEIGHT_MIN_KG,
            UserProfileInput.parseWeightKg("10 lb", UnitSystem.IMPERIAL, 70.0),
            1e-6
        )

        // 30 kg is below the spinner minimum, so the control can hold it but not go lower.
        assertEquals(30.0, UserProfileInput.parseWeightKg("30.0", UnitSystem.METRIC, 30.0), 0.0)
        assertEquals(30.0, UserProfileInput.parseWeightKg("10", UnitSystem.METRIC, 30.0), 1e-9)
        // 180 kg is above the maximum. A normal in-range edit is still accepted.
        assertEquals(50.0, UserProfileInput.parseWeightKg("50", UnitSystem.METRIC, 180.0), 1e-9)
        assertEquals(180.0, UserProfileInput.parseWeightKg("200", UnitSystem.METRIC, 180.0), 1e-9)
    }

    @Test
    fun unreadableWeightKeepsCurrentKilograms() {
        assertEquals(70.0, UserProfileInput.parseWeightKg("", UnitSystem.METRIC, 70.0), 0.0)
        assertEquals(70.0, UserProfileInput.parseWeightKg("   ", UnitSystem.METRIC, 70.0), 0.0)
        assertEquals(70.0, UserProfileInput.parseWeightKg("abc", UnitSystem.METRIC, 70.0), 0.0)
        assertEquals(70.0, UserProfileInput.parseWeightKg("kg", UnitSystem.METRIC, 70.0), 0.0)
        assertEquals(72.5, UserProfileInput.parseWeightKg("NaN", UnitSystem.METRIC, 72.5), 0.0)
    }

    @Test
    fun ageFormatsAndClampsToEighteenThroughEighty() {
        assertEquals("35", UserProfileInput.formatAge(35))
        assertEquals("18", UserProfileInput.formatAge(10))
        assertEquals("80", UserProfileInput.formatAge(99))

        assertEquals(35, UserProfileInput.parseAge("35", 40))
        assertEquals(35, UserProfileInput.parseAge(" 35 ", 40))
        assertEquals(UserProfileInput.AGE_MIN, UserProfileInput.parseAge("17", 35))
        assertEquals(UserProfileInput.AGE_MIN, UserProfileInput.parseAge("-5", 35))
        assertEquals(UserProfileInput.AGE_MAX, UserProfileInput.parseAge("81", 35))
        assertEquals(UserProfileInput.AGE_MAX, UserProfileInput.parseAge("200", 35))
        assertEquals(35, UserProfileInput.parseAge("", 35))
        assertEquals(35, UserProfileInput.parseAge("abc", 35))
        assertEquals(35, UserProfileInput.parseAge("35.5", 35))
        // Unreadable text falls back to the clamped stored age, which is what the spinner showed.
        assertEquals(UserProfileInput.AGE_MAX, UserProfileInput.parseAge("nope", 90))
        assertEquals(UserProfileInput.AGE_MIN, UserProfileInput.parseAge("18", 10))
    }

    @Test
    fun heartRateFormatsAndClampsToThirtyThroughOneHundred() {
        assertEquals("60", UserProfileInput.formatHeartRate(60))
        assertEquals("30", UserProfileInput.formatHeartRate(10))
        assertEquals("100", UserProfileInput.formatHeartRate(180))

        assertEquals(60, UserProfileInput.parseHeartRate("60", 55))
        assertEquals(60, UserProfileInput.parseHeartRate("60bpm", 55))
        assertEquals(60, UserProfileInput.parseHeartRate("60 BPM", 55))
        assertEquals(60, UserProfileInput.parseHeartRate("60 bpm", 55))
        assertEquals(UserProfileInput.HR_REST_MIN, UserProfileInput.parseHeartRate("10", 60))
        assertEquals(UserProfileInput.HR_REST_MIN, UserProfileInput.parseHeartRate("0", 60))
        assertEquals(UserProfileInput.HR_REST_MAX, UserProfileInput.parseHeartRate("180", 60))
        assertEquals(UserProfileInput.HR_REST_MAX, UserProfileInput.parseHeartRate("101", 60))
        assertEquals(60, UserProfileInput.parseHeartRate("", 60))
        assertEquals(60, UserProfileInput.parseHeartRate("60.5", 60))
        assertEquals(60, UserProfileInput.parseHeartRate("bpm", 60))
        assertEquals(UserProfileInput.HR_REST_MAX, UserProfileInput.parseHeartRate("fast", 140))
    }

    @Test
    fun paceFormatsMatchMetricAndImperialPhoto() {
        // 10 km/h is 6:00 /km and 9:39 /mi (the LT-Pace shown on the console).
        assertEquals("6:00", UserProfileInput.formatPace(10.0, UnitSystem.METRIC))
        assertEquals("9:39", UserProfileInput.formatPace(10.0, UnitSystem.IMPERIAL))
        assertEquals("--:--", UserProfileInput.formatPace(0.0, UnitSystem.METRIC))
        assertEquals("5:00", UserProfileInput.formatPace(12.0, UnitSystem.METRIC))
        assertEquals("3:00", UserProfileInput.formatPace(UserProfileInput.PACE_FAST_KPH, UnitSystem.METRIC))
        assertEquals("10:00", UserProfileInput.formatPace(UserProfileInput.PACE_SLOW_KPH, UnitSystem.METRIC))
    }

    @Test
    fun uneditedPaceRoundTripsExactKph() {
        val samples = listOf(6.0, 10.0, 12.0, 20.0, 4.0, 25.0)
        for (kph in samples) {
            for (system in listOf(UnitSystem.METRIC, UnitSystem.IMPERIAL)) {
                val shown = UserProfileInput.formatPace(kph, system)
                assertEquals(kph, UserProfileInput.parsePaceKph(shown, system, kph), 0.0)
            }
        }
        assertEquals(10.0, UserProfileInput.parsePaceKph("9:39/mi", UnitSystem.IMPERIAL, 10.0), 0.0)
        assertEquals(10.0, UserProfileInput.parsePaceKph("9:39 /mi", UnitSystem.IMPERIAL, 10.0), 0.0)
        assertEquals(10.0, UserProfileInput.parsePaceKph("09:39", UnitSystem.IMPERIAL, 10.0), 0.0)
        assertEquals(10.0, UserProfileInput.parsePaceKph("6:00 /km", UnitSystem.METRIC, 10.0), 0.0)
        assertEquals(10.0, UserProfileInput.parsePaceKph("6 : 00", UnitSystem.METRIC, 10.0), 0.0)
    }

    @Test
    fun paceParsesMinutesAndSecondsAndClampsToSpinnerSpeeds() {
        assertEquals(12.0, UserProfileInput.parsePaceKph("5:00", UnitSystem.METRIC, 10.0), 1e-12)
        assertEquals(
            Units.kphFromPaceSeconds(9 * 60 + 5, UnitSystem.METRIC),
            UserProfileInput.parsePaceKph("9:05", UnitSystem.METRIC, 10.0),
            1e-12
        )
        assertEquals(
            Units.kphFromPaceSeconds(9 * 60 + 5, UnitSystem.METRIC),
            UserProfileInput.parsePaceKph("9:5", UnitSystem.METRIC, 10.0),
            1e-12
        )

        // Faster than 3:00 /km clamps to 20 km/h. Slower than 10:00 /km clamps to 6 km/h.
        assertEquals(UserProfileInput.PACE_FAST_KPH, UserProfileInput.parsePaceKph("1:00", UnitSystem.METRIC, 10.0), 1e-9)
        assertEquals(UserProfileInput.PACE_SLOW_KPH, UserProfileInput.parsePaceKph("30:00", UnitSystem.METRIC, 10.0), 1e-9)
        assertEquals(UserProfileInput.PACE_FAST_KPH, UserProfileInput.parsePaceKph("0:30", UnitSystem.METRIC, 10.0), 1e-9)
    }

    @Test
    fun storedPaceOutsideSpinnerRangeCanBeKeptButNotExceeded() {
        val slowKph = 4.0 // 15:00 /km, slower than the 6 km/h spinner end
        assertEquals("15:00", UserProfileInput.formatPace(slowKph, UnitSystem.METRIC))
        assertEquals(slowKph, UserProfileInput.parsePaceKph("15:00", UnitSystem.METRIC, slowKph), 0.0)
        assertEquals(slowKph, UserProfileInput.parsePaceKph("20:00", UnitSystem.METRIC, slowKph), 0.0)
        assertEquals(6.0, UserProfileInput.parsePaceKph("10:00", UnitSystem.METRIC, slowKph), 1e-9)

        val fastKph = 25.0 // 2:24 /km, faster than the 20 km/h spinner end
        assertEquals("2:24", UserProfileInput.formatPace(fastKph, UnitSystem.METRIC))
        assertEquals(fastKph, UserProfileInput.parsePaceKph("2:24", UnitSystem.METRIC, fastKph), 0.0)
        assertEquals(fastKph, UserProfileInput.parsePaceKph("1:00", UnitSystem.METRIC, fastKph), 0.0)
        assertEquals(20.0, UserProfileInput.parsePaceKph("3:00", UnitSystem.METRIC, fastKph), 1e-9)
    }

    @Test
    fun unreadablePaceKeepsCurrentKph() {
        assertEquals(10.0, UserProfileInput.parsePaceKph("", UnitSystem.METRIC, 10.0), 0.0)
        assertEquals(10.0, UserProfileInput.parsePaceKph("abc", UnitSystem.METRIC, 10.0), 0.0)
        assertEquals(10.0, UserProfileInput.parsePaceKph("9:60", UnitSystem.METRIC, 10.0), 0.0)
        assertEquals(10.0, UserProfileInput.parsePaceKph("9:99", UnitSystem.IMPERIAL, 10.0), 0.0)
        assertEquals(10.0, UserProfileInput.parsePaceKph("--:--", UnitSystem.METRIC, 10.0), 0.0)
        assertEquals(10.0, UserProfileInput.parsePaceKph("1:09:39", UnitSystem.METRIC, 10.0), 0.0)
        assertEquals(10.0, UserProfileInput.parsePaceKph("579", UnitSystem.IMPERIAL, 10.0), 0.0)
    }
}
