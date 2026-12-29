package io.github.avikulin.thud.ui.panel

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Workout-panel Stop uses the same double-stop path as the console and FTMS:
 * a running belt is paused first, and a paused workout is then ended.
 * Pause and end never start the belt or change speed/incline.
 */
object WorkoutPanelStop {

    enum class Belt {
        RUNNING,
        PAUSED,
        IDLE_OR_OTHER
    }

    enum class Command {
        PAUSE_BELT,
        END_WORKOUT,
        NONE
    }

    enum class Result {
        SUCCEEDED,
        FAILED,
        IGNORED
    }

    fun isEnabled(workoutRunning: Boolean, workoutPaused: Boolean): Boolean =
        workoutRunning || workoutPaused

    fun commandFor(
        belt: Belt,
        workoutRunning: Boolean,
        workoutPaused: Boolean
    ): Command {
        if (!isEnabled(workoutRunning, workoutPaused)) return Command.NONE
        return when (belt) {
            Belt.RUNNING -> Command.PAUSE_BELT
            Belt.PAUSED -> Command.END_WORKOUT
            Belt.IDLE_OR_OTHER -> Command.NONE
        }
    }

    fun execute(
        command: Command,
        pauseBelt: () -> Boolean,
        endWorkout: () -> Boolean
    ): Result {
        return when (command) {
            Command.PAUSE_BELT -> if (pauseBelt()) Result.SUCCEEDED else Result.FAILED
            Command.END_WORKOUT -> if (endWorkout()) Result.SUCCEEDED else Result.FAILED
            Command.NONE -> Result.IGNORED
        }
    }

    /** Drops extra taps while a pause or end command is still in flight. */
    class TapGate {
        private val inFlight = AtomicBoolean(false)

        fun tryBegin(): Boolean = inFlight.compareAndSet(false, true)

        fun end() {
            inFlight.set(false)
        }
    }
}
