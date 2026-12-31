package io.github.avikulin.thud.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Keep-screen-on must survive hide-all / X / notification Hide.
 * The HUD topView is gone in those states, so the flag cannot live only there.
 */
class KeepScreenOnWiringTest {

    @Test
    fun serviceOwnsKeepScreenOnIndependentOfHudVisibility() {
        val service = readRepoFile("src/main/java/io/github/avikulin/thud/HUDService.kt")
        val hud = readRepoFile("src/main/java/io/github/avikulin/thud/service/HUDDisplayManager.kt")
        val manager = readRepoFile("src/main/java/io/github/avikulin/thud/service/KeepScreenOnManager.kt")

        assertTrue(service.contains("KeepScreenOnManager"))
        assertTrue(service.contains("KeepScreenOnPolicy.shouldKeepScreenOn"))
        assertTrue(service.contains("keepScreenOnManager.setKeepScreenOn"))
        assertFalse(
            "HUD topView cannot own keep-screen-on; hideHud removes that view",
            service.contains("hudDisplayManager.setKeepScreenOn")
        )
        assertFalse(hud.contains("fun setKeepScreenOn"))

        assertTrue(manager.contains("FLAG_KEEP_SCREEN_ON"))
        assertTrue(manager.contains("FLAG_NOT_TOUCHABLE"))
        assertTrue(manager.contains("TYPE_APPLICATION_OVERLAY") || manager.contains("createOverlayParams"))

        val hideFn = functionBody(service, "hideHud")
        assertFalse(hideFn.contains("setKeepScreenOn(false)"))
        assertFalse(hideFn.contains("keepScreenOnManager"))

        val stateFn = functionBody(service, "onWorkoutStateChanged")
        assertTrue(stateFn.contains("keepScreenOnManager.setKeepScreenOn"))
        assertFalse(stateFn.contains("setTreadmillSpeed"))
        assertFalse(stateFn.contains("setTreadmillIncline"))
    }

    @Test
    fun screenOffStillDisconnectsSensorsWhenTheScreenActuallyTurnsOff() {
        val service = readRepoFile("src/main/java/io/github/avikulin/thud/HUDService.kt")
        assertTrue(service.contains("Intent.ACTION_SCREEN_OFF"))
        assertTrue(service.contains("hrSensorManager.disconnectAll()"))
        assertTrue(service.contains("strydManager.disconnect()"))
        assertTrue(service.contains("tymewearManager.disconnect()"))
    }

    private fun functionBody(source: String, name: String): String {
        val start = source.indexOf("fun $name(")
        assertTrue("Missing fun $name", start >= 0)
        val brace = source.indexOf('{', start)
        var depth = 0
        for (i in brace until source.length) {
            when (source[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(brace, i + 1)
                }
            }
        }
        error("Unclosed fun $name")
    }

    private fun readRepoFile(relativeToApp: String): String {
        val startDir = System.getProperty("user.dir") ?: error("user.dir is unset")
        var dir: File? = File(startDir)
        val candidates = mutableListOf<File>()
        repeat(6) {
            if (dir == null) return@repeat
            candidates.add(File(dir, relativeToApp))
            candidates.add(File(dir, "app/$relativeToApp"))
            dir = dir?.parentFile
        }
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Could not find $relativeToApp from ${System.getProperty("user.dir")}")
        return file.readText()
    }
}
