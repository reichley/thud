package io.github.avikulin.thud.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CourseInclineEngineTest {

    @Test
    fun gradeScaleHalvesAndThreeQuartersTheRawGrade() {
        val engine = CourseInclineEngine(gradeScalePercent = 50)
        assertEquals(4.0, engine.scaledGrade(8.0), 0.0)
        engine.gradeScalePercent = 75
        assertEquals(6.0, engine.scaledGrade(8.0), 0.0)
        engine.gradeScalePercent = 100
        assertEquals(8.0, engine.scaledGrade(8.0), 0.0)
    }

    @Test
    fun clampHonorsTreadmillMinAndMax() {
        val engine = CourseInclineEngine(minInclinePercent = -3.0, maxInclinePercent = 12.0)
        assertEquals(-3.0, engine.clamp(-8.0), 0.0)
        assertEquals(12.0, engine.clamp(18.0), 0.0)
        assertEquals(4.0, engine.clamp(4.0), 0.0)
    }

    @Test
    fun quantizeRoundsToHalfPercent() {
        val engine = CourseInclineEngine()
        assertEquals(5.0, engine.quantize(5.2), 0.0)
        assertEquals(5.5, engine.quantize(5.3), 0.0)
        assertEquals(-1.5, engine.quantize(-1.4), 0.0)
        assertEquals(0.0, engine.quantize(0.24), 0.0)
    }

    @Test
    fun targetInclineAppliesScaleClampAndQuantize() {
        val engine = CourseInclineEngine(
            gradeScalePercent = 50,
            minInclinePercent = -3.0,
            maxInclinePercent = 12.0
        )
        // 11% * 50% = 5.5 → already on a 0.5 step
        assertEquals(5.5, engine.targetIncline(11.0), 0.0)
        // 30% * 50% = 15 → clamped to 12
        assertEquals(12.0, engine.targetIncline(30.0), 0.0)
    }

    @Test
    fun hysteresisHoldsUntilGradeMovesFarEnough() {
        val engine = CourseInclineEngine(hysteresisPercent = 0.2)
        val first = engine.nextCommand(5.0, nowMs = 0L, distanceM = 0.0, force = true)
        assertEquals(5.0, first!!, 0.0)
        // 5.3% still closer to 5.0 than the 0.45 threshold
        assertEquals(5.0, engine.quantizedWithHysteresis(5.3), 0.0)
        // 5.5% crosses 5.0 + 0.45
        assertEquals(5.5, engine.quantizedWithHysteresis(5.5), 0.0)
    }

    @Test
    fun minimumIntervalSuppressesRapidMotorCommands() {
        val engine = CourseInclineEngine(minIntervalMs = 2500L, minIntervalM = 12.0)
        assertEquals(4.0, engine.nextCommand(4.0, nowMs = 1_000L, distanceM = 0.0, force = true)!!, 0.0)
        assertNull(engine.nextCommand(6.0, nowMs = 1_500L, distanceM = 3.0))
        val later = engine.nextCommand(6.0, nowMs = 4_000L, distanceM = 3.0)
        assertEquals(6.0, later!!, 0.0)
    }
}
