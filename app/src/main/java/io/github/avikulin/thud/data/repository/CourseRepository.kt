package io.github.avikulin.thud.data.repository

import io.github.avikulin.thud.data.db.CourseDao
import io.github.avikulin.thud.data.entity.Course
import io.github.avikulin.thud.util.CourseGeometry
import io.github.avikulin.thud.util.CoursePointCodec
import io.github.avikulin.thud.util.GpxParser

/**
 * Persist imported GPX / Garmin courses for the active profile database.
 */
class CourseRepository(private val courseDao: CourseDao) {

    suspend fun listCourses(): List<Course> = courseDao.getAll()

    suspend fun getCourse(id: Long): Course? = courseDao.getById(id)

    suspend fun markUsed(id: Long) {
        courseDao.touchLastUsed(id, System.currentTimeMillis())
    }

    suspend fun delete(id: Long) {
        courseDao.deleteById(id)
    }

    /**
     * Parse GPX, build a processed track for summary stats, and insert or
     * update a Garmin course with the same [garminCourseId].
     */
    suspend fun importGpx(
        gpxXml: String,
        fallbackName: String,
        source: String,
        garminCourseId: Long? = null
    ): Course {
        val parsed = GpxParser.parse(gpxXml)
        if (parsed.points.size < 2) {
            throw IllegalArgumentException("GPX file has fewer than 2 usable points")
        }
        val name = parsed.name?.takeIf { it.isNotBlank() } ?: fallbackName
        return savePoints(name, parsed.points, source, garminCourseId)
    }

    suspend fun importPoints(
        name: String,
        points: List<GpxParser.RawPoint>,
        source: String,
        garminCourseId: Long? = null
    ): Course {
        if (points.size < 2) {
            throw IllegalArgumentException("Course has fewer than 2 usable points")
        }
        return savePoints(name, points, source, garminCourseId)
    }

    private suspend fun savePoints(
        name: String,
        points: List<GpxParser.RawPoint>,
        source: String,
        garminCourseId: Long?
    ): Course {
        val track = CourseGeometry.buildTrack(points, name)
        if (track.isEmpty) {
            throw IllegalArgumentException("Course distance is too short")
        }
        val json = CoursePointCodec.encode(points)
        val existing = garminCourseId?.let { courseDao.getByGarminId(it) }
        return if (existing != null) {
            val updated = existing.copy(
                name = name,
                source = source,
                pointsJson = json,
                distanceMeters = track.totalDistanceM,
                elevationGainMeters = track.elevationGainM,
                importedAt = System.currentTimeMillis()
            )
            courseDao.update(updated)
            updated
        } else {
            val course = Course(
                name = name,
                garminCourseId = garminCourseId,
                source = source,
                pointsJson = json,
                distanceMeters = track.totalDistanceM,
                elevationGainMeters = track.elevationGainM
            )
            val id = courseDao.insert(course)
            course.copy(id = id)
        }
    }

    fun trackFor(course: Course): CourseGeometry.CourseTrack {
        val points = CoursePointCodec.decode(course.pointsJson)
        return CourseGeometry.buildTrack(points, course.name)
    }
}
