package io.github.avikulin.thud.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Overlay glass styling lives in resources and layout XML. Unit tests cannot
 * inflate the HUD, so this checks the shared tokens and that live values use
 * tabular figures.
 */
class OverlayGlassStyleTest {

    @Test
    fun overlayUsesFloatingGlassTokens() {
        val colors = readRepoFile("src/main/res/values/colors.xml")
        val dimens = readRepoFile("src/main/res/values/dimens.xml")
        val styles = readRepoFile("src/main/res/values/styles.xml")
        val layout = readRepoFile("src/main/res/layout/hud_top.xml")

        assertTrue(colors.contains("""<color name="overlay_glass_fill">#D9141923</color>"""))
        assertTrue(colors.contains("""<color name="overlay_glass_fill_muted">#CC12161E</color>"""))
        assertTrue(colors.contains("""<color name="overlay_glass_border">#26FFFFFF</color>"""))
        assertTrue(colors.contains("""<color name="overlay_glass_toggle_on">#D91C2430</color>"""))
        assertTrue(colors.contains("""<color name="overlay_glass_toggle_on_border">#80FFFFFF</color>"""))
        assertTrue(colors.contains("""<color name="hud_bar_background">#00000000</color>"""))
        assertTrue(colors.contains("""<color name="chart_hr_line">#FF7A7A</color>"""))
        assertTrue(colors.contains("""<color name="chart_power_line">#7CFF8A</color>"""))

        assertTrue(dimens.contains("""<dimen name="hud_tile_corner_radius">13dp</dimen>"""))
        assertTrue(dimens.contains("""<dimen name="hud_tile_gap">6dp</dimen>"""))
        assertTrue(dimens.contains("""<dimen name="overlay_panel_corner_radius">16dp</dimen>"""))
        assertTrue(dimens.contains("""<dimen name="workout_panel_corner_radius">16dp</dimen>"""))

        assertTrue(styles.contains("""<item name="android:fontFeatureSettings">tnum</item>"""))
        assertTrue(styles.contains("""<item name="android:letterSpacing">0.08</item>"""))
        assertTrue(layout.contains("""android:background="@color/hud_bar_background""""))
        assertTrue(layout.contains("""@dimen/hud_tile_gap"""))
    }

    @Test
    fun fanTileSitsToTheRightOfVolume() {
        val layout = readRepoFile("src/main/res/layout/hud_top.xml")
        val volumeIndex = layout.indexOf("""android:id="@+id/volumeBox"""")
        val fanIndex = layout.indexOf("""android:id="@+id/fanBox"""")
        val serviceIndex = layout.indexOf("""android:id="@+id/serviceButtonsBox"""")
        assertTrue(volumeIndex >= 0)
        assertTrue(fanIndex > volumeIndex)
        assertTrue(serviceIndex > fanIndex)
        assertTrue(layout.contains("""android:id="@+id/btnFanUp""""))
        assertTrue(layout.contains("""android:id="@+id/btnFanDown""""))
        assertTrue(layout.contains("""android:id="@+id/tvFanState""""))
        assertTrue(layout.contains("""@string/hud_fan_up"""))
        assertTrue(layout.contains("""@string/hud_fan_down"""))
    }

    @Test
    fun zoneTilesKeepGlassAndAccentInsteadOfOpaqueFills() {
        val hud = readRepoFile("src/main/java/io/github/avikulin/thud/service/HUDDisplayManager.kt")
        assertTrue(hud.contains("HudGlassTiles.apply(box, zoneColors"))
        assertTrue(hud.contains("HudGlassTiles.apply(footPodBox, zoneColors[bgZone])"))
        assertTrue(hud.contains("HudGlassTiles.apply(breathingBox, bgColor)"))
        assertTrue(hud.contains("colorHrLine"))
        assertTrue(hud.contains("colorPowerLine"))
        assertTrue(hud.contains("colorVeLine"))
    }

    @Test
    fun selectedHudTogglesKeepReadableDarkGlass() {
        val colors = readRepoFile("src/main/res/values/colors.xml")
        val toggleOn = readRepoFile("src/main/res/drawable/service_button_toggle_on.xml")
        val toggleOff = readRepoFile("src/main/res/drawable/service_button_border.xml")
        val hud = readRepoFile("src/main/java/io/github/avikulin/thud/service/HUDDisplayManager.kt")

        val selectedFill = colorValue(colors, "overlay_glass_toggle_on")
        val unselectedFill = colorValue(colors, "overlay_glass_fill_muted")
        val selectedBorder = colorValue(colors, "overlay_glass_toggle_on_border")
        val unselectedBorder = colorValue(colors, "overlay_glass_border")

        assertReadableGlassFill(selectedFill)
        assertReadableGlassFill(unselectedFill)
        assertTrue("selected fill must stay dark, not a white wash", luminance(selectedFill) < 0.25)
        assertTrue("unselected fill must stay dark", luminance(unselectedFill) < 0.25)
        assertTrue(selectedFill != unselectedFill)
        assertTrue((selectedBorder ushr 24) > (unselectedBorder ushr 24))

        assertTrue(toggleOn.contains("""@color/overlay_glass_toggle_on"""))
        assertTrue(toggleOn.contains("""@color/overlay_glass_toggle_on_border"""))
        assertTrue(toggleOff.contains("""@color/overlay_glass_fill_muted"""))
        assertTrue(hud.contains("R.drawable.service_button_toggle_on"))
        assertTrue(hud.contains("R.drawable.service_button_border"))
        assertTrue(hud.contains("updateToggleButtonStyle(btnChart, isEnabled)"))
        assertTrue(hud.contains("updateToggleButtonStyle(btnCamera, isEnabled)"))
    }

    @Test
    fun selectedControllerStatesKeepReadableDarkGlass() {
        val colors = readRepoFile("src/main/res/values/colors.xml")
        assertReadableGlassFill(colorValue(colors, "remote_no_permission"))
        assertReadableGlassFill(colorValue(colors, "remote_mode1"))
        assertReadableGlassFill(colorValue(colors, "remote_mode2"))
        assertReadableGlassFill(colorValue(colors, "remote_mode1_blink"))
        assertReadableGlassFill(colorValue(colors, "remote_mode2_blink"))
        assertTrue(luminance(colorValue(colors, "remote_mode1")) < 0.35)
        assertTrue(luminance(colorValue(colors, "remote_mode2")) < 0.35)
    }

    @Test
    fun glassTintKeepsFillAlpha() {
        val glass = 0xD9141923.toInt()
        val accent = 0xFF44DD44.toInt()
        val tinted = HudGlassTiles.tintFill(glass, accent, 0.22f)
        assertEquals(0xD9, tinted ushr 24)
        assertTrue((tinted and 0x00FFFFFF) != (glass and 0x00FFFFFF))
    }

    private fun colorValue(colorsXml: String, name: String): Int {
        val match = Regex("""<color name="$name">(#[0-9A-Fa-f]{8})</color>""").find(colorsXml)
            ?: error("Missing color $name")
        return match.groupValues[1].substring(1).toLong(16).toInt()
    }

    private fun assertReadableGlassFill(color: Int) {
        val alpha = color ushr 24
        assertTrue("glass fill alpha $alpha must stay near-opaque", alpha >= 0xCC)
    }

    private fun luminance(color: Int): Double {
        val r = ((color shr 16) and 0xFF) / 255.0
        val g = ((color shr 8) and 0xFF) / 255.0
        val b = (color and 0xFF) / 255.0
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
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
