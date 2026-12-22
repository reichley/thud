package io.github.avikulin.thud.service.garmin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class GarminWorkoutClientParseTest {

    private val today = LocalDate.of(2026, 12, 22)

    @Test
    fun calendarParserKeepsUpcomingRunningWorkouts() {
        val json = """
            {
              "calendarItems": [
                { "itemType": "workout", "workoutId": 11, "title": "Tempo", "date": "2026-12-23", "sportTypeKey": "running" },
                { "itemType": "workout", "workoutId": 12, "title": "Ride", "date": "2026-12-23", "sportTypeKey": "cycling" },
                { "itemType": "activity", "workoutId": 13, "title": "Done", "date": "2026-12-23", "sportTypeKey": "running" },
                { "itemType": "workout", "workoutId": 14, "title": "Yesterday", "date": "2026-12-21", "sportTypeKey": "running" },
                { "itemType": "workout", "title": "No id", "date": "2026-12-24", "sportTypeKey": "running" }
              ]
            }
        """.trimIndent()
        val parsed = GarminWorkoutClient.parseCalendarMonth(json, today)
        assertEquals(1, parsed.size)
        assertEquals(11L, parsed[0].workoutId)
        assertEquals("Tempo", parsed[0].name)
        assertEquals("2026-12-23", parsed[0].date)
    }

    @Test
    fun scheduleParserAndMergeDedupByWorkoutIdAndDate() {
        val scheduleJson = """
            [
              {
                "calendarDate": "2026-12-23",
                "workout": {
                  "workoutId": 11,
                  "workoutName": "Tempo",
                  "sportType": { "sportTypeKey": "running" }
                }
              },
              {
                "calendarDate": "2026-12-24",
                "workout": {
                  "workoutId": 21,
                  "workoutName": "Coach Easy",
                  "sportType": { "sportTypeKey": "treadmill_running" }
                }
              }
            ]
        """.trimIndent()
        val calendar = listOf(
            GarminScheduledWorkout(11, "Tempo", "2026-12-23", "running")
        )
        val schedule = GarminWorkoutClient.parseSchedulePeriod(scheduleJson, today)
        val merged = GarminWorkoutClient.mergeScheduled(calendar, schedule)
        assertEquals(2, merged.size)
        assertEquals(listOf(11L, 21L), merged.map { it.workoutId })
    }

    @Test
    fun emptyOrInvalidScheduleFailsGracefully() {
        assertTrue(GarminWorkoutClient.parseSchedulePeriod("", today).isEmpty())
        assertTrue(GarminWorkoutClient.parseSchedulePeriod("not-json", today).isEmpty())
        assertTrue(GarminWorkoutClient.parseWorkoutLibrary("").isEmpty())
    }

    @Test
    fun libraryParserKeepsRunningWorkouts() {
        val json = """
            [
              { "workoutId": 5, "workoutName": "Library Run", "sportType": { "sportTypeKey": "running" }, "estimatedDurationInSecs": 1800 },
              { "workoutId": 6, "workoutName": "Pool", "sportType": { "sportTypeKey": "lap_swimming" } }
            ]
        """.trimIndent()
        val parsed = GarminWorkoutClient.parseWorkoutLibrary(json)
        assertEquals(1, parsed.size)
        assertEquals(5L, parsed[0].workoutId)
        assertEquals(1800, parsed[0].estimatedDurationSeconds)
    }
}
