package io.github.avikulin.thud.service

import io.grpc.CallOptions
import io.grpc.Status
import io.grpc.StatusRuntimeException
import io.grpc.stub.AbstractStub
import java.util.concurrent.TimeUnit

/**
 * Deadlines for GlassOS belt command RPCs.
 * Local console calls should finish well under Android's 5s ANR window.
 */
object GlassOsCommandDeadlines {
    const val COMMAND_DEADLINE_SECONDS = 3L

    fun apply(options: CallOptions): CallOptions =
        options.withDeadlineAfter(COMMAND_DEADLINE_SECONDS, TimeUnit.SECONDS)

    fun <T : AbstractStub<T>> apply(stub: T): T =
        stub.withDeadlineAfter(COMMAND_DEADLINE_SECONDS, TimeUnit.SECONDS)

    fun isTimeout(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            if (current is StatusRuntimeException &&
                current.status.code == Status.Code.DEADLINE_EXCEEDED
            ) {
                return true
            }
            current = current.cause
        }
        return false
    }

    /** Command RPCs are never retried; a later auto-adjust or user command can send a new value. */
    fun shouldRetry(error: Throwable): Boolean = false
}
