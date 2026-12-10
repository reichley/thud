package io.github.avikulin.thud.util

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Incline display and GlassOS commands. Adjustment 0 is 1:1 with the console.
 * The old default of 1% made a flat belt read as -1%.
 */
class InclineMappingTest {

    @Test
    fun zeroAdjustmentMatchesTheConsole() {
        assertEquals(0.0, InclineMapping.DEFAULT_ADJUSTMENT, 0.0)
        assertEquals(0.0, InclineMapping.toEffective(0.0, 0.0), 0.0)
        assertEquals(5.0, InclineMapping.toEffective(5.0, 0.0), 0.0)
        assertEquals(-3.0, InclineMapping.toEffective(-3.0, 0.0), 0.0)
        assertEquals(0.0, InclineMapping.toConsole(0.0, 0.0), 0.0)
        assertEquals(5.0, InclineMapping.toConsole(5.0, 0.0), 0.0)
        assertEquals(-3.0, InclineMapping.toConsole(-3.0, 0.0), 0.0)
    }

    @Test
    fun legacyOnePercentOffsetExplainsFlatShowingMinusOne() {
        val adjustment = InclineMapping.LEGACY_DEFAULT_ADJUSTMENT
        // Console physically flat.
        assertEquals(-1.0, InclineMapping.toEffective(0.0, adjustment), 0.0)
        // Asking for the displayed 0% sent 1% to the belt.
        assertEquals(1.0, InclineMapping.toConsole(0.0, adjustment), 0.0)
        // A displayed 5% was 6% on the console.
        assertEquals(6.0, InclineMapping.toConsole(5.0, adjustment), 0.0)
        assertEquals(5.0, InclineMapping.toEffective(6.0, adjustment), 0.0)
    }

    @Test
    fun commandsStayInsideConsoleRange() {
        assertEquals(12.0, InclineMapping.clampToConsole(12.0, -3.0, 12.0), 0.0)
        assertEquals(-3.0, InclineMapping.clampToConsole(-3.0, -3.0, 12.0), 0.0)
        assertEquals(12.0, InclineMapping.clampToConsole(15.0, -3.0, 12.0), 0.0)
        assertEquals(-3.0, InclineMapping.clampToConsole(-6.0, -3.0, 12.0), 0.0)
        assertEquals(0.0, InclineMapping.clampToConsole(0.0, -3.0, 12.0), 0.0)
        // Swapped bounds still clamp to the console interval.
        assertEquals(12.0, InclineMapping.clampToConsole(20.0, 12.0, -3.0), 0.0)
    }

    @Test
    fun migrationClearsOnlyTheOldDefault() {
        assertEquals(0.0, InclineMapping.migrateStoredAdjustment(1.0), 0.0)
        assertEquals(0.0, InclineMapping.migrateStoredAdjustment(0.0), 0.0)
        assertEquals(0.5, InclineMapping.migrateStoredAdjustment(0.5), 0.0)
        assertEquals(1.5, InclineMapping.migrateStoredAdjustment(1.5), 0.0)
        assertEquals(2.0, InclineMapping.migrateStoredAdjustment(2.0), 0.0)
    }

    @Test
    fun nonZeroAdjustmentStillRoundTripsInsideConsoleLimits() {
        val adjustment = 0.5
        val consoleMin = -3.0
        val consoleMax = 12.0
        val effective = InclineMapping.toEffective(4.0, adjustment)
        assertEquals(3.5, effective, 0.0)
        val sent = InclineMapping.clampToConsole(
            InclineMapping.toConsole(effective, adjustment),
            consoleMin,
            consoleMax
        )
        assertEquals(4.0, sent, 0.0)

        val below = InclineMapping.clampToConsole(
            InclineMapping.toConsole(InclineMapping.toEffective(consoleMin, adjustment) - 5.0, adjustment),
            consoleMin,
            consoleMax
        )
        assertEquals(consoleMin, below, 0.0)
    }
}
