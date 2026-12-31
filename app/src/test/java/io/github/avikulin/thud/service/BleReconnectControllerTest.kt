package io.github.avikulin.thud.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BleReconnectControllerTest {

    @Test
    fun firstRetryIsScheduledAtFiveSeconds() {
        val poster = FakePoster()
        val controller = controller(poster)

        controller.schedule()

        assertEquals(listOf(5_000L), poster.delays)
        assertTrue(controller.isReconnecting)
        assertEquals(0, poster.reconnects)
    }

    @Test
    fun keepsRetryingAfterTheOldThreeAttemptLimit() {
        val poster = FakePoster()
        val controller = controller(poster)

        repeat(5) {
            controller.schedule()
            poster.fireNext()
            controller.onConnectFailed()
        }

        assertEquals(5, poster.reconnects)
        assertEquals(listOf(5_000L, 10_000L, 20_000L, 20_000L, 20_000L), poster.delays)
        assertTrue(controller.isReconnecting)
    }

    @Test
    fun duplicateScheduleDoesNotQueueASecondRetry() {
        val poster = FakePoster()
        val controller = controller(poster)

        controller.schedule()
        controller.schedule()
        controller.schedule()

        assertEquals(1, poster.pendingCount)
        assertEquals(listOf(5_000L), poster.delays)
    }

    @Test
    fun stopCancelsThePendingRetryAndClearsReconnecting() {
        val poster = FakePoster()
        val controller = controller(poster)

        controller.schedule()
        controller.stop()
        poster.fireAll()

        assertEquals(0, poster.reconnects)
        assertFalse(controller.isReconnecting)
        assertEquals(0, poster.pendingCount)
    }

    @Test
    fun delayedRetryDoesNotRunAfterTheDeviceIsNoLongerEligible() {
        val poster = FakePoster()
        var eligible = true
        val controller = BleReconnectController(
            poster = poster,
            canRetry = { eligible },
            reconnect = { poster.reconnects++ }
        )

        controller.schedule()
        eligible = false
        poster.fireNext()

        assertEquals(0, poster.reconnects)
        assertFalse(controller.isReconnecting)
    }

    @Test
    fun successfulConnectResetsBackoffToTheFirstDelay() {
        val poster = FakePoster()
        val controller = controller(poster)

        controller.schedule()
        poster.fireNext()
        controller.onConnectFailed()
        controller.schedule()
        poster.fireNext()
        controller.onConnected()
        assertFalse(controller.isReconnecting)

        controller.schedule()

        assertEquals(listOf(5_000L, 10_000L, 5_000L), poster.delays)
        assertTrue(controller.isReconnecting)
    }

    @Test
    fun connectInFlightBlocksAnotherReconnectUntilTheAttemptFinishes() {
        val poster = FakePoster()
        val controller = controller(poster)

        controller.schedule()
        poster.fireNext()
        controller.schedule()

        assertEquals(1, poster.reconnects)
        assertEquals(1, poster.delays.size)

        controller.onConnectFailed()
        controller.schedule()

        assertEquals(listOf(5_000L, 10_000L), poster.delays)
    }

    private fun controller(poster: FakePoster): BleReconnectController {
        return BleReconnectController(
            poster = poster,
            canRetry = { true },
            reconnect = { poster.reconnects++ }
        )
    }

    private class FakePoster : BleReconnectController.Poster {
        val delays = mutableListOf<Long>()
        var reconnects = 0
        private val pending = mutableListOf<() -> Unit>()

        val pendingCount: Int get() = pending.size

        override fun postDelayed(delayMs: Long, task: () -> Unit): Any {
            delays.add(delayMs)
            pending.add(task)
            return task
        }

        override fun cancel(token: Any) {
            pending.remove(token)
        }

        fun fireNext() {
            val task = pending.removeAt(0)
            task()
        }

        fun fireAll() {
            val tasks = pending.toList()
            pending.clear()
            tasks.forEach { it() }
        }
    }
}
