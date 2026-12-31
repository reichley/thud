package io.github.avikulin.thud.service

/**
 * Tracks a temporary hide-all session. Does not touch overlays, recording,
 * or the belt — [HUDService] owns those side effects.
 */
class HudMinimizeController(
    private val scheduler: Scheduler,
    private val onTimeout: () -> Unit
) {
    fun interface Scheduler {
        fun postDelayed(delayMs: Long, action: () -> Unit): Cancellable
    }

    fun interface Cancellable {
        fun cancel()
    }

    var isMinimized: Boolean = false
        private set

    private var pending: Cancellable? = null

    fun start(timeoutSeconds: Int) {
        cancelPending()
        isMinimized = true
        val delayMs = HudMinimizeTimeout.clamp(timeoutSeconds) * 1000L
        pending = scheduler.postDelayed(delayMs) { onScheduledTimeout() }
    }

    fun cancel() {
        cancelPending()
        isMinimized = false
    }

    fun restore() {
        cancel()
    }

    fun onScheduledTimeout() {
        if (!isMinimized) return
        cancelPending()
        isMinimized = false
        onTimeout()
    }

    private fun cancelPending() {
        pending?.cancel()
        pending = null
    }
}
