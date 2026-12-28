package io.github.avikulin.thud.service

import android.content.SharedPreferences
import io.github.avikulin.thud.data.db.CourseDao
import io.github.avikulin.thud.data.entity.Course
import io.github.avikulin.thud.data.repository.CourseRepository
import io.github.avikulin.thud.util.CourseInclineEngineTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Auto-Incline must keep commanding as live run distance advances, including
 * when the only heartbeat is a 1 Hz elapsed-time tick at constant speed.
 */
class CourseModeManagerTickTest {

    @Test
    fun oneHertzTicksOverMultiGradeCourseKeepUpdatingIncline() {
        val harness = Harness(speedKph = 10.0)
        harness.manager.attachTrack(CourseInclineEngineTest.multiGradeTrack())
        harness.manager.setAutoIncline(true)

        val speedMps = 10.0 / 3.6
        val durationSec = (harness.manager.track!!.totalDistanceM / speedMps).toInt()
        var nowMs = 0L
        for (second in 0..durationSec) {
            harness.distanceM = (second * speedMps).coerceAtMost(harness.manager.track!!.totalDistanceM)
            harness.manager.tick(nowMs = nowMs)
            nowMs += 1_000L
        }

        val commands = harness.commands
        assertTrue("expected several incline commands as grade changes, got $commands", commands.size >= 3)
        assertTrue("flat start should command near 0%, got ${commands.first()}", commands.first() in -0.5..0.5)
        assertTrue("climb should raise incline above the start, commands=$commands", commands.maxOrNull()!! >= 6.0)
        assertTrue("descent should drop incline below the climb, commands=$commands", commands.minOrNull()!! <= -2.0)
        assertTrue(
            "incline must not stay frozen at the initial command, commands=$commands",
            commands.distinct().size >= 3
        )
    }

    @Test
    fun periodicTicksDoNotCommandInclineWhenBeltIsStopped() {
        val harness = Harness(speedKph = 0.0)
        harness.manager.attachTrack(CourseInclineEngineTest.multiGradeTrack())
        harness.manager.setAutoIncline(true)
        harness.distanceM = 600.0
        harness.manager.tick(nowMs = 5_000L)

        assertTrue(
            "stopped belt must not receive auto-incline commands, got ${harness.commands}",
            harness.commands.isEmpty()
        )
        assertEquals(null, harness.manager.snapshot().commandedIncline)
    }

    @Test
    fun firstTickAfterBeltStartsCommandsCurrentCourseGrade() {
        val harness = Harness(speedKph = 0.0)
        harness.manager.attachTrack(CourseInclineEngineTest.multiGradeTrack())
        harness.manager.setAutoIncline(true)
        harness.distanceM = 600.0
        harness.manager.tick(nowMs = 1_000L)
        assertTrue(harness.commands.isEmpty())

        harness.state.currentSpeedKph = 10.0
        harness.manager.tick(nowMs = 2_000L)

        assertEquals(1, harness.commands.size)
        assertTrue(
            "climb grade should command about 8%, got ${harness.commands.single()}",
            harness.commands.single() in 7.5..8.5
        )
    }

    @Test
    fun ticksDoNothingWhenAutoInclineIsOff() {
        val harness = Harness(speedKph = 10.0)
        harness.manager.attachTrack(CourseInclineEngineTest.multiGradeTrack())
        harness.distanceM = 600.0
        harness.manager.tick(nowMs = 1_000L)
        assertTrue(harness.commands.isEmpty())
    }

    private class Harness(speedKph: Double) {
        val state = ServiceStateHolder().apply { currentSpeedKph = speedKph }
        var distanceM = 0.0
        val commands = mutableListOf<Double>()
        val manager = CourseModeManager(
            prefs = MemorySharedPreferences(),
            state = state,
            repository = CourseRepository(StubCourseDao()),
            setTreadmillIncline = { percent ->
                commands.add(percent)
                true
            },
            getDistanceMeters = { distanceM }
        )
    }

    private class StubCourseDao : CourseDao {
        override suspend fun getAll(): List<Course> = emptyList()
        override suspend fun getById(id: Long): Course? = null
        override suspend fun getByGarminId(garminCourseId: Long): Course? = null
        override suspend fun insert(course: Course): Long = 1L
        override suspend fun update(course: Course) = Unit
        override suspend fun touchLastUsed(id: Long, usedAt: Long) = Unit
        override suspend fun deleteById(id: Long) = Unit
    }

    private class MemorySharedPreferences : SharedPreferences {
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
        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            values[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = values.containsKey(key)
        override fun edit(): SharedPreferences.Editor = Editor()
        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit

        private inner class Editor : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private val removals = mutableSetOf<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                pending[key!!] = value
                return this
            }
            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor {
                pending[key!!] = values
                return this
            }
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor {
                pending[key!!] = value
                return this
            }
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor {
                pending[key!!] = value
                return this
            }
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor {
                pending[key!!] = value
                return this
            }
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor {
                pending[key!!] = value
                return this
            }
            override fun remove(key: String?): SharedPreferences.Editor {
                removals.add(key!!)
                return this
            }
            override fun clear(): SharedPreferences.Editor {
                clearAll = true
                return this
            }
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
}
