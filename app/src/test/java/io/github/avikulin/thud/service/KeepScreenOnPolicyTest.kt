package io.github.avikulin.thud.service

import com.ifit.glassos.workout.WorkoutState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Screen stays on only while the belt is running, independent of HUD visibility.
 * Hidden overlays must not let the console time out and drop HR / Stryd / Tymewear.
 */
class KeepScreenOnPolicyTest {

    @Test
    fun keepsScreenOnOnlyWhileBeltIsRunning() {
        assertTrue(KeepScreenOnPolicy.shouldKeepScreenOn(WorkoutState.WORKOUT_STATE_RUNNING))
        assertFalse(KeepScreenOnPolicy.shouldKeepScreenOn(WorkoutState.WORKOUT_STATE_PAUSED))
        assertFalse(KeepScreenOnPolicy.shouldKeepScreenOn(WorkoutState.WORKOUT_STATE_IDLE))
        assertFalse(KeepScreenOnPolicy.shouldKeepScreenOn(WorkoutState.WORKOUT_STATE_UNKNOWN))
    }
}
