package io.github.avikulin.thud.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Workout-builder pace dropdown: option lists, off-grid display, and
 * pace → km/h conversion. Stored steps stay in km/h.
 */
class PaceDropdownOptionsTest {

    private val metric = UnitSystem.METRIC
    private val imperial = UnitSystem.IMPERIAL

    @Test
    fun imperialOptionsRunFromFourToTwentyFourInFifteenSecondSteps() {
        val seconds = PaceDropdownOptions.gridPaceSeconds(imperial)
        assertEquals(81, seconds.size)
        assertEquals(4 * 60, seconds.first())
        assertEquals(24 * 60, seconds.last())
        assertEquals("4:00", Units.formatPace(seconds.first()))
        assertEquals("24:00", Units.formatPace(seconds.last()))
        for (i in 1 until seconds.size) {
            assertEquals(15, seconds[i] - seconds[i - 1])
        }
        assertTrue(seconds.contains(9 * 60 + 45))
        assertFalse(seconds.contains(9 * 60 + 39))
    }

    @Test
    fun metricOptionsCoverTheSameSpeedsInTenSecondSteps() {
        // 4:00/mi ≈ 2:29/km and 24:00/mi ≈ 14:55/km, rounded outward to 2:30–15:00.
        // 10 s/km is the nearest round step to 15 s/mi (≈ 9.3 s/km).
        val seconds = PaceDropdownOptions.gridPaceSeconds(metric)
        assertEquals(76, seconds.size)
        assertEquals(2 * 60 + 30, seconds.first())
        assertEquals(15 * 60, seconds.last())
        assertEquals("2:30", Units.formatPace(seconds.first()))
        assertEquals("15:00", Units.formatPace(seconds.last()))
        for (i in 1 until seconds.size) {
            assertEquals(10, seconds[i] - seconds[i - 1])
        }
    }

    @Test
    fun gridLabelsMatchFormattedPace() {
        for (system in listOf(metric, imperial)) {
            val options = PaceDropdownOptions.options(system, currentKph = 10.0)
            val grid = options.filter { !it.preservesStoredKph }
            assertEquals(PaceDropdownOptions.gridPaceSeconds(system).size, grid.size)
            grid.forEach { option ->
                assertEquals(Units.formatPace(option.paceSeconds), option.label)
            }
        }
    }

    @Test
    fun selectingAGridPaceStoresCanonicalKph() {
        val imperialFour = PaceDropdownOptions.kphForPaceSeconds(4 * 60, imperial)
        assertEquals(15.0 * Units.KM_PER_MILE, imperialFour, 1e-12)
        assertEquals(240, Units.paceSecondsFromKph(imperialFour, imperial))

        val imperialEight = PaceDropdownOptions.kphForPaceSeconds(8 * 60, imperial)
        assertEquals(7.5 * Units.KM_PER_MILE, imperialEight, 1e-12)

        val imperialSlow = PaceDropdownOptions.kphForPaceSeconds(24 * 60, imperial)
        assertEquals(2.5 * Units.KM_PER_MILE, imperialSlow, 1e-12)

        val metricFive = PaceDropdownOptions.kphForPaceSeconds(5 * 60, metric)
        assertEquals(12.0, metricFive, 1e-12)
        assertEquals(300, Units.paceSecondsFromKph(metricFive, metric))
    }

    @Test
    fun onGridStoredPaceSelectsThatOptionWithoutRewritingKph() {
        val stored = PaceDropdownOptions.kphForPaceSeconds(9 * 60 + 45, imperial)
        val options = PaceDropdownOptions.options(imperial, stored)
        val index = PaceDropdownOptions.selectedIndex(options, stored)
        assertEquals("9:45", options[index].label)
        assertFalse(options[index].preservesStoredKph)
        assertEquals(stored, options[index].kph, 1e-12)
        assertEquals(81, options.size)
    }

    @Test
    fun offGridStoredPaceIsShownExactlyAndKeepsOriginalKph() {
        // 10 km/h is 9:39/mi, which is not on the 15-second grid.
        val stored = 10.0
        assertEquals("9:39", WorkoutStepInput.formatPace(stored, imperial))
        val options = PaceDropdownOptions.options(imperial, stored)
        val index = PaceDropdownOptions.selectedIndex(options, stored)
        assertEquals("9:39", options[index].label)
        assertTrue(options[index].preservesStoredKph)
        assertEquals(stored, options[index].kph, 0.0)
        assertEquals(82, options.size)
        // Neighbors stay on the 15-second grid so the user can snap by picking one.
        assertEquals("9:30", options[index - 1].label)
        assertEquals("9:45", options[index + 1].label)
    }

    @Test
    fun metricOffGridPaceIsInsertedInOrder() {
        // 10 km/h is 6:00/km, which is on the 10-second metric grid.
        val onGrid = PaceDropdownOptions.options(metric, 10.0)
        assertEquals(76, onGrid.size)
        assertEquals("6:00", onGrid[PaceDropdownOptions.selectedIndex(onGrid, 10.0)].label)

        // 11 km/h is 5:27/km, off the 10-second grid.
        val stored = 11.0
        assertEquals("5:27", WorkoutStepInput.formatPace(stored, metric))
        val options = PaceDropdownOptions.options(metric, stored)
        val index = PaceDropdownOptions.selectedIndex(options, stored)
        assertEquals("5:27", options[index].label)
        assertTrue(options[index].preservesStoredKph)
        assertEquals(stored, options[index].kph, 0.0)
        assertEquals("5:20", options[index - 1].label)
        assertEquals("5:30", options[index + 1].label)
    }

    @Test
    fun restPaceKeepsDashDisplayUntilAGridPaceIsChosen() {
        val options = PaceDropdownOptions.options(imperial, currentKph = 0.0)
        assertEquals("--:--", options.first().label)
        assertEquals(0.0, options.first().kph, 0.0)
        assertTrue(options.first().preservesStoredKph)
        assertEquals(0, PaceDropdownOptions.selectedIndex(options, 0.0))
        assertEquals(82, options.size)
        assertEquals("4:00", options[1].label)
    }

    @Test
    fun paceFasterThanTheGridIsShownExactlyAtTheTop() {
        val stored = Units.kphFromPaceSeconds(3 * 60, imperial) // 3:00/mi
        val options = PaceDropdownOptions.options(imperial, stored)
        val index = PaceDropdownOptions.selectedIndex(options, stored)
        assertEquals(0, index)
        assertEquals("3:00", options[index].label)
        assertTrue(options[index].preservesStoredKph)
        assertEquals(stored, options[index].kph, 0.0)
        assertEquals("4:00", options[1].label)
    }

    @Test
    fun paceSlowerThanTheGridIsShownExactlyAtTheBottom() {
        val stored = Units.kphFromPaceSeconds(25 * 60, imperial) // 25:00/mi
        val options = PaceDropdownOptions.options(imperial, stored)
        val index = PaceDropdownOptions.selectedIndex(options, stored)
        assertEquals(options.lastIndex, index)
        assertEquals("25:00", options[index].label)
        assertTrue(options[index].preservesStoredKph)
        assertEquals(stored, options[index].kph, 0.0)
        assertEquals("24:00", options[index - 1].label)
    }

    @Test
    fun choosingAGridOptionConvertsThroughDisplayPaceSeconds() {
        val options = PaceDropdownOptions.options(imperial, currentKph = 10.0)
        val nineFortyFive = options.first { it.label == "9:45" && !it.preservesStoredKph }
        assertEquals(
            Units.kphFromPaceSeconds(9 * 60 + 45, imperial),
            nineFortyFive.kph,
            1e-12
        )
        assertEquals(9 * 60 + 45, Units.paceSecondsFromKph(nineFortyFive.kph, imperial))
    }
}
