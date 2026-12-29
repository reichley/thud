package io.github.avikulin.thud.service

import io.github.avikulin.thud.data.db.CourseDao
import io.github.avikulin.thud.data.entity.Course
import io.github.avikulin.thud.data.repository.CourseRepository
import io.github.avikulin.thud.util.CourseGeometry
import io.github.avikulin.thud.util.CourseInclineEngineTest
import io.github.avikulin.thud.util.GpxParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * When a run continues past the end of a loaded course, Course Mode wraps
 * back to the start and keeps looping. Recorded run / FIT distance is never
 * rewritten by that wrap.
 */
class CourseModeManagerLoopTest {

    @Test
    fun progressPastTheFinishWrapsBackToTheStartOfTheNextLap() {
        val harness = Harness()
        val track = northboundTrack(lengthM = 2_000.0, startEle = 100.0, endEle = 180.0)
        harness.manager.attachTrack(track)
        val total = track.totalDistanceM

        harness.distanceM = total + 250.0
        val snapshot = harness.manager.snapshot()

        assertEquals(250.0, snapshot.distanceM, 1.0)
        assertEquals(total - 250.0, snapshot.remainingM, 1.0)
        val expectedSample = CourseGeometry.interpolate(track, 250.0)
        assertEquals(expectedSample.latitude, snapshot.sample!!.latitude, 0.00005)
        assertEquals(expectedSample.longitude, snapshot.sample.longitude, 0.00005)
        assertEquals(total + 250.0, harness.distanceM, 0.0)
    }

    @Test
    fun subsequentLapsKeepWrapping() {
        val harness = Harness()
        val track = northboundTrack(lengthM = 1_000.0, startEle = 50.0, endEle = 50.0)
        harness.manager.attachTrack(track)
        val total = track.totalDistanceM

        harness.distanceM = total * 2.0 + 400.0
        val snapshot = harness.manager.snapshot()

        assertEquals(400.0, snapshot.distanceM, 1.0)
        assertEquals(total - 400.0, snapshot.remainingM, 1.0)
        assertEquals(2_400.0, harness.distanceM, 1.0)
    }

    @Test
    fun exactLapBoundaryStaysAtTheFinishUntilTheRunnerContinues() {
        val harness = Harness()
        val track = northboundTrack(lengthM = 1_500.0, startEle = 10.0, endEle = 40.0)
        harness.manager.attachTrack(track)
        val total = track.totalDistanceM

        harness.distanceM = total
        val atFinish = harness.manager.snapshot()
        assertEquals(total, atFinish.distanceM, 0.5)
        assertEquals(0.0, atFinish.remainingM, 0.5)

        harness.distanceM = total + 30.0
        val afterWrap = harness.manager.snapshot()
        assertEquals(30.0, afterWrap.distanceM, 1.0)
        assertTrue(afterWrap.remainingM > total - 40.0)
    }

    @Test
    fun dropInOffsetStillWrapsAndLeavesRecordedDistanceUntouched() {
        val harness = Harness()
        val track = northboundTrack(lengthM = 4_000.0, startEle = 20.0, endEle = 20.0)
        harness.manager.attachTrack(track)
        val total = track.totalDistanceM

        harness.manager.seekToCourseDistance(3_500.0)
        harness.distanceM = 800.0
        val snapshot = harness.manager.snapshot()

        // 3500 drop-in + 800 m run = 4300 → 300 m into the next lap.
        assertEquals(300.0, snapshot.distanceM, 2.0)
        assertEquals(800.0, harness.distanceM, 0.0)
        assertEquals(total - 300.0, snapshot.remainingM, 2.0)
    }

    @Test
    fun tapDropInOnALaterLapSeeksWithinThatLap() {
        val harness = Harness()
        val track = northboundTrack(lengthM = 3_000.0, startEle = 0.0, endEle = 0.0)
        harness.manager.attachTrack(track)
        val total = track.totalDistanceM

        harness.distanceM = total + 600.0
        assertEquals(600.0, harness.manager.snapshot().distanceM, 1.0)

        harness.manager.seekToCourseDistance(1_200.0)
        assertEquals(1_200.0, harness.manager.snapshot().distanceM, 1.0)
        assertEquals(total + 600.0, harness.distanceM, 0.0)

        harness.distanceM = total + 750.0
        assertEquals(1_350.0, harness.manager.snapshot().distanceM, 1.0)
        assertEquals(total + 750.0, harness.distanceM, 0.0)
    }

    @Test
    fun autoInclineFollowsTheStartGradeAfterWrapping() {
        val harness = Harness(speedKph = 10.0)
        val track = CourseInclineEngineTest.multiGradeTrack()
        harness.manager.attachTrack(track)
        harness.manager.setAutoIncline(true)
        harness.commands.clear()

        val total = track.totalDistanceM
        harness.distanceM = total - 20.0
        harness.manager.tick(nowMs = 1_000L)
        assertTrue("expected a command near the finish, got ${harness.commands}", harness.commands.isNotEmpty())
        val finishCommand = harness.commands.last()
        assertTrue(
            "finish of multi-grade course is a descent, got $finishCommand",
            finishCommand < -1.0
        )

        harness.distanceM = total + 40.0
        harness.manager.tick(nowMs = 8_000L)
        val wrapped = harness.manager.snapshot()
        assertEquals(40.0, wrapped.distanceM, 1.0)
        assertTrue(
            "wrapped grade should match the start of the course, got ${wrapped.currentGradePercent}",
            abs(wrapped.currentGradePercent) < 1.5
        )
        assertTrue(
            "auto-incline should command the wrapped start grade, commands=${harness.commands}",
            harness.commands.last() in -0.5..0.5
        )
        assertEquals(total + 40.0, harness.distanceM, 0.0)
    }

    @Test
    fun upcomingGradeLooksAcrossTheWrapIntoTheNextLap() {
        val harness = Harness()
        val track = CourseInclineEngineTest.multiGradeTrack()
        harness.manager.attachTrack(track)
        val total = track.totalDistanceM

        harness.distanceM = total - 40.0
        val snapshot = harness.manager.snapshot()
        val startGrade = CourseGeometry.gradeAt(track, CourseGeometry.UPCOMING_LOOKAHEAD_M - 40.0)

        assertEquals(total - 40.0, snapshot.distanceM, 1.0)
        assertEquals(startGrade, snapshot.upcomingGradePercent, 1.5)
    }

    @Test
    fun wrapDoesNotCommandInclineWhenTheBeltIsStopped() {
        val harness = Harness(speedKph = 0.0)
        val track = CourseInclineEngineTest.multiGradeTrack()
        harness.manager.attachTrack(track)
        harness.manager.setAutoIncline(true)
        harness.commands.clear()

        harness.distanceM = track.totalDistanceM + 80.0
        harness.manager.tick(nowMs = 5_000L)

        assertEquals(80.0, harness.manager.snapshot().distanceM, 1.0)
        assertTrue(
            "stopped belt must not receive auto-incline commands after wrap, got ${harness.commands}",
            harness.commands.isEmpty()
        )
    }

    @Test
    fun recordedDistanceStaysMonotonicAcrossMultipleWraps() {
        val harness = Harness()
        val track = northboundTrack(lengthM = 500.0, startEle = 5.0, endEle = 15.0)
        harness.manager.attachTrack(track)
        val total = track.totalDistanceM
        val recorded = mutableListOf<Double>()

        for (step in 0..12) {
            harness.distanceM = step * (total / 4.0)
            recorded.add(harness.distanceM)
            val coursePos = harness.manager.snapshot().distanceM
            val expected = if (harness.distanceM <= 0.0) {
                0.0
            } else {
                val remainder = harness.distanceM % total
                if (remainder == 0.0) total else remainder
            }
            assertEquals(expected, coursePos, 1.0)
            assertTrue(coursePos >= 0.0)
            assertTrue(coursePos <= total + 0.5)
        }

        for (i in 1 until recorded.size) {
            assertTrue(
                "recorded distance must stay monotonic: $recorded",
                recorded[i] >= recorded[i - 1]
            )
        }
        assertEquals(12 * (total / 4.0), harness.distanceM, 0.01)
        assertEquals(0.0, harness.manager.courseDistanceOffsetM, 0.0)
    }

    private class Harness(speedKph: Double = 10.0) {
        val state = ServiceStateHolder().apply { currentSpeedKph = speedKph }
        var distanceM = 0.0
        val commands = mutableListOf<Double>()
        val manager = CourseModeManager(
            prefs = LoopMemorySharedPreferences(),
            state = state,
            repository = CourseRepository(LoopStubCourseDao()),
            setTreadmillIncline = { percent ->
                commands.add(percent)
                true
            },
            getDistanceMeters = { distanceM }
        )
    }

    private fun northboundTrack(
        lengthM: Double,
        startEle: Double,
        endEle: Double
    ): CourseGeometry.CourseTrack {
        val steps = 20
        val latSpan = lengthM / 111_195.0
        val raw = (0..steps).map { i ->
            val t = i / steps.toDouble()
            GpxParser.RawPoint(
                latitude = latSpan * t,
                longitude = 0.0,
                elevationM = startEle + (endEle - startEle) * t
            )
        }
        return CourseGeometry.buildTrack(raw, "loop")
    }

    private class LoopStubCourseDao : CourseDao {
        override suspend fun getAll(): List<Course> = emptyList()
        override suspend fun getById(id: Long): Course? = null
        override suspend fun getByGarminId(garminCourseId: Long): Course? = null
        override suspend fun insert(course: Course): Long = 1L
        override suspend fun update(course: Course) = Unit
        override suspend fun touchLastUsed(id: Long, usedAt: Long) = Unit
        override suspend fun deleteById(id: Long) = Unit
    }

    private class LoopMemorySharedPreferences : android.content.SharedPreferences {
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

            override fun putString(key: String?, value: String?): android.content.SharedPreferences.Editor {
                pending[key!!] = value
                return this
            }
            override fun putStringSet(key: String?, values: MutableSet<String>?): android.content.SharedPreferences.Editor {
                pending[key!!] = values
                return this
            }
            override fun putInt(key: String?, value: Int): android.content.SharedPreferences.Editor {
                pending[key!!] = value
                return this
            }
            override fun putLong(key: String?, value: Long): android.content.SharedPreferences.Editor {
                pending[key!!] = value
                return this
            }
            override fun putFloat(key: String?, value: Float): android.content.SharedPreferences.Editor {
                pending[key!!] = value
                return this
            }
            override fun putBoolean(key: String?, value: Boolean): android.content.SharedPreferences.Editor {
                pending[key!!] = value
                return this
            }
            override fun remove(key: String?): android.content.SharedPreferences.Editor {
                removals.add(key!!)
                return this
            }
            override fun clear(): android.content.SharedPreferences.Editor {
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
