package io.github.avikulin.thud.service

import io.github.avikulin.thud.data.entity.WorkoutStep
import io.github.avikulin.thud.data.model.WorkoutDataPoint
import io.github.avikulin.thud.domain.engine.ExecutionStep
import io.github.avikulin.thud.util.CourseGeometry

/**
 * User settings needed for FIT export metrics calculation.
 */
data class UserExportSettings(
    val hrRest: Int,
    val lthrBpm: Int,
    val ftpWatts: Int,
    val thresholdPaceKph: Double,
    val fitManufacturer: Int,
    val fitProductId: Int,
    val fitDeviceSerial: Long,
    val fitSoftwareVersion: Int
)

/**
 * Complete snapshot of run data for FIT export.
 * Captured BEFORE any cleanup to prevent race conditions.
 */
data class RunSnapshot(
    val workoutName: String,
    val startTimeMs: Long,
    val workoutData: List<WorkoutDataPoint>,
    val pauseEvents: List<PauseEvent>,
    val executionSteps: List<ExecutionStep>?,
    val originalSteps: List<WorkoutStep>?,
    val garminWorkoutId: Long? = null,
    val userSettings: UserExportSettings,
    val hrSensors: List<Pair<String, String>> = emptyList(),
    val rrIntervalsBySensor: Map<String, List<Pair<Long, Float>>> = emptyMap(),
    val activeDfaSensorMac: String = "",
    val tymewearId: String = "",
    val courseTrack: CourseGeometry.CourseTrack? = null,
    val courseName: String? = null,
    val courseTopoEnabled: Boolean = true,
    /** Null until the user (or timeout) chooses whether to keep GPS and the course map. */
    val includeCourseGps: Boolean? = null
)
