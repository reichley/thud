package io.github.avikulin.thud.domain.engine

import io.github.avikulin.thud.domain.model.AdjustmentType
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * HR out-of-range hold: brief spikes must not change speed; a sustained
 * excursion at least as long as the hold time may.
 */
class AdjustmentControllerHoldTimeTest {

    private lateinit var controller: AdjustmentController

    @Before
    fun setUp() {
        controller = AdjustmentController()
        controller.onStepStarted(0)
    }

    @Test
    fun briefSpikeShorterThanHoldTimeDoesNotAdjust() {
        val config = hrConfig(holdSeconds = 10)

        // First evaluation is at t=1000 because the controller skips a 0ms first tick
        // (lastEvaluationTimeMs starts at 0 and the interval is 1s).
        // 8 seconds above max — shorter than the 10s hold.
        for (t in 1_000L..9_000L step 1_000L) {
            val result = evaluate(hr = 160.0, timeMs = t, config = config)
            assertTrue(
                "Expected no speed change during a brief spike at t=$t, got $result",
                result !is AdjustmentController.AdjustmentResult.AdjustSpeed
            )
        }

        val recovered = evaluate(hr = 140.0, timeMs = 10_000L, config = config)
        assertTrue(recovered is AdjustmentController.AdjustmentResult.NoAdjustment)
    }

    @Test
    fun sustainedOutOfRangeAtLeastHoldTimeTriggersAdjustment() {
        val config = hrConfig(holdSeconds = 10)

        // Hold starts on the first evaluated out-of-range sample at t=1000.
        for (t in 1_000L until 11_000L step 1_000L) {
            val result = evaluate(hr = 160.0, timeMs = t, config = config)
            assertTrue(
                "Hold should still be running at t=$t, got $result",
                result !is AdjustmentController.AdjustmentResult.AdjustSpeed
            )
        }

        val result = evaluate(hr = 160.0, timeMs = 11_000L, config = config)
        assertTrue(
            "Expected a speed reduction after 10s continuously above max, got $result",
            result is AdjustmentController.AdjustmentResult.AdjustSpeed
        )
        val adjust = result as AdjustmentController.AdjustmentResult.AdjustSpeed
        assertTrue(adjust.newSpeedKph < CURRENT_PACE)
    }

    @Test
    fun returningInRangeResetsHoldTimer() {
        val config = hrConfig(holdSeconds = 10)

        // First excursion lasts 8s, then HR returns to range.
        for (t in 1_000L..9_000L step 1_000L) {
            evaluate(hr = 160.0, timeMs = t, config = config)
        }
        val inRange = evaluate(hr = 140.0, timeMs = 10_000L, config = config)
        assertTrue(inRange is AdjustmentController.AdjustmentResult.NoAdjustment)

        // Second excursion starts at t=11s. After another 8s the hold must still block.
        for (t in 11_000L..19_000L step 1_000L) {
            val result = evaluate(hr = 160.0, timeMs = t, config = config)
            assertTrue(
                "Reset hold should still be running at t=$t, got $result",
                result !is AdjustmentController.AdjustmentResult.AdjustSpeed
            )
        }

        // 10s after the second excursion started, the adjustment may fire.
        val result = evaluate(hr = 160.0, timeMs = 21_000L, config = config)
        assertTrue(
            "Expected adjustment 10s after the reset excursion began, got $result",
            result is AdjustmentController.AdjustmentResult.AdjustSpeed
        )
    }

    @Test
    fun holdTimeZeroAdjustsImmediately() {
        val config = hrConfig(holdSeconds = 0)

        val result = evaluate(hr = 160.0, timeMs = 1_000L, config = config)
        assertTrue(
            "Hold time 0 should keep the previous immediate behavior, got $result",
            result is AdjustmentController.AdjustmentResult.AdjustSpeed
        )
    }

    private fun evaluate(
        hr: Double,
        timeMs: Long,
        config: AdjustmentConfig
    ): AdjustmentController.AdjustmentResult {
        return controller.checkTargetRange(
            currentValue = hr,
            targetMin = TARGET_MIN,
            targetMax = TARGET_MAX,
            adjustmentType = AdjustmentType.SPEED,
            config = config,
            currentPace = CURRENT_PACE,
            currentIncline = 1.0,
            basePace = CURRENT_PACE,
            baseIncline = 1.0,
            currentTimeMs = timeMs,
            metricName = "HR",
            dataProvider = { emptyList() }
        )
    }

    private fun hrConfig(holdSeconds: Int) = AdjustmentConfig(
        trendWindowSeconds = 30,
        trendThreshold = 2.0,
        settlingTimeSeconds = 0,
        minTimeBetweenAdjSeconds = 10,
        speedAdjustmentKph = 0.2,
        speedUrgentAdjustmentKph = 0.5,
        inclineAdjustmentPercent = 0.5,
        inclineUrgentAdjustmentPercent = 1.0,
        urgentAboveThreshold = 8.0,
        maxSpeedAdjustmentKph = 3.0,
        maxInclineAdjustmentPercent = 5.0,
        minSpeedKph = 1.0,
        maxSpeedKph = 20.0,
        minInclinePercent = -3.0,
        maxInclinePercent = 12.0,
        outOfRangeHoldSeconds = holdSeconds
    )

    companion object {
        private const val TARGET_MIN = 130
        private const val TARGET_MAX = 150
        private const val CURRENT_PACE = 10.0
    }
}
