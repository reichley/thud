package io.github.avikulin.thud.service

import com.ifit.glassos.workout.WorkoutState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensorIdleControllerTest {

    @Test
    fun startupIdleDoesNotConnect() {
        val env = Env()
        env.controller.refresh()
        assertEquals(0, env.connects)
        assertEquals(0, env.disconnects)
        assertFalse(env.controller.sessionActive)
    }

    @Test
    fun beltStartConnectsAndPauseKeepsTheSession() {
        val env = Env()
        env.controller.onBeltState(WorkoutState.WORKOUT_STATE_RUNNING, runOrWorkoutActive = true)
        assertEquals(1, env.connects)
        assertTrue(env.controller.sessionActive)

        env.controller.onBeltState(WorkoutState.WORKOUT_STATE_PAUSED, runOrWorkoutActive = true)
        env.clock.nowMs += SensorConnectionPolicy.timeoutMs(5) + 1_000L
        env.controller.refresh()
        assertEquals(1, env.connects)
        assertEquals(0, env.disconnects)
        assertTrue(env.controller.sessionActive)
    }

    @Test
    fun runEndStartsIdleTimeoutThenDisconnects() {
        val env = Env()
        env.controller.onBeltState(WorkoutState.WORKOUT_STATE_RUNNING, runOrWorkoutActive = true)
        env.controller.onRunEnded()
        env.controller.onBeltState(WorkoutState.WORKOUT_STATE_IDLE, runOrWorkoutActive = false)
        assertTrue(env.controller.sessionActive)
        assertEquals(0, env.disconnects)

        env.clock.nowMs += SensorConnectionPolicy.timeoutMs(5) - 1L
        env.scheduler.runDue(env.clock.nowMs)
        assertEquals(0, env.disconnects)

        env.clock.nowMs += 1L
        env.scheduler.runDue(env.clock.nowMs)
        assertEquals(1, env.disconnects)
        assertFalse(env.controller.sessionActive)
    }

    @Test
    fun tappingSensorUiConnectsThenIdleTimeoutDisconnects() {
        val env = Env()
        env.controller.onUserRequestedSensors(dialogOpen = true)
        assertEquals(1, env.connects)
        assertTrue(env.controller.sessionActive)

        env.controller.onSensorDialogClosed()
        env.clock.nowMs += SensorConnectionPolicy.timeoutMs(5)
        env.scheduler.runDue(env.clock.nowMs)
        assertEquals(1, env.disconnects)
        assertFalse(env.controller.sessionActive)
    }

    @Test
    fun startingARunCancelsTheIdleDisconnect() {
        val env = Env()
        env.controller.onUserRequestedSensors(dialogOpen = false)
        env.clock.nowMs += 60_000L
        env.controller.onBeltState(WorkoutState.WORKOUT_STATE_RUNNING, runOrWorkoutActive = true)
        env.clock.nowMs += SensorConnectionPolicy.timeoutMs(5)
        env.scheduler.runDue(env.clock.nowMs)
        assertEquals(0, env.disconnects)
        assertTrue(env.controller.sessionActive)
    }

    @Test
    fun screenOffDisconnectsAndScreenOnReconnectsOnlyIfStillInUse() {
        val env = Env()
        env.controller.onBeltState(WorkoutState.WORKOUT_STATE_RUNNING, runOrWorkoutActive = true)
        env.controller.onScreenOff()
        assertEquals(1, env.disconnects)
        assertFalse(env.controller.sessionActive)

        env.controller.onScreenOn(
            beltState = WorkoutState.WORKOUT_STATE_RUNNING,
            runOrWorkoutActive = true,
            dialogOpen = false
        )
        assertEquals(2, env.connects)
        assertTrue(env.controller.sessionActive)

        env.controller.onScreenOff()
        env.clock.nowMs += SensorConnectionPolicy.timeoutMs(5)
        env.controller.onScreenOn(
            beltState = WorkoutState.WORKOUT_STATE_IDLE,
            runOrWorkoutActive = false,
            dialogOpen = false
        )
        assertEquals(2, env.disconnects)
        assertEquals(2, env.connects)
        assertFalse(env.controller.sessionActive)
    }

    private class Env {
        val clock = Clock()
        val scheduler = FakeScheduler(clock)
        var connects = 0
        var disconnects = 0
        val controller = SensorIdleController(
            timeoutMs = { SensorConnectionPolicy.timeoutMs(5) },
            nowMs = { clock.nowMs },
            schedule = { delay, task -> scheduler.postDelayed(delay, task) },
            cancel = { token -> scheduler.cancel(token) },
            onConnect = { connects++ },
            onDisconnect = { disconnects++ }
        )
    }

    private class Clock {
        var nowMs: Long = 1_000L
    }

    private class FakeScheduler(private val clock: Clock) {
        private data class Job(val dueMs: Long, val task: () -> Unit)
        private val jobs = mutableMapOf<Any, Job>()
        private var nextId = 0

        fun postDelayed(delayMs: Long, task: () -> Unit): Any {
            val id = nextId++
            jobs[id] = Job(clock.nowMs + delayMs, task)
            return id
        }

        fun cancel(token: Any) {
            jobs.remove(token)
        }

        fun runDue(nowMs: Long) {
            val due = jobs.filter { it.value.dueMs <= nowMs }
            due.keys.forEach { jobs.remove(it) }
            due.values.forEach { it.task() }
        }
    }
}
