package io.github.avikulin.thud.service

/**
 * Outcome of one FIT write attempt for a finished run.
 */
enum class FitExportDecision {
    RETRY,
    CLEARED,
    KEEP_AND_NOTIFY
}

/**
 * Rules for keeping a finished run until its FIT files are confirmed written.
 */
class FitExportLifecycle(
    private val store: PendingFitExportStore
) {
    fun persistBeforeExport(snapshot: RunSnapshot): Boolean = store.save(snapshot)

    fun onAttemptResult(startTimeMs: Long, success: Boolean, attempt: Int): FitExportDecision {
        if (success) {
            store.clear(startTimeMs)
            return FitExportDecision.CLEARED
        }
        return if (attempt < MAX_ATTEMPTS) FitExportDecision.RETRY else FitExportDecision.KEEP_AND_NOTIFY
    }

    companion object {
        const val MIN_EXPORT_POINTS = 60
        const val MAX_ATTEMPTS = 3

        fun shouldExport(pointCount: Int): Boolean = pointCount >= MIN_EXPORT_POINTS

        fun mayClearDurableCopy(exportConfirmed: Boolean, skippedTooShort: Boolean): Boolean {
            return exportConfirmed || skippedTooShort
        }

        fun exportConfirmed(exportedCount: Int, expectedCount: Int): Boolean {
            return expectedCount > 0 && exportedCount == expectedCount
        }

        fun retryDelayMs(attempt: Int): Long = attempt * 1_000L

        /**
         * Crash-recovery [active_run.json] may be removed only when this export
         * belongs to that persisted run and a newer run is not already recording.
         */
        fun mayClearActiveRunPersistence(
            exportConfirmed: Boolean,
            persistedStartTimeMs: Long?,
            exportedStartTimeMs: Long,
            recordingNewRun: Boolean
        ): Boolean {
            if (!exportConfirmed || recordingNewRun) return false
            return persistedStartTimeMs == null || persistedStartTimeMs == exportedStartTimeMs
        }
    }
}
