package io.github.avikulin.thud.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FitExportLifecycleTest {

    @Test
    fun durableCopyMayBeClearedOnlyAfterConfirmedWriteOrIntentionalSkip() {
        assertFalse(FitExportLifecycle.mayClearDurableCopy(exportConfirmed = false, skippedTooShort = false))
        assertTrue(FitExportLifecycle.mayClearDurableCopy(exportConfirmed = true, skippedTooShort = false))
        assertTrue(FitExportLifecycle.mayClearDurableCopy(exportConfirmed = false, skippedTooShort = true))
    }

    @Test
    fun finishedRunNeedsExportWhenItHasAtLeastOneMinuteOfSamples() {
        assertFalse(FitExportLifecycle.shouldExport(pointCount = 0))
        assertFalse(FitExportLifecycle.shouldExport(pointCount = 59))
        assertTrue(FitExportLifecycle.shouldExport(pointCount = 60))
    }

    @Test
    fun activeRunPersistenceMustSurviveUntilTheMatchingExportIsConfirmed() {
        assertFalse(
            FitExportLifecycle.mayClearActiveRunPersistence(
                exportConfirmed = false,
                persistedStartTimeMs = 10L,
                exportedStartTimeMs = 10L,
                recordingNewRun = false
            )
        )
        assertTrue(
            FitExportLifecycle.mayClearActiveRunPersistence(
                exportConfirmed = true,
                persistedStartTimeMs = 10L,
                exportedStartTimeMs = 10L,
                recordingNewRun = false
            )
        )
        assertFalse(
            FitExportLifecycle.mayClearActiveRunPersistence(
                exportConfirmed = true,
                persistedStartTimeMs = 20L,
                exportedStartTimeMs = 10L,
                recordingNewRun = true
            )
        )
    }

    @Test
    fun allFitFilesMustSucceedBeforeExportIsConfirmed() {
        assertFalse(FitExportLifecycle.exportConfirmed(exportedCount = 1, expectedCount = 2))
        assertFalse(FitExportLifecycle.exportConfirmed(exportedCount = 0, expectedCount = 1))
        assertTrue(FitExportLifecycle.exportConfirmed(exportedCount = 2, expectedCount = 2))
    }

    @Test
    fun retryDelayGrowsWithAttempt() {
        assertEquals(1_000L, FitExportLifecycle.retryDelayMs(attempt = 1))
        assertEquals(2_000L, FitExportLifecycle.retryDelayMs(attempt = 2))
    }
}
