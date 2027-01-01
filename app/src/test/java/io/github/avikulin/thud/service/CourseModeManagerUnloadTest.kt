package io.github.avikulin.thud.service

import io.github.avikulin.thud.data.db.CourseDao
import io.github.avikulin.thud.data.entity.Course
import io.github.avikulin.thud.data.repository.CourseRepository
import io.github.avikulin.thud.util.CourseGeometry
import io.github.avikulin.thud.util.CoursePointCodec
import io.github.avikulin.thud.util.GpxParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CourseModeManagerUnloadTest {

    private lateinit var dao: UnloadFakeCourseDao
    private lateinit var prefs: UnloadFakeSharedPreferences
    private lateinit var state: ServiceStateHolder
    private var runDistanceM = 0.0
    private var runInProgress = false
    private val inclineCommands = mutableListOf<Double>()
    private lateinit var manager: CourseModeManager

    @Before
    fun setUp() {
        dao = UnloadFakeCourseDao()
        prefs = UnloadFakeSharedPreferences()
        state = ServiceStateHolder().apply { currentSpeedKph = 10.0 }
        runDistanceM = 0.0
        runInProgress = false
        inclineCommands.clear()
        manager = newManager()
    }

    @Test
    fun unloadClearsLoadedCourseAndReturnsEmptySnapshot() = runBlocking {
        val course = insertClimbCourse(id = 1L)
        manager.selectCourse(course.id)
        runDistanceM = 1_500.0
        manager.seekToCourseDistance(3_000.0)

        manager.unloadCourse()

        val snapshot = manager.snapshot()
        assertNull(manager.selectedCourseId)
        assertNull(manager.loadedCourse)
        assertNull(manager.track)
        assertNull(snapshot.courseId)
        assertNull(snapshot.courseName)
        assertNull(snapshot.track)
        assertNull(snapshot.sample)
        assertEquals(0.0, snapshot.distanceM, 0.0)
        assertEquals(0.0, manager.courseDistanceOffsetM, 0.0)
        assertFalse(manager.ownsIncline())
    }

    @Test
    fun unloadKeepsTheSavedCourseInTheList() = runBlocking {
        val course = insertClimbCourse(id = 1L)
        manager.selectCourse(course.id)

        manager.unloadCourse()

        val saved = manager.listSavedCourses()
        assertEquals(1, saved.size)
        assertEquals(course.id, saved.single().id)
        assertEquals(course.name, saved.single().name)
    }

    @Test
    fun unloadStaysUnloadedAfterRestoreOnANewManager() = runBlocking {
        val course = insertClimbCourse(id = 1L)
        manager.selectCourse(course.id)
        manager.unloadCourse()

        val restored = newManager()
        restored.restoreSelectedCourse()

        assertNull(restored.selectedCourseId)
        assertNull(restored.loadedCourse)
        assertNull(restored.track)
        assertFalse(prefs.contains(SettingsManager.PREF_COURSE_SELECTED_ID))
    }

    @Test
    fun unloadMidRunResetsInclineToZeroWhenCourseOwnedIncline() = runBlocking {
        val course = insertClimbCourse(id = 1L)
        manager.selectCourse(course.id)
        manager.setAutoIncline(true)
        runInProgress = true
        runDistanceM = 2_000.0
        manager.tick(nowMs = 1_000L)
        assertTrue("setup should have commanded Auto-Incline", inclineCommands.isNotEmpty())
        inclineCommands.clear()

        manager.unloadCourse()
        manager.tick(nowMs = 2_000L)
        manager.tick(forceIncline = true, nowMs = 3_000L)

        assertEquals(
            "course-owned mid-run unload must command 0% once, got $inclineCommands",
            listOf(0.0),
            inclineCommands
        )
        assertFalse(manager.ownsIncline())
        assertTrue(manager.autoIncline)
        assertEquals(2_000.0, runDistanceM, 0.0)
    }

    @Test
    fun unloadMidRunDoesNotCommandInclineWhenAutoInclineWasOff() = runBlocking {
        val course = insertClimbCourse(id = 1L)
        manager.selectCourse(course.id)
        manager.setAutoIncline(false)
        runInProgress = true
        runDistanceM = 2_000.0
        inclineCommands.clear()

        manager.unloadCourse()
        manager.tick(nowMs = 2_000L)

        assertTrue(
            "manual or workout incline must stay put when the course was not controlling it, got $inclineCommands",
            inclineCommands.isEmpty()
        )
        assertFalse(manager.ownsIncline())
    }

    @Test
    fun unloadWhileIdleDoesNotCommandInclineEvenWithAutoInclineOn() = runBlocking {
        val course = insertClimbCourse(id = 1L)
        manager.selectCourse(course.id)
        manager.setAutoIncline(true)
        runInProgress = false
        inclineCommands.clear()

        manager.unloadCourse()

        assertTrue(
            "idle unload must not send an incline command, got $inclineCommands",
            inclineCommands.isEmpty()
        )
        assertFalse(manager.ownsIncline())
    }

    @Test
    fun unloadDoesNotChangeRecordedRunDistance() = runBlocking {
        val course = insertClimbCourse(id = 1L)
        manager.selectCourse(course.id)
        runDistanceM = 2_400.0

        manager.unloadCourse()

        assertEquals(2_400.0, runDistanceM, 0.0)
    }

    @Test
    fun deleteRemovesTheSavedCourseLocally() = runBlocking {
        val keep = insertClimbCourse(id = 1L, name = "Keep")
        val drop = insertClimbCourse(id = 2L, name = "Drop")
        manager.selectCourse(keep.id)

        manager.deleteCourse(drop.id)

        val saved = manager.listSavedCourses()
        assertEquals(listOf(keep.id), saved.map { it.id })
        assertEquals(keep.id, manager.loadedCourse?.id)
        assertEquals(keep.id, manager.selectedCourseId)
    }

    @Test
    fun deletingTheLoadedCourseMidRunResetsInclineWhenCourseOwnedIt() = runBlocking {
        val course = insertClimbCourse(id = 1L)
        manager.selectCourse(course.id)
        manager.setAutoIncline(true)
        runInProgress = true
        runDistanceM = 1_000.0
        manager.tick(nowMs = 1_000L)
        inclineCommands.clear()

        manager.deleteCourse(course.id)
        manager.tick(nowMs = 2_000L)

        assertTrue(manager.listSavedCourses().isEmpty())
        assertNull(manager.selectedCourseId)
        assertNull(manager.loadedCourse)
        assertNull(manager.track)
        assertFalse(manager.ownsIncline())
        assertEquals(
            "deleting the loaded course mid-run must command 0% once, got $inclineCommands",
            listOf(0.0),
            inclineCommands
        )
        assertEquals(1_000.0, runDistanceM, 0.0)
    }

    @Test
    fun deletedLoadedCourseStaysUnloadedAfterRestore() = runBlocking {
        val course = insertClimbCourse(id = 1L)
        manager.selectCourse(course.id)
        manager.deleteCourse(course.id)

        val restored = newManager()
        restored.restoreSelectedCourse()

        assertNull(restored.selectedCourseId)
        assertNull(restored.track)
        assertTrue(restored.listSavedCourses().isEmpty())
    }

    private fun newManager(): CourseModeManager {
        return CourseModeManager(
            prefs = prefs,
            state = state,
            repository = CourseRepository(dao),
            setTreadmillIncline = { percent ->
                inclineCommands.add(percent)
                true
            },
            getDistanceMeters = { runDistanceM },
            isRunInProgress = { runInProgress }
        )
    }

    private suspend fun insertClimbCourse(id: Long, name: String = "Climb"): Course {
        val points = northboundPoints(lengthM = 8_000.0, startEle = 100.0, endEle = 500.0)
        val track = CourseGeometry.buildTrack(points, name)
        val course = Course(
            id = id,
            name = name,
            source = Course.SOURCE_GPX,
            pointsJson = CoursePointCodec.encode(points),
            distanceMeters = track.totalDistanceM,
            elevationGainMeters = track.elevationGainM
        )
        dao.courses[id] = course
        return course
    }

    private fun northboundPoints(lengthM: Double, startEle: Double, endEle: Double): List<GpxParser.RawPoint> {
        val steps = 16
        val latSpan = lengthM / 111_195.0
        return (0..steps).map { i ->
            val t = i / steps.toDouble()
            GpxParser.RawPoint(
                latitude = latSpan * t,
                longitude = 0.0,
                elevationM = startEle + (endEle - startEle) * t
            )
        }
    }
}

private class UnloadFakeCourseDao : CourseDao {
    val courses = mutableMapOf<Long, Course>()

    override suspend fun getAll(): List<Course> = courses.values.toList()
    override suspend fun getById(id: Long): Course? = courses[id]
    override suspend fun getByGarminId(garminCourseId: Long): Course? =
        courses.values.firstOrNull { it.garminCourseId == garminCourseId }
    override suspend fun insert(course: Course): Long {
        courses[course.id] = course
        return course.id
    }
    override suspend fun update(course: Course) {
        courses[course.id] = course
    }
    override suspend fun touchLastUsed(id: Long, usedAt: Long) {
        val existing = courses[id] ?: return
        courses[id] = existing.copy(lastUsedAt = usedAt)
    }
    override suspend fun deleteById(id: Long) {
        courses.remove(id)
    }
}

private class UnloadFakeSharedPreferences : android.content.SharedPreferences {
    private val values = mutableMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> = values
    override fun getString(key: String?, defValue: String?): String? =
        values[key] as? String ?: defValue
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        @Suppress("UNCHECKED_CAST")
        (values[key] as? MutableSet<String>) ?: defValues
    override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
    override fun contains(key: String?): Boolean = values.containsKey(key)
    override fun edit(): android.content.SharedPreferences.Editor = Editor()
    override fun registerOnSharedPreferenceChangeListener(
        listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener?
    ) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(
        listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener?
    ) = Unit

    private inner class Editor : android.content.SharedPreferences.Editor {
        private val pending = mutableMapOf<String, Any?>()
        private val removals = mutableSetOf<String>()
        private var clearAll = false

        override fun putString(key: String?, value: String?) = apply { pending[key!!] = value }
        override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { pending[key!!] = values }
        override fun putInt(key: String?, value: Int) = apply { pending[key!!] = value }
        override fun putLong(key: String?, value: Long) = apply { pending[key!!] = value }
        override fun putFloat(key: String?, value: Float) = apply { pending[key!!] = value }
        override fun putBoolean(key: String?, value: Boolean) = apply { pending[key!!] = value }
        override fun remove(key: String?) = apply { removals.add(key!!) }
        override fun clear() = apply { clearAll = true }
        override fun commit(): Boolean {
            apply()
            return true
        }
        override fun apply() {
            if (clearAll) values.clear()
            removals.forEach { values.remove(it) }
            values.putAll(pending)
            pending.clear()
            removals.clear()
            clearAll = false
        }
    }
}
