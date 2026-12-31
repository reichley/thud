package io.github.avikulin.thud.service

import com.ifit.glassos.workout.WorkoutState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Saved BLE sensors stay disconnected while the treadmill is idle.
 * They connect for belt use, an active run/pause, or an explicit sensor check.
 */
class SensorConnectionPolicyTest {

    @Test
    fun defaultIdleTimeoutIsFiveMinutes() {
        assertEquals(5, SensorConnectionPolicy.DEFAULT_IDLE_TIMEOUT_MINUTES)
        assertEquals(5, ServiceStateHolder().sensorIdleTimeoutMinutes)
        assertEquals(5, SettingsManager.DEFAULT_SENSOR_IDLE_TIMEOUT_MINUTES)
        assertEquals(5 * 60_000L, SensorConnectionPolicy.timeoutMs(5))
    }

    @Test
    fun timeoutOptionsIncludeTheDefault() {
        assertTrue(SensorConnectionPolicy.IDLE_TIMEOUT_OPTIONS_MINUTES.contains(5))
        assertEquals(5, SensorConnectionPolicy.clampTimeoutMinutes(5))
        assertEquals(1, SensorConnectionPolicy.clampTimeoutMinutes(1))
        assertEquals(30, SensorConnectionPolicy.clampTimeoutMinutes(30))
        assertEquals(5, SensorConnectionPolicy.clampTimeoutMinutes(0))
        assertEquals(5, SensorConnectionPolicy.clampTimeoutMinutes(99))
    }

    @Test
    fun idleStartupDoesNotKeepSensorsConnected() {
        assertFalse(
            SensorConnectionPolicy.shouldKeepConnected(
                beltState = WorkoutState.WORKOUT_STATE_IDLE,
                runOrWorkoutActive = false,
                sensorDialogOpen = false,
                lastUseAtMs = 0L,
                nowMs = 10_000L,
                idleTimeoutMs = SensorConnectionPolicy.timeoutMs(5),
                screenOn = true
            )
        )
    }

    @Test
    fun runningAndPausedKeepSensorsConnected() {
        val timeout = SensorConnectionPolicy.timeoutMs(5)
        assertTrue(
            SensorConnectionPolicy.shouldKeepConnected(
                beltState = WorkoutState.WORKOUT_STATE_RUNNING,
                runOrWorkoutActive = true,
                sensorDialogOpen = false,
                lastUseAtMs = 0L,
                nowMs = 1L,
                idleTimeoutMs = timeout,
                screenOn = true
            )
        )
        assertTrue(
            SensorConnectionPolicy.shouldKeepConnected(
                beltState = WorkoutState.WORKOUT_STATE_PAUSED,
                runOrWorkoutActive = true,
                sensorDialogOpen = false,
                lastUseAtMs = 1L,
                nowMs = 1L + timeout + 60_000L,
                idleTimeoutMs = timeout,
                screenOn = true
            )
        )
    }

    @Test
    fun activeRunKeepsSensorsEvenIfBeltStateLooksIdle() {
        assertTrue(
            SensorConnectionPolicy.shouldKeepConnected(
                beltState = WorkoutState.WORKOUT_STATE_IDLE,
                runOrWorkoutActive = true,
                sensorDialogOpen = false,
                lastUseAtMs = 0L,
                nowMs = 1L,
                idleTimeoutMs = SensorConnectionPolicy.timeoutMs(5),
                screenOn = true
            )
        )
    }

    @Test
    fun userSensorCheckKeepsConnectionUntilIdleTimeout() {
        val timeout = SensorConnectionPolicy.timeoutMs(5)
        val requestedAt = 1_000L
        assertTrue(
            SensorConnectionPolicy.shouldKeepConnected(
                beltState = WorkoutState.WORKOUT_STATE_IDLE,
                runOrWorkoutActive = false,
                sensorDialogOpen = false,
                lastUseAtMs = requestedAt,
                nowMs = requestedAt + timeout - 1L,
                idleTimeoutMs = timeout,
                screenOn = true
            )
        )
        assertFalse(
            SensorConnectionPolicy.shouldKeepConnected(
                beltState = WorkoutState.WORKOUT_STATE_IDLE,
                runOrWorkoutActive = false,
                sensorDialogOpen = false,
                lastUseAtMs = requestedAt,
                nowMs = requestedAt + timeout,
                idleTimeoutMs = timeout,
                screenOn = true
            )
        )
    }

    @Test
    fun openSensorDialogKeepsConnectionPastTheIdleTimeout() {
        val timeout = SensorConnectionPolicy.timeoutMs(5)
        assertTrue(
            SensorConnectionPolicy.shouldKeepConnected(
                beltState = WorkoutState.WORKOUT_STATE_IDLE,
                runOrWorkoutActive = false,
                sensorDialogOpen = true,
                lastUseAtMs = 1L,
                nowMs = 1L + timeout + 1L,
                idleTimeoutMs = timeout,
                screenOn = true
            )
        )
    }

    @Test
    fun screenOffDropsTheIdleSession() {
        assertFalse(
            SensorConnectionPolicy.shouldKeepConnected(
                beltState = WorkoutState.WORKOUT_STATE_IDLE,
                runOrWorkoutActive = false,
                sensorDialogOpen = false,
                lastUseAtMs = 1L,
                nowMs = 2L,
                idleTimeoutMs = SensorConnectionPolicy.timeoutMs(5),
                screenOn = false
            )
        )
    }

    @Test
    fun liveSensorDataIsAcceptedOnlyWhileTheSessionIsActive() {
        assertTrue(SensorConnectionPolicy.shouldAcceptLiveData(sessionActive = true))
        assertFalse(SensorConnectionPolicy.shouldAcceptLiveData(sessionActive = false))
    }
}
