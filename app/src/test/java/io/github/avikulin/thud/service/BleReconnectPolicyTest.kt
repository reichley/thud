package io.github.avikulin.thud.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BleReconnectPolicyTest {

    @Test
    fun firstThreeDelaysMatchTheExistingBackoff() {
        assertEquals(5_000L, BleReconnectPolicy.delayMs(0))
        assertEquals(10_000L, BleReconnectPolicy.delayMs(1))
        assertEquals(20_000L, BleReconnectPolicy.delayMs(2))
    }

    @Test
    fun laterAttemptsStayAtTheCappedDelay() {
        assertEquals(20_000L, BleReconnectPolicy.delayMs(3))
        assertEquals(20_000L, BleReconnectPolicy.delayMs(10))
        assertEquals(20_000L, BleReconnectPolicy.delayMs(100))
    }

    @Test
    fun retryContinuesWhileServiceIsAliveAndDeviceIsStillSelected() {
        assertTrue(
            BleReconnectPolicy.shouldRetry(
                serviceRunning = true,
                deviceStillSelected = true,
                userStopped = false
            )
        )
    }

    @Test
    fun retryStopsWhenTheServiceStops() {
        assertFalse(
            BleReconnectPolicy.shouldRetry(
                serviceRunning = false,
                deviceStillSelected = true,
                userStopped = false
            )
        )
    }

    @Test
    fun retryStopsWhenTheIdleSensorSessionIsInactive() {
        assertFalse(
            BleReconnectPolicy.shouldRetry(
                serviceRunning = true,
                deviceStillSelected = true,
                userStopped = false,
                sessionActive = false
            )
        )
    }

    @Test
    fun retryStopsWhenTheUserDisconnectsOrTheDeviceIsForgotten() {
        assertFalse(
            BleReconnectPolicy.shouldRetry(
                serviceRunning = true,
                deviceStillSelected = true,
                userStopped = true
            )
        )
        assertFalse(
            BleReconnectPolicy.shouldRetry(
                serviceRunning = true,
                deviceStillSelected = false,
                userStopped = false
            )
        )
    }
}
