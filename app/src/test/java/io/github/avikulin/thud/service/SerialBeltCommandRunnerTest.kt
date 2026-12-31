package io.github.avikulin.thud.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Belt speed/incline commands must run off the caller thread, stay ordered,
 * drop superseded pending commands, and keep going after a failure.
 */
class SerialBeltCommandRunnerTest {

    private lateinit var scope: CoroutineScope
    private lateinit var runner: SerialBeltCommandRunner

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        runner = SerialBeltCommandRunner(scope)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun submitReturnsWithoutWaitingForTheCommand() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        runner.submit(BeltCommandKind.SPEED) {
            started.countDown()
            release.await(2, TimeUnit.SECONDS)
        }
        assertTrue(started.await(2, TimeUnit.SECONDS))
        release.countDown()
    }

    @Test
    fun commandsRunInSubmitOrder() {
        val order = Collections.synchronizedList(mutableListOf<String>())
        val done = CountDownLatch(3)
        runner.submit(BeltCommandKind.COMPOUND) {
            order.add("step")
            done.countDown()
        }
        runner.submit(BeltCommandKind.SPEED) {
            order.add("speed")
            done.countDown()
        }
        runner.submit(BeltCommandKind.INCLINE) {
            order.add("incline")
            done.countDown()
        }
        assertTrue(done.await(2, TimeUnit.SECONDS))
        assertEquals(listOf("step", "speed", "incline"), order.toList())
    }

    @Test
    fun newerPendingSpeedReplacesOlderPendingSpeed() {
        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val executed = Collections.synchronizedList(mutableListOf<Int>())
        val done = CountDownLatch(2)

        runner.submit(BeltCommandKind.SPEED) {
            firstStarted.countDown()
            releaseFirst.await(2, TimeUnit.SECONDS)
            executed.add(1)
            done.countDown()
        }
        assertTrue(firstStarted.await(2, TimeUnit.SECONDS))

        runner.submit(BeltCommandKind.SPEED) {
            executed.add(2)
            done.countDown()
        }
        runner.submit(BeltCommandKind.SPEED) {
            executed.add(3)
            done.countDown()
        }

        releaseFirst.countDown()
        assertTrue(done.await(2, TimeUnit.SECONDS))
        assertEquals(listOf(1, 3), executed.toList())
    }

    @Test
    fun inclineBetweenSpeedsPreventsCoalescingAcrossTheIncline() {
        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val executed = Collections.synchronizedList(mutableListOf<String>())
        val done = CountDownLatch(4)

        runner.submit(BeltCommandKind.SPEED) {
            firstStarted.countDown()
            releaseFirst.await(2, TimeUnit.SECONDS)
            executed.add("speed-1")
            done.countDown()
        }
        assertTrue(firstStarted.await(2, TimeUnit.SECONDS))

        runner.submit(BeltCommandKind.SPEED) {
            executed.add("speed-2")
            done.countDown()
        }
        runner.submit(BeltCommandKind.INCLINE) {
            executed.add("incline")
            done.countDown()
        }
        runner.submit(BeltCommandKind.SPEED) {
            executed.add("speed-3")
            done.countDown()
        }

        releaseFirst.countDown()
        assertTrue(done.await(2, TimeUnit.SECONDS))
        assertEquals(listOf("speed-1", "speed-2", "incline", "speed-3"), executed.toList())
    }

    @Test
    fun failureDoesNotStopLaterCommandsOrRetryTheFailedOne() {
        val attempts = AtomicInteger(0)
        val failures = AtomicInteger(0)
        val runner = SerialBeltCommandRunner(scope) { failures.incrementAndGet() }
        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val done = CountDownLatch(1)
        val executed = Collections.synchronizedList(mutableListOf<String>())

        runner.submit(BeltCommandKind.SPEED) {
            attempts.incrementAndGet()
            firstStarted.countDown()
            releaseFirst.await(2, TimeUnit.SECONDS)
            throw IllegalStateException("GlassOS stalled")
        }
        // Same-kind pending commands coalesce. Wait until the failing command is
        // in flight so the later SPEED is queued behind it.
        assertTrue(firstStarted.await(2, TimeUnit.SECONDS))
        runner.submit(BeltCommandKind.SPEED) {
            executed.add("later")
            done.countDown()
        }

        releaseFirst.countDown()
        assertTrue(done.await(2, TimeUnit.SECONDS))
        assertEquals(1, attempts.get())
        assertEquals(1, failures.get())
        assertEquals(listOf("later"), executed.toList())
    }
}
