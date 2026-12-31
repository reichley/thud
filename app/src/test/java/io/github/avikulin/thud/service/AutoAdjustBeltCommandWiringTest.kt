package io.github.avikulin.thud.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Auto-adjust SpeedAdjusted/InclineAdjusted used to call GlassOS on the HUD
 * collector thread. These checks keep that path on the serial background queue
 * and keep command RPCs deadlined.
 */
class AutoAdjustBeltCommandWiringTest {

    @Test
    fun autoAdjustEventsSubmitBeltCommandsInsteadOfCallingGlassOsOnTheCollector() {
        val source = readMainSource("service/WorkoutEngineManager.kt")
        val speedBlock = source.substringAfter("is WorkoutEvent.SpeedAdjusted -> {")
            .substringBefore("is WorkoutEvent.InclineAdjusted -> {")
        val inclineBlock = source.substringAfter("is WorkoutEvent.InclineAdjusted -> {")
            .substringBefore("is WorkoutEvent.HrOutOfRange -> {")

        assertTrue(speedBlock.contains("beltCommands.submit(BeltCommandKind.SPEED)"))
        assertTrue(inclineBlock.contains("beltCommands.submit(BeltCommandKind.INCLINE)"))
        assertFalse(
            "SpeedAdjusted must not call the treadmill listener on the collector thread",
            speedBlock.contains("listener?.onSetTreadmillSpeed(event.newSpeedKph)\n            }")
        )
        assertTrue(speedBlock.contains("listener?.onSetTreadmillSpeed(event.newSpeedKph)"))
        assertTrue(inclineBlock.contains("listener?.onSetTreadmillIncline(event.newInclinePercent)"))
    }

    @Test
    fun glassOsSpeedAndInclineCommandsUseDeadlines() {
        val source = readMainSource("service/GlassOsClient.kt")
        val setSpeed = source.substringAfter("fun setSpeed(kph: Double): Boolean {")
            .substringBefore("fun setIncline(percent: Double): Boolean {")
        val setIncline = source.substringAfter("fun setIncline(percent: Double): Boolean {")
            .substringBefore("fun getFanLevel(): Int {")

        assertTrue(setSpeed.contains("GlassOsCommandDeadlines.apply"))
        assertTrue(setIncline.contains("GlassOsCommandDeadlines.apply"))
        assertTrue(setSpeed.contains("logCommandFailure(\"SetSpeed\""))
        assertTrue(setIncline.contains("logCommandFailure(\"SetIncline\""))
    }

    private fun readMainSource(relativePath: String): String {
        val candidates = listOf(
            File("src/main/java/io/github/avikulin/thud/$relativePath"),
            File("app/src/main/java/io/github/avikulin/thud/$relativePath")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not find $relativePath from ${File(".").canonicalPath}")
        return file.readText()
    }
}
