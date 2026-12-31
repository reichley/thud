package io.github.avikulin.thud.service

import com.ifit.glassos.workout.WorkoutState

/**
 * Owns the BLE sensor session: connect on treadmill use or an explicit sensor
 * check, keep the link through a pause, and disconnect after the idle timeout.
 */
class SensorIdleController(
    private val timeoutMs: () -> Long,
    private val nowMs: () -> Long,
    private val schedule: (delayMs: Long, task: () -> Unit) -> Any,
    private val cancel: (token: Any) -> Unit,
    private val onConnect: () -> Unit,
    private val onDisconnect: () -> Unit
) {
    var sessionActive: Boolean = false
        private set

    var lastUseAtMs: Long = 0L
        private set

    var beltState: WorkoutState = WorkoutState.WORKOUT_STATE_IDLE
        private set

    var runOrWorkoutActive: Boolean = false
        private set

    var sensorDialogOpen: Boolean = false
        private set

    var screenOn: Boolean = true
        private set

    private var pendingTimeout: Any? = null

    fun onBeltState(state: WorkoutState, runOrWorkoutActive: Boolean) {
        beltState = state
        this.runOrWorkoutActive = runOrWorkoutActive
        if (SensorConnectionPolicy.beltInUse(state) || runOrWorkoutActive) {
            noteUse()
        }
        refresh()
    }

    fun onRunStarted() {
        runOrWorkoutActive = true
        noteUse()
        refresh()
    }

    fun onRunEnded() {
        runOrWorkoutActive = false
        noteUse()
        refresh()
    }

    fun onUserRequestedSensors(dialogOpen: Boolean) {
        sensorDialogOpen = dialogOpen
        noteUse()
        refresh()
    }

    fun onSensorDialogClosed() {
        sensorDialogOpen = false
        noteUse()
        refresh()
    }

    fun onScreenOff() {
        screenOn = false
        refresh()
    }

    fun onScreenOn(
        beltState: WorkoutState,
        runOrWorkoutActive: Boolean,
        dialogOpen: Boolean
    ) {
        screenOn = true
        this.beltState = beltState
        this.runOrWorkoutActive = runOrWorkoutActive
        this.sensorDialogOpen = dialogOpen
        if (SensorConnectionPolicy.beltInUse(beltState) || runOrWorkoutActive || dialogOpen) {
            noteUse()
        }
        refresh()
    }

    fun refresh() {
        val keep = SensorConnectionPolicy.shouldKeepConnected(
            beltState = beltState,
            runOrWorkoutActive = runOrWorkoutActive,
            sensorDialogOpen = sensorDialogOpen,
            lastUseAtMs = lastUseAtMs,
            nowMs = nowMs(),
            idleTimeoutMs = timeoutMs(),
            screenOn = screenOn
        )
        if (keep) {
            cancelPendingTimeout()
            if (!sessionActive) {
                sessionActive = true
                onConnect()
            }
            scheduleIdleTimeoutIfNeeded()
        } else {
            cancelPendingTimeout()
            if (sessionActive) {
                sessionActive = false
                onDisconnect()
            }
        }
    }

    private fun noteUse() {
        lastUseAtMs = nowMs()
    }

    private fun scheduleIdleTimeoutIfNeeded() {
        if (!sessionActive) return
        if (SensorConnectionPolicy.beltInUse(beltState) || runOrWorkoutActive || sensorDialogOpen) {
            return
        }
        if (!screenOn) return
        val remaining = lastUseAtMs + timeoutMs() - nowMs()
        if (remaining <= 0L) {
            refresh()
            return
        }
        cancelPendingTimeout()
        pendingTimeout = schedule(remaining) {
            pendingTimeout = null
            refresh()
        }
    }

    private fun cancelPendingTimeout() {
        pendingTimeout?.let { cancel(it) }
        pendingTimeout = null
    }
}
