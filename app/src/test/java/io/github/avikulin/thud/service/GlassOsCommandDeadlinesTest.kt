package io.github.avikulin.thud.service

import io.grpc.CallOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class GlassOsCommandDeadlinesTest {

    @Test
    fun commandDeadlineIsShortEnoughToAvoidAnAnr() {
        assertEquals(3L, GlassOsCommandDeadlines.COMMAND_DEADLINE_SECONDS)
        assertTrue(GlassOsCommandDeadlines.COMMAND_DEADLINE_SECONDS < 5L)
    }

    @Test
    fun applySetsADeadlineOnCallOptions() {
        val withDeadline = GlassOsCommandDeadlines.apply(CallOptions.DEFAULT)
        val deadline = withDeadline.deadline
        assertNotNull(deadline)
        val remainingMs = deadline!!.timeRemaining(TimeUnit.MILLISECONDS)
        assertTrue("deadline should still be in the future, remainingMs=$remainingMs", remainingMs > 0)
        assertTrue(
            "deadline should be about ${GlassOsCommandDeadlines.COMMAND_DEADLINE_SECONDS}s, remainingMs=$remainingMs",
            remainingMs <= TimeUnit.SECONDS.toMillis(GlassOsCommandDeadlines.COMMAND_DEADLINE_SECONDS)
        )
    }

    @Test
    fun timeoutFailuresAreRecognizedWithoutRetrying() {
        val timeout = io.grpc.Status.DEADLINE_EXCEEDED.asRuntimeException()
        assertTrue(GlassOsCommandDeadlines.isTimeout(timeout))
        assertTrue(!GlassOsCommandDeadlines.isTimeout(IllegalStateException("other")))
        assertEquals(false, GlassOsCommandDeadlines.shouldRetry(timeout))
    }
}
