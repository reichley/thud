package io.github.avikulin.thud.ui.panel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Panel Stop must reuse TelemetryManager pause/stop so GlassOS state changes
 * still drive engine pause, snapshot, and FIT export. It must not start the
 * belt or send speed/incline commands.
 */
class WorkoutPanelStopWiringTest {

    @Test
    fun panelStopUsesPauseThenStopAndNeverStartsOrSpeedsTheBelt() {
        val hud = readRepoFile("src/main/java/io/github/avikulin/thud/HUDService.kt")
        val handler = hud.substringAfter("override fun onStopClicked()")
            .substringBefore("// ==================== WorkoutEngineManager.Listener")

        assertTrue(handler.contains("telemetryManager.pauseTreadmill()"))
        assertTrue(handler.contains("telemetryManager.stopTreadmill()"))
        assertTrue(handler.contains("toast_workout_stop_failed"))
        assertTrue(handler.contains("workoutPanelStopTapGate.tryBegin()"))
        assertFalse(handler.contains("setTreadmillSpeed"))
        assertFalse(handler.contains("setTreadmillIncline"))
        assertFalse(handler.contains("resumeTreadmill"))
        assertFalse(handler.contains("quickStartWorkout"))
        assertFalse(handler.contains("ensureTreadmillRunning"))
        assertFalse(handler.contains("resumeWorkoutWithTargets"))
    }

    @Test
    fun panelWiresStopBetweenPrevAndNextWithoutChangingStepButtons() {
        val view = readRepoFile("src/main/java/io/github/avikulin/thud/ui/panel/WorkoutPanelView.kt")
        assertTrue(view.contains("onPrevStepClicked?.invoke()"))
        assertTrue(view.contains("onNextStepClicked?.invoke()"))
        assertTrue(view.contains("onStopClicked?.invoke()"))
        assertTrue(view.contains("WorkoutPanelLayout.controlButtonRow"))
        assertTrue(view.contains("btnStopText"))
    }

    private fun readRepoFile(relativePath: String): String {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../$relativePath")
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Missing $relativePath from ${File(".").canonicalPath}")
        return file.readText()
    }
}
