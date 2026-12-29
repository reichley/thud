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
        assertTrue(colors.contains("""<color name="overlay_glass_border">#26FFFFFF</color>"""))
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
    fun glassTintKeepsFillAlpha() {
        val glass = 0xD9141923.toInt()
        val accent = 0xFF44DD44.toInt()
        val tinted = HudGlassTiles.tintFill(glass, accent, 0.22f)
        assertEquals(0xD9, tinted ushr 24)
        assertTrue((tinted and 0x00FFFFFF) != (glass and 0x00FFFFFF))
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
