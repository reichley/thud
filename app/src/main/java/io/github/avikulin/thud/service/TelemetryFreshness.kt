package io.github.avikulin.thud.service

import kotlin.math.abs

/**
 * Decides whether GlassOS telemetry is live, stale, or reconnecting.
 *
 * Idle and paused belts can go quiet because speed, incline, and elapsed time
 * are unchanged. That silence is not treated as stale by itself; a read-only
 * health poll covers a silent idle link. A running belt should keep producing
 * heartbeats, especially elapsed-time ticks. Any critical stream error or
 * completion is stale immediately.
 */
class TelemetryFreshness {

    enum class LinkState { LIVE, STALE, RECONNECTING }

    enum class BeltActivity { IDLE, PAUSED, RUNNING }

    companion object {
        const val RUNNING_STALE_AFTER_MS = 5_000L
        const val IDLE_HEALTH_POLL_AFTER_MS = 5_000L
        const val FIRST_SAMPLE_TIMEOUT_MS = 8_000L
        const val INCLINE_READBACK_AFTER_MS = 4_000L
        const val INCLINE_MATCH_EPSILON = 0.15
    }

    @Volatile private var connected = false
    @Volatile private var connectedAtMs = 0L
    @Volatile private var lastHeartbeatAtMs = 0L
    @Volatile private var receivedHeartbeat = false
    @Volatile private var criticalStreamDead = false

    @Volatile private var inclineCommandPending = false
    @Volatile private var inclineCommandAtMs = 0L

    fun onConnected(nowMs: Long) {
        connected = true
        connectedAtMs = nowMs
        lastHeartbeatAtMs = nowMs
        receivedHeartbeat = false
        criticalStreamDead = false
        inclineCommandPending = false
    }

    fun onDisconnected() {
        connected = false
        criticalStreamDead = false
        inclineCommandPending = false
    }

    fun onHeartbeat(nowMs: Long) {
        lastHeartbeatAtMs = nowMs
        receivedHeartbeat = true
    }

    fun onCriticalStreamEnded() {
        criticalStreamDead = true
    }

    fun onInclineCommand(commandedPercent: Double, currentPercent: Double, nowMs: Long) {
        if (abs(commandedPercent - currentPercent) <= INCLINE_MATCH_EPSILON) {
            inclineCommandPending = false
            return
        }
        inclineCommandPending = true
        inclineCommandAtMs = nowMs
    }

    fun onInclineReading(nowMs: Long) {
        // Any incline sample after a command means the stream is still talking,
        // even if the motor has not reached the target yet.
        if (inclineCommandPending) {
            inclineCommandPending = false
        }
        onHeartbeat(nowMs)
    }

    fun inclineNeedsReadback(nowMs: Long): Boolean {
        if (!connected || !inclineCommandPending) return false
        return nowMs - inclineCommandAtMs >= INCLINE_READBACK_AFTER_MS
    }

    /**
     * True when the link has been quiet long enough that a read-only GlassOS
     * poll should confirm the console is still answering.
     */
    fun needsHealthPoll(nowMs: Long, belt: BeltActivity): Boolean {
        if (!connected || criticalStreamDead) return false
        if (inclineNeedsReadback(nowMs)) return true
        val silentFor = nowMs - silenceAnchorMs()
        val threshold = if (belt == BeltActivity.RUNNING) {
            RUNNING_STALE_AFTER_MS
        } else {
            IDLE_HEALTH_POLL_AFTER_MS
        }
        return silentFor >= threshold
    }

    fun evaluate(nowMs: Long, belt: BeltActivity): LinkState {
        if (!connected) return LinkState.RECONNECTING
        if (criticalStreamDead) return LinkState.STALE
        if (!receivedHeartbeat && nowMs - connectedAtMs >= FIRST_SAMPLE_TIMEOUT_MS) {
            return LinkState.STALE
        }
        if (belt == BeltActivity.RUNNING &&
            receivedHeartbeat &&
            nowMs - lastHeartbeatAtMs >= RUNNING_STALE_AFTER_MS
        ) {
            return LinkState.STALE
        }
        return LinkState.LIVE
    }

    fun shouldReconnect(state: LinkState): Boolean = state == LinkState.STALE

    private fun silenceAnchorMs(): Long =
        if (receivedHeartbeat) lastHeartbeatAtMs else connectedAtMs
}
