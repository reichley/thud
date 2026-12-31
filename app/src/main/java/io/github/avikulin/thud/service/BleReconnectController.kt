package io.github.avikulin.thud.service

import android.os.Handler

/**
 * One reconnect loop for a single BLE sensor (or one HR MAC).
 *
 * Schedules at most one delayed retry, ignores a second start while a GATT
 * connect is already in flight, and never gives up while [canRetry] stays true.
 */
class BleReconnectController(
    private val poster: Poster,
    private val canRetry: () -> Boolean,
    private val reconnect: () -> Unit
) {
    interface Poster {
        fun postDelayed(delayMs: Long, task: () -> Unit): Any
        fun cancel(token: Any)
    }

    var isReconnecting: Boolean = false
        private set

    private var attempt = 0
    private var pendingToken: Any? = null
    private var connectInFlight = false

    fun schedule() {
        if (!canRetry()) {
            stop()
            return
        }
        if (pendingToken != null || connectInFlight) return

        isReconnecting = true
        val delay = BleReconnectPolicy.delayMs(attempt)
        attempt += 1
        pendingToken = poster.postDelayed(delay) {
            pendingToken = null
            if (!canRetry()) {
                stop()
                return@postDelayed
            }
            connectInFlight = true
            reconnect()
        }
    }

    /** Drop a waiting retry without resetting the backoff or reconnecting flag. */
    fun cancelPending() {
        pendingToken?.let { poster.cancel(it) }
        pendingToken = null
    }

    fun onConnectStarted() {
        cancelPending()
        connectInFlight = true
    }

    fun onConnectFailed() {
        connectInFlight = false
    }

    fun onConnected() {
        stop()
    }

    fun stop() {
        cancelPending()
        connectInFlight = false
        isReconnecting = false
        attempt = 0
    }

    companion object {
        fun handlerPoster(handler: Handler): Poster = object : Poster {
            override fun postDelayed(delayMs: Long, task: () -> Unit): Any {
                val runnable = Runnable { task() }
                handler.postDelayed(runnable, delayMs)
                return runnable
            }

            override fun cancel(token: Any) {
                handler.removeCallbacks(token as Runnable)
            }
        }
    }
}
