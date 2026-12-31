package io.github.avikulin.thud.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Temporary hide-all session: restore handle stays up until tap or timeout.
 * Workout execution is not this controller's job; it only tracks the hide window.
 */
class HudMinimizeControllerTest {

    @Test
    fun startMarksMinimizedAndSchedulesTimeout() {
        val scheduler = FakeScheduler()
        var timeouts = 0
        val controller = HudMinimizeController(scheduler) { timeouts++ }

        controller.start(timeoutSeconds = 8)

        assertTrue(controller.isMinimized)
        assertEquals(8_000L, scheduler.lastDelayMs)
        assertEquals(0, timeouts)
    }

    @Test
    fun timeoutFiresOnceAndClearsMinimized() {
        val scheduler = FakeScheduler()
        var timeouts = 0
        val controller = HudMinimizeController(scheduler) { timeouts++ }

        controller.start(timeoutSeconds = 5)
        scheduler.runPending()

        assertEquals(1, timeouts)
        assertFalse(controller.isMinimized)
    }

    @Test
    fun cancelPreventsTimeout() {
        val scheduler = FakeScheduler()
        var timeouts = 0
        val controller = HudMinimizeController(scheduler) { timeouts++ }

        controller.start(timeoutSeconds = 8)
        controller.cancel()
        scheduler.runPending()

        assertEquals(0, timeouts)
        assertFalse(controller.isMinimized)
    }

    @Test
    fun restoreTapCancelsPendingTimeout() {
        val scheduler = FakeScheduler()
        var timeouts = 0
        val controller = HudMinimizeController(scheduler) { timeouts++ }

        controller.start(timeoutSeconds = 10)
        controller.restore()
        scheduler.runPending()

        assertEquals(0, timeouts)
        assertFalse(controller.isMinimized)
    }

    @Test
    fun startClampsTimeoutAndRestartsTimer() {
        val scheduler = FakeScheduler()
        var timeouts = 0
        val controller = HudMinimizeController(scheduler) { timeouts++ }

        controller.start(timeoutSeconds = 1)
        assertEquals(3_000L, scheduler.lastDelayMs)

        controller.start(timeoutSeconds = 99)
        assertEquals(15_000L, scheduler.lastDelayMs)
        scheduler.runPending()

        assertEquals(1, timeouts)
        assertFalse(controller.isMinimized)
    }

    @Test
    fun timeoutDoesNothingWhenNotMinimized() {
        val scheduler = FakeScheduler()
        var timeouts = 0
        val controller = HudMinimizeController(scheduler) { timeouts++ }

        controller.start(timeoutSeconds = 8)
        controller.cancel()
        controller.onScheduledTimeout()

        assertEquals(0, timeouts)
        assertFalse(controller.isMinimized)
    }

    private class FakeScheduler : HudMinimizeController.Scheduler {
        var lastDelayMs: Long = -1
        private var pending: (() -> Unit)? = null
        private var cancelled = false

        override fun postDelayed(delayMs: Long, action: () -> Unit): HudMinimizeController.Cancellable {
            lastDelayMs = delayMs
            pending = action
            cancelled = false
            return HudMinimizeController.Cancellable {
                cancelled = true
                pending = null
            }
        }

        fun runPending() {
            if (!cancelled) pending?.invoke()
            pending = null
        }
    }
}
