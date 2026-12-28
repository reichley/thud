package io.github.avikulin.thud.service

import io.github.avikulin.thud.data.db.CourseDao
import io.github.avikulin.thud.data.entity.Course
import io.github.avikulin.thud.data.repository.CourseRepository
import io.github.avikulin.thud.util.CourseGeometry
import io.github.avikulin.thud.util.CoursePointCodec
import io.github.avikulin.thud.util.GpxParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CourseModeManagerSeekTest {

    private lateinit var dao: FakeCourseDao
    private lateinit var prefs: FakeSharedPreferences
    private lateinit var state: ServiceStateHolder
    private var runDistanceM = 0.0
    private val inclineCommands = mutableListOf<Double>()
    private lateinit var manager: CourseModeManager
    private var stateChangedCount = 0

    @Before
    fun setUp() {
        dao = FakeCourseDao()
        prefs = FakeSharedPreferences()
        state = ServiceStateHolder()
        runDistanceM = 0.0
        inclineCommands.clear()
        stateChangedCount = 0
        manager = CourseModeManager(
            prefs = prefs,
            state = state,
            repository = CourseRepository(dao),
            setTreadmillIncline = { percent ->
                inclineCommands.add(percent)
                true
            },
            getDistanceMeters = { runDistanceM }
        )
        manager.onStateChanged = { stateChangedCount++ }
    }

    @Test
    fun dropInBeforeMovingThenRunAdvancesFromTheDroppedPoint() = runBlocking {
        val course = insertFlatCourse(id = 1L, lengthM = 12_000.0)
        manager.selectCourse(course.id)

        manager.seekToCourseDistance(5_000.0)
        assertEquals(5_000.0, manager.snapshot().distanceM, 1.0)
        assertEquals(0.0, runDistanceM, 0.0)

        runDistanceM = 500.0
        assertEquals(5_500.0, manager.snapshot().distanceM, 1.0)
        assertEquals(500.0, runDistanceM, 0.0)
    }

    @Test
    fun dropInForwardMidRunThenContinueFromTheNewPoint() = runBlocking {
        val course = insertFlatCourse(id = 1L, lengthM = 12_000.0)
        manager.selectCourse(course.id)
        runDistanceM = 2_000.0

        manager.seekToCourseDistance(10_000.0)
        assertEquals(10_000.0, manager.snapshot().distanceM, 1.0)

        runDistanceM = 2_300.0
        assertEquals(10_300.0, manager.snapshot().distanceM, 1.0)
        assertEquals(2_300.0, runDistanceM, 0.0)
    }

    @Test
    fun dropInBackwardMidRunThenContinueFromTheNewPoint() = runBlocking {
        val course = insertFlatCourse(id = 1L, lengthM = 12_000.0)
        manager.selectCourse(course.id)
        runDistanceM = 5_000.0

        manager.seekToCourseDistance(1_000.0)
        assertEquals(1_000.0, manager.snapshot().distanceM, 1.0)

        runDistanceM = 5_200.0
        assertEquals(1_200.0, manager.snapshot().distanceM, 1.0)
        assertEquals(5_200.0, runDistanceM, 0.0)
    }

    @Test
    fun seekClampsToTheCourseBounds() = runBlocking {
        val course = insertFlatCourse(id = 1L, lengthM = 8_000.0)
        manager.selectCourse(course.id)
        val total = manager.snapshot().track!!.totalDistanceM

        manager.seekToCourseDistance(-250.0)
        assertEquals(0.0, manager.snapshot().distanceM, 0.01)

        manager.seekToCourseDistance(total + 1_000.0)
        assertEquals(total, manager.snapshot().distanceM, 0.01)
    }

    @Test
    fun onRunResetClearsTheDropInOffset() = runBlocking {
        val course = insertFlatCourse(id = 1L, lengthM = 12_000.0)
        manager.selectCourse(course.id)
        manager.seekToCourseDistance(5_000.0)
        assertEquals(5_000.0, manager.snapshot().distanceM, 1.0)

        runDistanceM = 0.0
        manager.onRunReset()
        assertEquals(0.0, manager.snapshot().distanceM, 0.01)
    }

    @Test
    fun selectingANewCourseClearsTheDropInOffset() = runBlocking {
        val first = insertFlatCourse(id = 1L, lengthM = 12_000.0)
        val second = insertFlatCourse(id = 2L, lengthM = 9_000.0, name = "Second")
        manager.selectCourse(first.id)
        manager.seekToCourseDistance(4_000.0)
        assertEquals(4_000.0, manager.snapshot().distanceM, 1.0)

        manager.selectCourse(second.id)
        assertEquals(0.0, manager.snapshot().distanceM, 0.01)
        assertEquals(second.id, manager.snapshot().courseId)
    }

    @Test
    fun seekCommandsAutoInclineAtTheDroppedInGradeWhenEnabled() = runBlocking {
        val course = insertClimbCourse(id = 1L)
        manager.selectCourse(course.id)
        state.currentSpeedKph = 10.0
        manager.setAutoIncline(true)
        inclineCommands.clear()

        val dropInM = manager.snapshot().track!!.totalDistanceM * 0.75
        manager.seekToCourseDistance(dropInM)

        assertTrue("expected an immediate incline command after drop-in", inclineCommands.isNotEmpty())
        val expected = CourseGeometry.gradeAt(manager.snapshot().track!!, dropInM)
        assertTrue(
            "commanded ${inclineCommands.last()} should follow climb grade $expected",
            inclineCommands.last() > 1.0
        )
    }

    @Test
    fun seekWhileBeltStoppedUpdatesPositionThenCommandsGradeWhenBeltStarts() = runBlocking {
        val course = insertClimbCourse(id = 1L)
        manager.selectCourse(course.id)
        state.currentSpeedKph = 0.0
        manager.setAutoIncline(true)
        inclineCommands.clear()

        val dropInM = manager.snapshot().track!!.totalDistanceM * 0.75
        manager.seekToCourseDistance(dropInM)

        assertEquals(dropInM, manager.snapshot().distanceM, 1.0)
        assertTrue(
            "stopped belt must not receive an incline command on drop-in, got $inclineCommands",
            inclineCommands.isEmpty()
        )

        state.currentSpeedKph = 10.0
        manager.tick()

        assertTrue("expected incline command once the belt starts", inclineCommands.isNotEmpty())
        val expected = CourseGeometry.gradeAt(manager.snapshot().track!!, dropInM)
        assertTrue(
            "commanded ${inclineCommands.last()} should follow dropped-in grade $expected",
            inclineCommands.last() > 1.0
        )
    }

    @Test
    fun seekDoesNotCommandInclineWhenAutoInclineIsDisabled() = runBlocking {
        val course = insertClimbCourse(id = 1L)
        manager.selectCourse(course.id)
        manager.setAutoIncline(false)
        inclineCommands.clear()

        manager.seekToCourseDistance(manager.snapshot().track!!.totalDistanceM * 0.75)

        assertTrue(inclineCommands.isEmpty())
    }

    @Test
    fun seekRefreshesCourseStateImmediately() = runBlocking {
        val course = insertFlatCourse(id = 1L, lengthM = 12_000.0)
        manager.selectCourse(course.id)
        val before = stateChangedCount

        manager.seekToCourseDistance(3_000.0)

        assertTrue(stateChangedCount > before)
        assertEquals(3_000.0, manager.snapshot().distanceM, 1.0)
        assertTrue(manager.snapshot().remainingM < manager.snapshot().track!!.totalDistanceM)
    }

    private suspend fun insertFlatCourse(id: Long, lengthM: Double, name: String = "Flat"): Course {
        val points = northboundPoints(lengthM, startEle = 100.0, endEle = 100.0)
        return insertCourse(id, name, points)
    }

    private suspend fun insertClimbCourse(id: Long): Course {
        val points = northboundPoints(lengthM = 8_000.0, startEle = 100.0, endEle = 500.0)
        return insertCourse(id, "Climb", points)
    }

    private suspend fun insertCourse(id: Long, name: String, points: List<GpxParser.RawPoint>): Course {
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

private class FakeCourseDao : CourseDao {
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

private class FakeSharedPreferences : android.content.SharedPreferences {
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
        }
    }
}
