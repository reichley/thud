package io.github.avikulin.thud.service

import io.github.avikulin.thud.data.model.WorkoutDataPoint
import io.github.avikulin.thud.util.CourseGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CourseGpsExportPolicyTest {

    @Test
    fun runsWithoutACourseSkipThePrompt() {
        val snapshot = snapshot(course = false)
        assertFalse(CourseGpsExportPolicy.hasCourseOrGps(snapshot))
        assertFalse(CourseGpsExportPolicy.needsChoice(snapshot))
        assertFalse(CourseGpsExportPolicy.includeGps(snapshot, defaultInclude = true))
    }

    @Test
    fun courseRunsWaitForAChoiceUntilOneIsStored() {
        val snapshot = snapshot(course = true)
        assertTrue(CourseGpsExportPolicy.hasCourseOrGps(snapshot))
        assertTrue(CourseGpsExportPolicy.needsChoice(snapshot))
        assertTrue(CourseGpsExportPolicy.includeGps(snapshot, defaultInclude = true))
        assertFalse(CourseGpsExportPolicy.includeGps(snapshot, defaultInclude = false))

        val decided = CourseGpsExportPolicy.withChoice(snapshot, includeCourseGps = false)
        assertFalse(CourseGpsExportPolicy.needsChoice(decided))
        assertFalse(CourseGpsExportPolicy.includeGps(decided, defaultInclude = true))
    }

    @Test
    fun defaultIncludeIsYesAndTimeoutIsThirtySeconds() {
        assertTrue(CourseGpsExportPolicy.DEFAULT_INCLUDE)
        assertEquals(30_000L, CourseGpsExportPolicy.TIMEOUT_MS)
    }

    private fun snapshot(course: Boolean): RunSnapshot {
        val point = WorkoutDataPoint(
            timestampMs = 1L,
            elapsedMs = 0L,
            speedKph = 10.0,
            inclinePercent = 1.0,
            heartRateBpm = 140.0,
            distanceKm = 0.0,
            elevationGainM = 0.0,
            courseLatitude = if (course) 40.0150 else null,
            courseLongitude = if (course) -105.2705 else null,
            courseElevationM = if (course) 1655.0 else null,
            courseDistanceM = if (course) 0.0 else null
        )
        return RunSnapshot(
            workoutName = "Course",
            startTimeMs = 1L,
            workoutData = listOf(point),
            pauseEvents = emptyList(),
            executionSteps = null,
            originalSteps = null,
            userSettings = UserExportSettings(
                hrRest = 45,
                lthrBpm = 170,
                ftpWatts = 300,
                thresholdPaceKph = 12.0,
                fitManufacturer = 1,
                fitProductId = 4565,
                fitDeviceSerial = 1L,
                fitSoftwareVersion = 1
            ),
            courseTrack = if (course) {
                CourseGeometry.CourseTrack(
                    name = "Loop",
                    points = listOf(
                        CourseGeometry.TrackPoint(40.0150, -105.2705, 0.0, 1655.0, 1655.0),
                        CourseGeometry.TrackPoint(40.0154, -105.2701, 50.0, 1658.0, 1658.0)
                    ),
                    totalDistanceM = 50.0,
                    elevationGainM = 3.0
                )
            } else {
                null
            },
            courseName = if (course) "Loop" else null
        )
    }
}
