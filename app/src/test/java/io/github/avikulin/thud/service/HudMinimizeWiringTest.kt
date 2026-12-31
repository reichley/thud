package io.github.avikulin.thud.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Hide-all is a HUD chrome action beside X. It reuses hide/show plumbing
 * and must not send belt commands.
 */
class HudMinimizeWiringTest {

    @Test
    fun minimizeButtonSitsImmediatelyLeftOfCloseAndIsDistinct() {
        val layout = readRepoFile("src/main/res/layout/hud_top.xml")
        val minimizeAt = layout.indexOf("""android:id="@+id/btnMinimize"""")
        val closeAt = layout.indexOf("""android:id="@+id/btnClose"""")
        assertTrue("Missing btnMinimize in hud_top.xml", minimizeAt >= 0)
        assertTrue("Missing btnClose in hud_top.xml", closeAt >= 0)
        assertTrue("Minimize must sit immediately left of X", minimizeAt < closeAt)

        val minimize = buttonBlock(layout, "btnMinimize")
        val close = buttonBlock(layout, "btnClose")
        assertTrue(minimize.contains("""android:layout_width="@dimen/service_button_width""""))
        assertTrue(minimize.contains("""android:layout_height="@dimen/service_button_height""""))
        assertTrue(minimize.contains("""android:contentDescription="@string/btn_minimize_content_description""""))
        assertFalse("Minimize must not reuse the X label", minimize.contains("""android:text="@string/btn_close""""))
        assertTrue(close.contains("""android:text="@string/btn_close""""))
    }

    @Test
    fun hideAllReusesExistingHideShowAndDoesNotCommandTheBelt() {
        val service = readRepoFile("src/main/java/io/github/avikulin/thud/HUDService.kt")
        val hud = readRepoFile("src/main/java/io/github/avikulin/thud/service/HUDDisplayManager.kt")
        val settings = readRepoFile("src/main/java/io/github/avikulin/thud/service/SettingsManager.kt")

        assertTrue(hud.contains("fun onMinimizeClicked()"))
        assertTrue(hud.contains("btnMinimize"))
        assertTrue(service.contains("override fun onMinimizeClicked()"))
        assertTrue(service.contains("hideHud()"))
        assertTrue(service.contains("showHud()"))
        assertTrue(service.contains("HudMinimizeController"))
        assertTrue(service.contains("HudRestoreHandleManager"))

        val minimizeFn = functionBody(service, "onMinimizeClicked")
        val minimizeHudFn = functionBody(service, "minimizeHud")
        assertTrue(minimizeFn.contains("minimizeHud()"))
        assertTrue(minimizeHudFn.contains("hideHud()"))
        assertFalse(minimizeHudFn.contains("setTreadmillSpeed"))
        assertFalse(minimizeHudFn.contains("setTreadmillIncline"))
        assertFalse(minimizeHudFn.contains("togglePause"))
        assertFalse(minimizeHudFn.contains("stopWorkout"))

        assertTrue(settings.contains("PREF_HUD_MINIMIZE_TIMEOUT_SECONDS"))
        assertTrue(settings.contains("editHudMinimizeTimeout"))
        assertFalse(
            "Timeout setting must not use TouchSpinner",
            settings.contains("spinnerHudMinimizeTimeout")
        )
    }

    @Test
    fun hideHudStillLeavesRecordingRunning() {
        val service = readRepoFile("src/main/java/io/github/avikulin/thud/HUDService.kt")
        val hideFn = functionBody(service, "hideHud")
        assertTrue(hideFn.contains("do NOT stop recording") || hideFn.contains("Do NOT stop recording"))
        assertFalse(hideFn.contains("stopRecording"))
        assertFalse(hideFn.contains("disconnect"))
    }

    private fun buttonBlock(layout: String, id: String): String {
        val start = layout.indexOf("""android:id="@+id/$id"""")
        assertTrue("Missing $id in hud_top.xml", start >= 0)
        val tagStart = layout.lastIndexOf('<', start)
        val selfClose = layout.indexOf("/>", start)
        val endTag = layout.indexOf("</", start)
        val end = when {
            selfClose >= 0 && (endTag < 0 || selfClose < endTag) -> selfClose
            else -> layout.indexOf('>', start)
        }
        assertTrue("Unclosed $id tag in hud_top.xml", end > start)
        return layout.substring(tagStart, end)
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
