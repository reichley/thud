package io.github.avikulin.thud.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Controller and Screenshot HUD buttons are optional. Defaults stay off,
 * and hiding a button uses GONE so the remaining service-button row keeps
 * its tile gap instead of leaving an empty slot.
 */
class HudOptionalButtonsTest {

    @Test
    fun defaultsAreDisabled() {
        val state = ServiceStateHolder()
        assertFalse(state.hudShowControllerButton)
        assertFalse(state.hudShowScreenshotButton)
        assertFalse(SettingsManager.DEFAULT_HUD_SHOW_CONTROLLER_BUTTON)
        assertFalse(SettingsManager.DEFAULT_HUD_SHOW_SCREENSHOT_BUTTON)
    }

    @Test
    fun visibilityUsesGoneWhenDisabled() {
        assertEquals(android.view.View.GONE, HudOptionalButtons.visibility(false))
        assertEquals(android.view.View.VISIBLE, HudOptionalButtons.visibility(true))
    }

    @Test
    fun layoutHidesOptionalButtonsByDefaultAndKeepsTileGap() {
        val layout = readRepoFile("src/main/res/layout/hud_top.xml")
        val camera = buttonBlock(layout, "btnCamera")
        val remote = buttonBlock(layout, "btnRemote")

        assertTrue(camera.contains("""android:visibility="gone""""))
        assertTrue(remote.contains("""android:visibility="gone""""))
        assertTrue(layout.contains("""android:id="@+id/optionalHudButtons""""))
        val group = groupBlock(layout, "optionalHudButtons")
        assertTrue(group.contains("""android:layout_marginStart="@dimen/hud_tile_gap""""))
        assertTrue(group.contains("""android:id="@+id/btnCamera""""))
        assertTrue(group.contains("""android:id="@+id/btnRemote""""))
        assertTrue(camera.contains("""android:background="@drawable/service_button_border""""))
        assertTrue(remote.contains("""android:background="@drawable/service_button_border""""))
        val cameraAt = layout.indexOf("""android:id="@+id/btnCamera"""")
        val remoteAt = layout.indexOf("""android:id="@+id/btnRemote"""")
        val bluetoothAt = layout.indexOf("""android:id="@+id/btnBluetooth"""")
        assertTrue("Camera and Controller share one optional slot before Bluetooth", cameraAt < remoteAt)
        assertTrue(remoteAt < bluetoothAt)
    }

    @Test
    fun settingsAndHudApplyVisibilityWithoutRestart() {
        val settings = readRepoFile("src/main/java/io/github/avikulin/thud/service/SettingsManager.kt")
        val hud = readRepoFile("src/main/java/io/github/avikulin/thud/service/HUDDisplayManager.kt")
        val service = readRepoFile("src/main/java/io/github/avikulin/thud/HUDService.kt")

        assertTrue(settings.contains("PREF_HUD_SHOW_CONTROLLER_BUTTON"))
        assertTrue(settings.contains("PREF_HUD_SHOW_SCREENSHOT_BUTTON"))
        assertTrue(settings.contains("settings_hud_show_controller_button"))
        assertTrue(settings.contains("settings_hud_show_screenshot_button"))
        assertTrue(settings.contains("putBoolean(PREF_HUD_SHOW_CONTROLLER_BUTTON"))
        assertTrue(settings.contains("putBoolean(PREF_HUD_SHOW_SCREENSHOT_BUTTON"))
        assertTrue(settings.contains("onHudOptionalButtonsPreview"))

        assertTrue(hud.contains("fun applyOptionalHudButtonVisibility"))
        assertTrue(hud.contains("HudOptionalButtons.apply"))
        assertTrue(hud.contains("applyOptionalHudButtonVisibilityNow"))
        val optional = readRepoFile("src/main/java/io/github/avikulin/thud/service/HudOptionalButtons.kt")
        assertTrue(optional.contains("HudBarLayout.compactOptionalButtons"))

        assertTrue(service.contains("hudDisplayManager.applyOptionalHudButtonVisibility()"))
        assertTrue(service.contains("onHudOptionalButtonsPreview"))
    }

    private fun groupBlock(layout: String, id: String): String {
        val start = layout.indexOf("""android:id="@+id/$id"""")
        assertTrue("Missing $id in hud_top.xml", start >= 0)
        val tagStart = layout.lastIndexOf('<', start)
        val end = layout.indexOf("</LinearLayout>", start)
        assertTrue("Unclosed $id group in hud_top.xml", end > start)
        return layout.substring(tagStart, end)
    }

    private fun buttonBlock(layout: String, id: String): String {
        val start = layout.indexOf("""android:id="@+id/$id"""")
        assertTrue("Missing $id in hud_top.xml", start >= 0)
        val end = layout.indexOf("/>", start)
        assertTrue("Unclosed $id tag in hud_top.xml", end > start)
        return layout.substring(start, end)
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
