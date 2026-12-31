package io.github.avikulin.thud.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.ArrayDeque

/** Kind of belt command. Consecutive pending SPEED or INCLINE commands coalesce. */
enum class BeltCommandKind {
    SPEED,
    INCLINE,
    COMPOUND
}

/**
 * Runs treadmill speed/incline commands one at a time off the caller thread.
 *
 * Submit order is preserved. A pending SPEED or INCLINE is replaced by a newer
 * command of the same kind so a stale auto-adjust cannot land after a newer one.
 * COMPOUND commands (step speed then incline) are never coalesced.
 *
 * Failures are reported to [onFailure] and are not retried.
 */
class SerialBeltCommandRunner(
    private val scope: CoroutineScope,
    private val onFailure: (Throwable) -> Unit = {}
) {
    private data class Pending(
        val kind: BeltCommandKind,
        val command: suspend () -> Unit
    )

    private val lock = Any()
    private val queue = ArrayDeque<Pending>()
    private var draining = false

    fun submit(kind: BeltCommandKind, command: suspend () -> Unit) {
        synchronized(lock) {
            if (kind != BeltCommandKind.COMPOUND) {
                val last = queue.peekLast()
                if (last != null && last.kind == kind) {
                    queue.removeLast()
                }
            }
            queue.addLast(Pending(kind, command))
            if (!draining) {
                draining = true
                scope.launch(Dispatchers.IO) { drain() }
            }
        }
    }

    private suspend fun drain() {
        while (true) {
            val next = synchronized(lock) {
                val item = queue.pollFirst()
                if (item == null) {
                    draining = false
                }
                item
            } ?: return
            try {
                next.command()
            } catch (t: Throwable) {
                onFailure(t)
            }
        }
    }
}
