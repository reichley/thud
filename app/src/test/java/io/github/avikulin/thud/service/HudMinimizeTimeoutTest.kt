package io.github.avikulin.thud.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Hide-all timeout is a typed seconds field, not a TouchSpinner.
 * Default is 8 seconds so a streaming-app tap can finish, then tHUD returns.
 */
class HudMinimizeTimeoutTest {

    @Test
    fun defaultIsEightSeconds() {
        assertEquals(8, HudMinimizeTimeout.DEFAULT_SECONDS)
        assertEquals(8, ServiceStateHolder().hudMinimizeTimeoutSeconds)
        assertEquals(8, SettingsManager.DEFAULT_HUD_MINIMIZE_TIMEOUT_SECONDS)
    }

    @Test
    fun clampKeepsValuesInsideThreeToFifteen() {
        assertEquals(3, HudMinimizeTimeout.clamp(3))
        assertEquals(8, HudMinimizeTimeout.clamp(8))
        assertEquals(15, HudMinimizeTimeout.clamp(15))
        assertEquals(3, HudMinimizeTimeout.clamp(1))
        assertEquals(15, HudMinimizeTimeout.clamp(40))
    }

    @Test
    fun parseAcceptsWholeSecondsInRange() {
        assertEquals(3, HudMinimizeTimeout.parse("3"))
        assertEquals(8, HudMinimizeTimeout.parse(" 8 "))
        assertEquals(15, HudMinimizeTimeout.parse("15"))
    }

    @Test
    fun parseRejectsBlankInvalidAndOutOfRange() {
        assertNull(HudMinimizeTimeout.parse(""))
        assertNull(HudMinimizeTimeout.parse("abc"))
        assertNull(HudMinimizeTimeout.parse("8.5"))
        assertNull(HudMinimizeTimeout.parse("2"))
        assertNull(HudMinimizeTimeout.parse("16"))
        assertNull(HudMinimizeTimeout.parse("-8"))
    }
}
