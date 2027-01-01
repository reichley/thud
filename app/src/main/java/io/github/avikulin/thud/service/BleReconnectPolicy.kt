package io.github.avikulin.thud.service

/**
 * Shared retry rules for BLE sensor reconnects.
 *
 * The first three delays match the previous 5s / 10s / 20s backoff. Later
 * attempts stay at 20s so a dropout during a long run keeps retrying without
 * hammering the radio.
 */
object BleReconnectPolicy {
    private val INITIAL_DELAYS_MS = longArrayOf(5_000L, 10_000L, 20_000L)
    const val MAX_DELAY_MS = 20_000L

    fun delayMs(attemptIndex: Int): Long {
        val index = attemptIndex.coerceAtLeast(0)
        return if (index < INITIAL_DELAYS_MS.size) INITIAL_DELAYS_MS[index] else MAX_DELAY_MS
    }

    fun shouldRetry(
        serviceRunning: Boolean,
        deviceStillSelected: Boolean,
        userStopped: Boolean,
        sessionActive: Boolean = true
    ): Boolean = serviceRunning && deviceStillSelected && !userStopped && sessionActive
}
