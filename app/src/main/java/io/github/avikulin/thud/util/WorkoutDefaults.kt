package io.github.avikulin.thud.util

import io.github.avikulin.thud.domain.model.StepType

/**
 * Default workout-step values shared by the editor and Garmin import.
 * Paces are fractions of the user's threshold pace so new steps stay consistent.
 */
object WorkoutDefaults {

    /**
     * Default pace (kph) for a step type, derived from threshold pace.
     * Matches the workout editor's new-step defaults.
     */
    fun defaultPaceKph(type: StepType, thresholdPaceKph: Double): Double {
        return when (type) {
            StepType.WARMUP, StepType.COOLDOWN -> thresholdPaceKph * 0.65  // Zone 1
            StepType.RECOVER -> thresholdPaceKph * 0.75                     // Zone 2
            StepType.RUN -> thresholdPaceKph * 0.88                         // Zone 3
            StepType.REST -> 0.0                                            // Treadmill minimum
            StepType.REPEAT -> 0.0                                          // N/A
        }
    }
}
