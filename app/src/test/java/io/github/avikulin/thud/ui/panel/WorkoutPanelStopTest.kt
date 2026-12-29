package io.github.avikulin.thud.ui.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Workout-panel Stop follows the console double-stop path:
 * first tap pauses a running belt, second tap ends a paused workout.
 * These cases lock enablement, command choice, in-flight taps, and failures.
 */
class WorkoutPanelStopTest {

    @Test
    fun stopIsEnabledWhileWorkoutIsRunning() {
        assertTrue(WorkoutPanelStop.isEnabled(workoutRunning = true, workoutPaused = false))
    }

    @Test
    fun stopIsEnabledWhileWorkoutIsPaused() {
        assertTrue(WorkoutPanelStop.isEnabled(workoutRunning = false, workoutPaused = true))
    }

    @Test
    fun stopIsDisabledWhenNoWorkoutIsRunningOrPaused() {
        assertFalse(WorkoutPanelStop.isEnabled(workoutRunning = false, workoutPaused = false))
    }

    @Test
    fun runningBeltIssuesPauseSoTheWorkoutCanStillBeResumed() {
        assertEquals(
            WorkoutPanelStop.Command.PAUSE_BELT,
            WorkoutPanelStop.commandFor(
                belt = WorkoutPanelStop.Belt.RUNNING,
                workoutRunning = true,
                workoutPaused = false
            )
        )
    }

    @Test
    fun pausedBeltIssuesEndSoTheRunCanBeSavedAndExported() {
        assertEquals(
            WorkoutPanelStop.Command.END_WORKOUT,
            WorkoutPanelStop.commandFor(
                belt = WorkoutPanelStop.Belt.PAUSED,
                workoutRunning = false,
                workoutPaused = true
            )
        )
    }

    @Test
    fun idleBeltIssuesNoCommand() {
        assertEquals(
            WorkoutPanelStop.Command.NONE,
            WorkoutPanelStop.commandFor(
                belt = WorkoutPanelStop.Belt.IDLE_OR_OTHER,
                workoutRunning = false,
                workoutPaused = false
            )
        )
    }

    @Test
    fun runningEngineWithAlreadyPausedBeltEndsTheWorkout() {
        assertEquals(
            WorkoutPanelStop.Command.END_WORKOUT,
            WorkoutPanelStop.commandFor(
                belt = WorkoutPanelStop.Belt.PAUSED,
                workoutRunning = true,
                workoutPaused = false
            )
        )
    }

    @Test
    fun pausedEngineWithStillRunningBeltPausesInsteadOfEnding() {
        assertEquals(
            WorkoutPanelStop.Command.PAUSE_BELT,
            WorkoutPanelStop.commandFor(
                belt = WorkoutPanelStop.Belt.RUNNING,
                workoutRunning = false,
                workoutPaused = true
            )
        )
    }

    @Test
    fun stopNeverChoosesAStartResumeOrSpeedCommand() {
        val commands = listOf(
            WorkoutPanelStop.commandFor(WorkoutPanelStop.Belt.RUNNING, true, false),
            WorkoutPanelStop.commandFor(WorkoutPanelStop.Belt.PAUSED, false, true),
            WorkoutPanelStop.commandFor(WorkoutPanelStop.Belt.IDLE_OR_OTHER, false, false)
        )
        commands.forEach { command ->
            assertTrue(
                command == WorkoutPanelStop.Command.PAUSE_BELT ||
                    command == WorkoutPanelStop.Command.END_WORKOUT ||
                    command == WorkoutPanelStop.Command.NONE
            )
        }
    }

    @Test
    fun repeatedTapWhileCommandInFlightIsIgnored() {
        val gate = WorkoutPanelStop.TapGate()
        assertTrue(gate.tryBegin())
        assertFalse(gate.tryBegin())
        gate.end()
        assertTrue(gate.tryBegin())
    }

    @Test
    fun failedPauseIsReportedAndDoesNotLookSuccessful() {
        val result = WorkoutPanelStop.execute(
            command = WorkoutPanelStop.Command.PAUSE_BELT,
            pauseBelt = { false },
            endWorkout = { error("end must not run for a pause command") }
        )
        assertEquals(WorkoutPanelStop.Result.FAILED, result)
    }

    @Test
    fun failedEndIsReportedAndDoesNotLookSuccessful() {
        val result = WorkoutPanelStop.execute(
            command = WorkoutPanelStop.Command.END_WORKOUT,
            pauseBelt = { error("pause must not run for an end command") },
            endWorkout = { false }
        )
        assertEquals(WorkoutPanelStop.Result.FAILED, result)
    }

    @Test
    fun successfulPauseReportsSuccess() {
        var paused = false
        val result = WorkoutPanelStop.execute(
            command = WorkoutPanelStop.Command.PAUSE_BELT,
            pauseBelt = { paused = true; true },
            endWorkout = { error("end must not run for a pause command") }
        )
        assertEquals(WorkoutPanelStop.Result.SUCCEEDED, result)
        assertTrue(paused)
    }

    @Test
    fun successfulEndReportsSuccess() {
        var ended = false
        val result = WorkoutPanelStop.execute(
            command = WorkoutPanelStop.Command.END_WORKOUT,
            pauseBelt = { error("pause must not run for an end command") },
            endWorkout = { ended = true; true }
        )
        assertEquals(WorkoutPanelStop.Result.SUCCEEDED, result)
        assertTrue(ended)
    }

    @Test
    fun noneCommandDoesNotTouchTheBelt() {
        val result = WorkoutPanelStop.execute(
            command = WorkoutPanelStop.Command.NONE,
            pauseBelt = { error("pause must not run") },
            endWorkout = { error("end must not run") }
        )
        assertEquals(WorkoutPanelStop.Result.IGNORED, result)
    }
}
