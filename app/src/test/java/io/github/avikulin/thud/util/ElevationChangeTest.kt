package io.github.avikulin.thud.util

import org.junit.Assert.assertEquals
import org.junit.Test

class ElevationChangeTest {

    @Test
    fun climbUsesDistanceTimesPositiveIncline() {
        val change = ElevationChange.fromDistanceAndIncline(distanceM = 100.0, inclinePercent = 5.0)
        assertEquals(5.0, change.gainM, 0.0)
        assertEquals(0.0, change.lossM, 0.0)
    }

    @Test
    fun descentUsesDistanceTimesNegativeInclineMagnitude() {
        val change = ElevationChange.fromDistanceAndIncline(distanceM = 200.0, inclinePercent = -3.0)
        assertEquals(0.0, change.gainM, 0.0)
        assertEquals(6.0, change.lossM, 0.0)
    }

    @Test
    fun flatInclineAddsNeitherClimbNorDescent() {
        val change = ElevationChange.fromDistanceAndIncline(distanceM = 50.0, inclinePercent = 0.0)
        assertEquals(0.0, change.gainM, 0.0)
        assertEquals(0.0, change.lossM, 0.0)
    }

    @Test
    fun netAltitudeIsClimbMinusDescent() {
        assertEquals(-4.0, ElevationChange.netAltitudeM(gainM = 2.0, lossM = 6.0), 0.0)
        assertEquals(2.0, ElevationChange.netAltitudeM(gainM = 2.0, lossM = 0.0), 0.0)
    }
}
