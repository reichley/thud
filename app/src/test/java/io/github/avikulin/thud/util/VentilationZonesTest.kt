package io.github.avikulin.thud.util

import io.github.avikulin.thud.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VentilationZonesTest {

    private val vt1 = VentilationZones.DEFAULT_VT1
    private val vt2 = VentilationZones.DEFAULT_VT2
    private val vo2 = VentilationZones.DEFAULT_VO2_MAX

    @Test
    fun fourZonesUseThreeDividers() {
        assertEquals(4, VentilationZones.ZONE_COUNT)
        assertEquals(3, VentilationZones.DIVIDER_COUNT)
    }

    @Test
    fun defaultsAreTheSuggestedThresholds() {
        assertEquals(60.0, VentilationZones.DEFAULT_VT1, 0.0)
        assertEquals(100.0, VentilationZones.DEFAULT_VT2, 0.0)
        assertEquals(140.0, VentilationZones.DEFAULT_VO2_MAX, 0.0)
        val kept = VentilationZones.coerceThresholds(vt1, vt2, vo2)
        assertEquals(60.0, kept.vt1, 0.0)
        assertEquals(100.0, kept.vt2, 0.0)
        assertEquals(140.0, kept.vo2Max, 0.0)
    }

    @Test
    fun classificationBoundaries() {
        assertEquals(VentilationZones.ZONE_NONE, VentilationZones.getZone(Double.NaN, vt1, vt2, vo2))
        assertEquals(VentilationZones.ZONE_NONE, VentilationZones.getZone(Double.NEGATIVE_INFINITY, vt1, vt2, vo2))
        assertEquals(VentilationZones.ZONE_NONE, VentilationZones.getZone(-1.0, vt1, vt2, vo2))
        assertEquals(VentilationZones.ZONE_NONE, VentilationZones.getZone(0.0, vt1, vt2, vo2))

        assertEquals(VentilationZones.ZONE_ENDURANCE, VentilationZones.getZone(0.1, vt1, vt2, vo2))
        assertEquals(VentilationZones.ZONE_ENDURANCE, VentilationZones.getZone(59.9, vt1, vt2, vo2))

        assertEquals(VentilationZones.ZONE_VT1, VentilationZones.getZone(60.0, vt1, vt2, vo2))
        assertEquals(VentilationZones.ZONE_VT1, VentilationZones.getZone(99.9, vt1, vt2, vo2))

        assertEquals(VentilationZones.ZONE_VT2, VentilationZones.getZone(100.0, vt1, vt2, vo2))
        assertEquals(VentilationZones.ZONE_VT2, VentilationZones.getZone(139.9, vt1, vt2, vo2))

        assertEquals(VentilationZones.ZONE_VO2_MAX, VentilationZones.getZone(140.0, vt1, vt2, vo2))
        assertEquals(VentilationZones.ZONE_VO2_MAX, VentilationZones.getZone(200.0, vt1, vt2, vo2))
        assertEquals(VentilationZones.ZONE_VO2_MAX, VentilationZones.getZone(250.0, vt1, vt2, vo2))
    }

    @Test
    fun zoneNamesMatchTheFourBands() {
        assertEquals("Endurance", VentilationZones.zoneName(VentilationZones.ZONE_ENDURANCE))
        assertEquals("VT1", VentilationZones.zoneName(VentilationZones.ZONE_VT1))
        assertEquals("VT2", VentilationZones.zoneName(VentilationZones.ZONE_VT2))
        assertEquals("VO2 Max", VentilationZones.zoneName(VentilationZones.ZONE_VO2_MAX))
        assertEquals("", VentilationZones.zoneName(VentilationZones.ZONE_NONE))
    }

    @Test
    fun zoneColorsSkipTheGreyNoDataColor() {
        assertEquals(R.color.hr_zone_1, VentilationZones.getZoneColorResId(VentilationZones.ZONE_NONE))
        assertEquals(R.color.hr_zone_2, VentilationZones.getZoneColorResId(VentilationZones.ZONE_ENDURANCE))
        assertEquals(R.color.hr_zone_3, VentilationZones.getZoneColorResId(VentilationZones.ZONE_VT1))
        assertEquals(R.color.hr_zone_4, VentilationZones.getZoneColorResId(VentilationZones.ZONE_VT2))
        assertEquals(R.color.hr_zone_5, VentilationZones.getZoneColorResId(VentilationZones.ZONE_VO2_MAX))
        assertEquals(R.color.hr_zone_1, VentilationZones.getZoneColorResId(9))
    }

    @Test
    fun thresholdsSnapAndStayInsideTheSliderRange() {
        val low = VentilationZones.coerceThresholds(-20.0, 1.0, 3.0)
        assertEquals(VentilationZones.MIN_VOLUME + VentilationZones.MIN_GAP, low.vt1, 0.0)
        assertTrue(low.vt2 >= low.vt1 + VentilationZones.MIN_GAP)
        assertTrue(low.vo2Max >= low.vt2 + VentilationZones.MIN_GAP)
        assertTrue(low.vo2Max <= VentilationZones.MAX_VOLUME - VentilationZones.MIN_GAP)

        val high = VentilationZones.coerceThresholds(190.0, 191.0, 400.0)
        assertEquals(185.0, high.vt1, 0.0)
        assertEquals(190.0, high.vt2, 0.0)
        assertEquals(195.0, high.vo2Max, 0.0)

        val bunched = VentilationZones.coerceThresholds(60.4, 62.2, 64.6)
        assertEquals(60.0, bunched.vt1, 0.0)
        assertEquals(65.0, bunched.vt2, 0.0)
        assertEquals(70.0, bunched.vo2Max, 0.0)
    }

    @Test
    fun nonFiniteThresholdsFallBackToDefaults() {
        val fixed = VentilationZones.coerceThresholds(Double.NaN, Double.POSITIVE_INFINITY, Double.NaN)
        assertEquals(VentilationZones.DEFAULT_VT1, fixed.vt1, 0.0)
        assertEquals(VentilationZones.DEFAULT_VT2, fixed.vt2, 0.0)
        assertEquals(VentilationZones.DEFAULT_VO2_MAX, fixed.vo2Max, 0.0)
    }

    @Test
    fun invertedThresholdsAreRepairedBeforeClassification() {
        val repaired = VentilationZones.coerceThresholds(140.0, 100.0, 60.0)
        assertTrue(repaired.vt1 + VentilationZones.MIN_GAP <= repaired.vt2)
        assertTrue(repaired.vt2 + VentilationZones.MIN_GAP <= repaired.vo2Max)

        // 80 is below the repaired VT1 (140), so it stays Endurance.
        assertEquals(
            VentilationZones.ZONE_ENDURANCE,
            VentilationZones.getZone(80.0, 140.0, 100.0, 60.0)
        )
        assertEquals(
            VentilationZones.ZONE_VO2_MAX,
            VentilationZones.getZone(repaired.vo2Max, 140.0, 100.0, 60.0)
        )
    }

    @Test
    fun draggingOneDividerDoesNotCrossItsNeighbors() {
        val current = doubleArrayOf(60.0, 100.0, 140.0)
        val vt1 = ZoneDividerMath.clampHandle(
            0, 130.0, current, VentilationZones.DIVIDER_COUNT,
            VentilationZones.MIN_VOLUME, VentilationZones.MAX_VOLUME, VentilationZones.MIN_GAP
        )
        assertEquals(95.0, vt1, 0.0)

        val vo2 = ZoneDividerMath.clampHandle(
            2, 10.0, current, VentilationZones.DIVIDER_COUNT,
            VentilationZones.MIN_VOLUME, VentilationZones.MAX_VOLUME, VentilationZones.MIN_GAP
        )
        assertEquals(105.0, vo2, 0.0)

        val top = ZoneDividerMath.clampHandle(
            2, 250.0, current, VentilationZones.DIVIDER_COUNT,
            VentilationZones.MIN_VOLUME, VentilationZones.MAX_VOLUME, VentilationZones.MIN_GAP
        )
        assertEquals(VentilationZones.MAX_VOLUME - VentilationZones.MIN_GAP, top, 0.0)
    }
}
