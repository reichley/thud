package io.github.avikulin.thud.service

import com.ifit.glassos.workout.WorkoutState

/**
 * Keep the console awake only while the belt is running.
 * Overlay visibility is irrelevant: hidden HUD must not let the screen time out.
 */
object KeepScreenOnPolicy {
    fun shouldKeepScreenOn(workoutState: WorkoutState): Boolean {
        return workoutState == WorkoutState.WORKOUT_STATE_RUNNING
    }
}
