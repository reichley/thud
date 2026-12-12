package io.github.avikulin.thud.util

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The 5-zone HR/Power slider used to coerce inline. These cases lock that
 * behavior now that the same helper also serves the 4-zone VE slider.
 */
class ZoneDividerMathTest {

    @Test
    fun fiveZonePercentsKeepFourDividersAndTheOldBounds() {
        val samples = listOf(
            doubleArrayOf(80.0, 88.0, 95.0, 102.0),
            doubleArrayOf(10.0, 20.0, 30.0, 200.0),
            doubleArrayOf(100.0, 100.0, 100.0, 100.0),
            doubleArrayOf(53.0, 56.0, 59.0, 117.0),
            doubleArrayOf(70.5, 80.2, 90.0, 110.4)
        )
        for (sample in samples) {
            val actual = ZoneDividerMath.coerceAll(sample, 50.0, 120.0, 3.0)
            val expected = legacyFiveZoneCoerce(sample[0], sample[1], sample[2], sample[3])
            assertEquals(4, actual.size)
            for (i in actual.indices) {
                assertEquals(expected[i], actual[i], 0.0)
            }
        }
    }

    @Test
    fun fiveZoneHandleDragMatchesTheOldNeighborClamp() {
        val current = doubleArrayOf(80.0, 88.0, 95.0, 102.0)
        assertEquals(53.0, clampLegacy(0, 50.0, current), 0.0)
        assertEquals(
            53.0,
            ZoneDividerMath.clampHandle(0, 50.0, current, 4, 50.0, 120.0, 3.0),
            0.0
        )

        assertEquals(92.0, clampLegacy(1, 94.0, current), 0.0)
        assertEquals(
            92.0,
            ZoneDividerMath.clampHandle(1, 94.0, current, 4, 50.0, 120.0, 3.0),
            0.0
        )

        assertEquals(99.0, clampLegacy(2, 99.0, current), 0.0)
        assertEquals(
            99.0,
            ZoneDividerMath.clampHandle(2, 99.0, current, 4, 50.0, 120.0, 3.0),
            0.0
        )

        assertEquals(117.0, clampLegacy(3, 119.0, current), 0.0)
        assertEquals(
            117.0,
            ZoneDividerMath.clampHandle(3, 119.0, current, 4, 50.0, 120.0, 3.0),
            0.0
        )
    }

    @Test
    fun threeDividersLeaveRoomForFourZones() {
        val coerced = ZoneDividerMath.coerceAll(doubleArrayOf(60.0, 100.0, 140.0), 0.0, 200.0, 5.0)
        assertEquals(3, coerced.size)
        assertEquals(60.0, coerced[0], 0.0)
        assertEquals(100.0, coerced[1], 0.0)
        assertEquals(140.0, coerced[2], 0.0)
    }

    /** Copy of the pre-change ZoneSlider.setZonesPercent coerce. */
    private fun legacyFiveZoneCoerce(z2: Double, z3: Double, z4: Double, z5: Double): DoubleArray {
        val a = z2.coerceIn(50.0 + 3.0, 120.0 - 4.0 * 3.0)
        val b = z3.coerceIn(a + 3.0, 120.0 - 3.0 * 3.0)
        val c = z4.coerceIn(b + 3.0, 120.0 - 2.0 * 3.0)
        val d = z5.coerceIn(c + 3.0, 120.0 - 3.0)
        return doubleArrayOf(a, b, c, d)
    }

    /** Copy of the pre-change ZoneSlider.updateHandleValue neighbor clamp. */
    private fun clampLegacy(index: Int, proposed: Double, current: DoubleArray): Double {
        val minVal: Double
        val maxVal: Double
        when (index) {
            0 -> {
                minVal = 50.0 + 3.0
                maxVal = current[1] - 3.0
            }
            1 -> {
                minVal = current[0] + 3.0
                maxVal = current[2] - 3.0
            }
            2 -> {
                minVal = current[1] + 3.0
                maxVal = current[3] - 3.0
            }
            else -> {
                minVal = current[2] + 3.0
                maxVal = 120.0 - 3.0
            }
        }
        return proposed.coerceIn(minVal, maxVal)
    }
}
