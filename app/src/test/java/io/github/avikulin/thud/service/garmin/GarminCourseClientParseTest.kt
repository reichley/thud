package io.github.avikulin.thud.service.garmin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GarminCourseClientParseTest {

    @Test
    fun parsesBareCourseArray() {
        val json = """
            [
              { "courseId": 11, "courseName": "Ridge", "distanceInMeters": 5200.5, "elevationGainInMeters": 140 },
              { "courseId": 0, "courseName": "skip" },
              { "courseId": 11, "courseName": "dup" }
            ]
        """.trimIndent()
        val parsed = GarminCourseClient.parseCourseList(json)
        assertEquals(1, parsed.size)
        assertEquals(11L, parsed[0].courseId)
        assertEquals("Ridge", parsed[0].name)
        assertEquals(5200.5, parsed[0].distanceMeters!!, 0.01)
        assertEquals(140.0, parsed[0].elevationGainMeters!!, 0.01)
    }

    @Test
    fun parsesCoursesForUserEnvelope() {
        val json = """
            {
              "coursesForUser": [
                { "courseId": 42, "courseName": "Park Loop", "distanceMeter": 3000 }
              ]
            }
        """.trimIndent()
        val parsed = GarminCourseClient.parseCourseList(json)
        assertEquals(1, parsed.size)
        assertEquals(42L, parsed[0].courseId)
        assertEquals("Park Loop", parsed[0].name)
        assertEquals(3000.0, parsed[0].distanceMeters!!, 0.01)
    }

    @Test
    fun parsesGeoPointsFromCourseDetail() {
        val json = """
            {
              "courseName": "Detail",
              "geoPoints": [
                { "latitude": 40.0, "longitude": -105.0, "elevation": 1600.0, "distance": 0 },
                { "latitude": 40.001, "longitude": -105.0, "elevation": 1610.0, "distance": 111 }
              ]
            }
        """.trimIndent()
        val points = GarminCourseClient.parseGeoPoints(json)
        assertEquals(2, points.size)
        assertEquals(40.0, points[0].latitude, 0.0)
        assertEquals(-105.0, points[0].longitude, 0.0)
        assertEquals(1600.0, points[0].elevationM!!, 0.0)
        assertEquals("Detail", GarminCourseClient.parseCourseName(json))
    }

    @Test
    fun displayNameAndGpxDetection() {
        assertEquals("runner", GarminCourseClient.parseDisplayName("""{"displayName":"runner"}"""))
        assertTrue(GarminCourseClient.looksLikeGpx("""<?xml version="1.0"?><gpx></gpx>"""))
        assertTrue(GarminCourseClient.parseCourseList("").isEmpty())
        assertTrue(GarminCourseClient.parseCourseList("not-json").isEmpty())
        assertTrue(GarminCourseClient.parseGeoPoints("{}").isEmpty())
    }
}
