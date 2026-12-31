package io.github.avikulin.thud.service

import com.ifit.glassos.workout.WorkoutState

/**
 * When saved BLE sensors may stay connected.
 *
 * Idle default: 5 minutes after the belt stops, a run ends, or the user last
 * checked a sensor tile / dialog. Running, paused, and an unfinished run never
 * drop the session. Screen-off still disconnects immediately.
 */
object SensorConnectionPolicy {
    const val DEFAULT_IDLE_TIMEOUT_MINUTES = 5
    val IDLE_TIMEOUT_OPTIONS_MINUTES = listOf(1, 2, 5, 10, 15, 30)

    fun clampTimeoutMinutes(minutes: Int): Int {
        return if (minutes in IDLE_TIMEOUT_OPTIONS_MINUTES) {
            minutes
        } else {
            DEFAULT_IDLE_TIMEOUT_MINUTES
        }
    }

    fun timeoutMs(minutes: Int): Long = clampTimeoutMinutes(minutes) * 60_000L

    fun beltInUse(beltState: WorkoutState): Boolean {
        return beltState == WorkoutState.WORKOUT_STATE_RUNNING ||
            beltState == WorkoutState.WORKOUT_STATE_PAUSED
    }

    fun shouldKeepConnected(
        beltState: WorkoutState,
        runOrWorkoutActive: Boolean,
        sensorDialogOpen: Boolean,
        lastUseAtMs: Long,
        nowMs: Long,
        idleTimeoutMs: Long,
        screenOn: Boolean
    ): Boolean {
        if (!screenOn) return false
        if (beltInUse(beltState)) return true
        if (runOrWorkoutActive) return true
        if (sensorDialogOpen) return true
        if (lastUseAtMs <= 0L) return false
        val elapsed = nowMs - lastUseAtMs
        if (elapsed < 0L) return true
        return elapsed < idleTimeoutMs
    }

    fun shouldAcceptLiveData(sessionActive: Boolean): Boolean = sessionActive
}
