package io.github.avikulin.thud.service

import io.github.avikulin.thud.util.CourseGps

/**
 * End-of-run choice for writing course GPS and uploading the course map photo.
 *
 * Runs without a course skip the prompt. Course runs keep a durable pending
 * snapshot until the user answers or the timeout applies the remembered default.
 */
object CourseGpsExportPolicy {
    const val DEFAULT_INCLUDE = true
    const val TIMEOUT_MS = 30_000L

    fun hasCourseOrGps(snapshot: RunSnapshot): Boolean {
        if (snapshot.courseTrack?.isEmpty == false) return true
        if (!snapshot.courseName.isNullOrBlank()) return true
        return snapshot.workoutData.any { CourseGps.hasFix(it) }
    }

    fun needsChoice(snapshot: RunSnapshot): Boolean {
        return hasCourseOrGps(snapshot) && snapshot.includeCourseGps == null
    }

    fun includeGps(snapshot: RunSnapshot, defaultInclude: Boolean = DEFAULT_INCLUDE): Boolean {
        if (!hasCourseOrGps(snapshot)) return false
        return snapshot.includeCourseGps ?: defaultInclude
    }

    fun withChoice(snapshot: RunSnapshot, includeCourseGps: Boolean): RunSnapshot {
        return if (snapshot.includeCourseGps == includeCourseGps) {
            snapshot
        } else {
            snapshot.copy(includeCourseGps = includeCourseGps)
        }
    }
}
