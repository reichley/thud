package io.github.avikulin.thud.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FanLevelTest {

    @Test
    fun plusWrapsOffLowMediumHigh() {
        assertEquals(FanLevel.LOW, FanLevel.stepUp(FanLevel.OFF))
        assertEquals(FanLevel.MEDIUM, FanLevel.stepUp(FanLevel.LOW))
        assertEquals(FanLevel.HIGH, FanLevel.stepUp(FanLevel.MEDIUM))
        assertEquals(FanLevel.OFF, FanLevel.stepUp(FanLevel.HIGH))
    }

    @Test
    fun minusWrapsOffHighMediumLow() {
        assertEquals(FanLevel.HIGH, FanLevel.stepDown(FanLevel.OFF))
        assertEquals(FanLevel.MEDIUM, FanLevel.stepDown(FanLevel.HIGH))
        assertEquals(FanLevel.LOW, FanLevel.stepDown(FanLevel.MEDIUM))
        assertEquals(FanLevel.OFF, FanLevel.stepDown(FanLevel.LOW))
    }

    @Test
    fun autoAndUnknownLeaveThePhysicalCycle() {
        assertEquals(FanLevel.OFF, FanLevel.stepUp(FanLevel.AUTO))
        assertEquals(FanLevel.HIGH, FanLevel.stepDown(FanLevel.AUTO))
        assertEquals(FanLevel.LOW, FanLevel.stepUp(FanLevel.UNKNOWN))
        assertEquals(FanLevel.HIGH, FanLevel.stepDown(FanLevel.UNKNOWN))
        assertEquals(FanLevel.LOW, FanLevel.stepUp(99))
        assertEquals(FanLevel.HIGH, FanLevel.stepDown(-1))
    }

    @Test
    fun onlyGlassOsLevelsAreCommandable() {
        assertTrue(FanLevel.isCommandable(FanLevel.OFF))
        assertTrue(FanLevel.isCommandable(FanLevel.AUTO))
        assertFalse(FanLevel.isCommandable(FanLevel.UNKNOWN))
        assertFalse(FanLevel.isCommandable(7))
    }
}
