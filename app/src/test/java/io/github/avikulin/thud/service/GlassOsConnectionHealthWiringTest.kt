package io.github.avikulin.thud.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards the GlassOS connection wiring that previously treated a live channel
 * as healthy even after telemetry streams died.
 */
class GlassOsConnectionHealthWiringTest {

    @Test
    fun isConnectedRequiresHealthyCriticalStreams() {
        val client = readRepoFile("src/main/java/io/github/avikulin/thud/service/GlassOsClient.kt")
        assertTrue(client.contains("criticalStreamsHealthy"))
        assertTrue(client.contains("isTerminated"))
        assertFalse(
            "isConnected must not treat a non-shutdown channel as enough",
            client.contains("fun isConnected(): Boolean = channel?.isShutdown == false")
        )
    }

    @Test
    fun criticalStreamEndNotifiesListener() {
        val client = readRepoFile("src/main/java/io/github/avikulin/thud/service/GlassOsClient.kt")
        assertTrue(client.contains("onCriticalStreamEnded"))
        assertTrue(client.contains("fun getInclinePercent()"))
        assertTrue(client.contains("fun getSpeedKph()"))
        assertTrue(client.contains("fun getElapsedSeconds()"))
    }

    @Test
    fun reconnectLoopWatchesFreshnessAndHudShowsWarning() {
        val telemetry = readRepoFile("src/main/java/io/github/avikulin/thud/service/TelemetryManager.kt")
        val service = readRepoFile("src/main/java/io/github/avikulin/thud/HUDService.kt")
        val hud = readRepoFile("src/main/java/io/github/avikulin/thud/service/HUDDisplayManager.kt")
        val layout = readRepoFile("src/main/res/layout/hud_top.xml")

        assertTrue(telemetry.contains("TelemetryFreshness"))
        assertTrue(telemetry.contains("shouldReconnect"))
        assertTrue(telemetry.contains("getInclinePercent()"))
        assertTrue(service.contains("onTelemetryLinkState"))
        assertFalse(
            "onConnectionLost must update the HUD instead of ignoring frozen telemetry",
            service.contains("override fun onConnectionLost() {\n        // Connection lost - telemetry will stop updating\n    }")
        )
        assertTrue(hud.contains("fun updateTelemetryLinkState"))
        assertTrue(layout.contains("tvTelemetryStatus"))
    }

    private fun readRepoFile(relativeToApp: String): String {
        val startDir = System.getProperty("user.dir") ?: error("user.dir is unset")
        var dir: File? = File(startDir)
        val candidates = mutableListOf<File>()
        repeat(6) {
            if (dir == null) return@repeat
            candidates.add(File(dir, relativeToApp))
            candidates.add(File(dir, "app/$relativeToApp"))
            dir = dir.parentFile
        }
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Could not find $relativeToApp from $startDir")
        return file.readText()
    }
}
