package io.github.avikulin.thud.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Staleness rules for GlassOS telemetry.
 *
 * Idle and paused belts can sit quietly with unchanged speed/incline/elapsed
 * time, so silence alone is not stale. A running belt must keep producing
 * heartbeats (elapsed time ticks every second). Stream death is always stale.
 */
class TelemetryFreshnessTest {

    @Test
    fun idleSilenceIsNotStale() {
        val freshness = connectedFreshness()
        freshness.onHeartbeat(1_000L)

        val status = freshness.evaluate(
            nowMs = 1_000L + TelemetryFreshness.RUNNING_STALE_AFTER_MS + 5_000L,
            belt = TelemetryFreshness.BeltActivity.IDLE
        )

        assertEquals(TelemetryFreshness.LinkState.LIVE, status)
        assertFalse(freshness.shouldReconnect(status))
    }

    @Test
    fun pausedSilenceIsNotStale() {
        val freshness = connectedFreshness()
        freshness.onHeartbeat(2_000L)

        val status = freshness.evaluate(
            nowMs = 2_000L + TelemetryFreshness.RUNNING_STALE_AFTER_MS + 5_000L,
            belt = TelemetryFreshness.BeltActivity.PAUSED
        )

        assertEquals(TelemetryFreshness.LinkState.LIVE, status)
    }

    @Test
    fun runningWithoutHeartbeatBecomesStale() {
        val freshness = connectedFreshness()
        freshness.onHeartbeat(3_000L)

        val stillLive = freshness.evaluate(
            nowMs = 3_000L + TelemetryFreshness.RUNNING_STALE_AFTER_MS - 1L,
            belt = TelemetryFreshness.BeltActivity.RUNNING
        )
        val stale = freshness.evaluate(
            nowMs = 3_000L + TelemetryFreshness.RUNNING_STALE_AFTER_MS,
            belt = TelemetryFreshness.BeltActivity.RUNNING
        )

        assertEquals(TelemetryFreshness.LinkState.LIVE, stillLive)
        assertEquals(TelemetryFreshness.LinkState.STALE, stale)
        assertTrue(freshness.shouldReconnect(stale))
    }

    @Test
    fun runningHeartbeatKeepsLinkLive() {
        val freshness = connectedFreshness()
        freshness.onHeartbeat(4_000L)
        freshness.onHeartbeat(4_000L + TelemetryFreshness.RUNNING_STALE_AFTER_MS - 500L)

        val status = freshness.evaluate(
            nowMs = 4_000L + TelemetryFreshness.RUNNING_STALE_AFTER_MS,
            belt = TelemetryFreshness.BeltActivity.RUNNING
        )

        assertEquals(TelemetryFreshness.LinkState.LIVE, status)
    }

    @Test
    fun criticalStreamEndIsStaleEvenWhenIdle() {
        val freshness = connectedFreshness()
        freshness.onHeartbeat(5_000L)
        freshness.onCriticalStreamEnded()

        val status = freshness.evaluate(
            nowMs = 5_100L,
            belt = TelemetryFreshness.BeltActivity.IDLE
        )

        assertEquals(TelemetryFreshness.LinkState.STALE, status)
        assertTrue(freshness.shouldReconnect(status))
    }

    @Test
    fun disconnectedLinkIsReconnecting() {
        val freshness = TelemetryFreshness()
        freshness.onDisconnected()

        val status = freshness.evaluate(
            nowMs = 6_000L,
            belt = TelemetryFreshness.BeltActivity.RUNNING
        )

        assertEquals(TelemetryFreshness.LinkState.RECONNECTING, status)
        assertFalse(freshness.shouldReconnect(status))
    }

    @Test
    fun missingFirstSampleAfterConnectBecomesStale() {
        val freshness = TelemetryFreshness()
        freshness.onConnected(7_000L)

        val waiting = freshness.evaluate(
            nowMs = 7_000L + TelemetryFreshness.FIRST_SAMPLE_TIMEOUT_MS - 1L,
            belt = TelemetryFreshness.BeltActivity.IDLE
        )
        val stale = freshness.evaluate(
            nowMs = 7_000L + TelemetryFreshness.FIRST_SAMPLE_TIMEOUT_MS,
            belt = TelemetryFreshness.BeltActivity.IDLE
        )

        assertEquals(TelemetryFreshness.LinkState.LIVE, waiting)
        assertEquals(TelemetryFreshness.LinkState.STALE, stale)
    }

    @Test
    fun inclineCommandWithoutUpdateNeedsReadback() {
        val freshness = connectedFreshness()
        freshness.onHeartbeat(8_000L)
        freshness.onInclineCommand(commandedPercent = 5.0, currentPercent = 0.0, nowMs = 8_000L)

        assertFalse(
            freshness.inclineNeedsReadback(
                nowMs = 8_000L + TelemetryFreshness.INCLINE_READBACK_AFTER_MS - 1L
            )
        )
        assertTrue(
            freshness.inclineNeedsReadback(
                nowMs = 8_000L + TelemetryFreshness.INCLINE_READBACK_AFTER_MS
            )
        )
    }

    @Test
    fun inclineUpdateClearsReadback() {
        val freshness = connectedFreshness()
        freshness.onHeartbeat(9_000L)
        freshness.onInclineCommand(commandedPercent = 4.0, currentPercent = 0.0, nowMs = 9_000L)
        freshness.onInclineReading(9_500L)

        assertFalse(
            freshness.inclineNeedsReadback(
                nowMs = 9_000L + TelemetryFreshness.INCLINE_READBACK_AFTER_MS + 1_000L
            )
        )
    }

    @Test
    fun inclineAlreadyAtTargetDoesNotNeedReadback() {
        val freshness = connectedFreshness()
        freshness.onHeartbeat(10_000L)
        freshness.onInclineCommand(commandedPercent = 2.0, currentPercent = 2.0, nowMs = 10_000L)

        assertFalse(
            freshness.inclineNeedsReadback(
                nowMs = 10_000L + TelemetryFreshness.INCLINE_READBACK_AFTER_MS + 1_000L
            )
        )
    }

    @Test
    fun idleSilenceRequestsHealthPollWithoutAlarm() {
        val freshness = connectedFreshness()
        freshness.onHeartbeat(12_000L)

        assertFalse(
            freshness.needsHealthPoll(
                nowMs = 12_000L + TelemetryFreshness.IDLE_HEALTH_POLL_AFTER_MS - 1L,
                belt = TelemetryFreshness.BeltActivity.IDLE
            )
        )
        assertTrue(
            freshness.needsHealthPoll(
                nowMs = 12_000L + TelemetryFreshness.IDLE_HEALTH_POLL_AFTER_MS,
                belt = TelemetryFreshness.BeltActivity.IDLE
            )
        )
        assertEquals(
            TelemetryFreshness.LinkState.LIVE,
            freshness.evaluate(
                nowMs = 12_000L + TelemetryFreshness.IDLE_HEALTH_POLL_AFTER_MS,
                belt = TelemetryFreshness.BeltActivity.IDLE
            )
        )
    }

    @Test
    fun reconnectClearsStaleStreamFlag() {
        val freshness = connectedFreshness()
        freshness.onCriticalStreamEnded()
        freshness.onDisconnected()
        freshness.onConnected(11_000L)
        freshness.onHeartbeat(11_100L)

        val status = freshness.evaluate(
            nowMs = 11_200L,
            belt = TelemetryFreshness.BeltActivity.IDLE
        )

        assertEquals(TelemetryFreshness.LinkState.LIVE, status)
    }

    private fun connectedFreshness(): TelemetryFreshness {
        val freshness = TelemetryFreshness()
        freshness.onConnected(0L)
        freshness.onHeartbeat(0L)
        return freshness
    }
}
