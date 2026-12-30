package io.github.avikulin.thud.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The live chart window and the workout panel both sit on the same glass fill.
 * Unit tests cannot inflate the overlay, so this checks the shared tokens and
 * that the live plot does not paint a second translucent fill on top of that glass.
 */
class LiveOverlayBackgroundOpacityTest {

    @Test
    fun chartAndWorkoutPanelShareTheSameGlassFillToken() {
        val colors = readRepoFile("src/main/res/values/colors.xml")
        val glass = colorValue(colors, "overlay_glass_fill")
        val chart = colorValue(colors, "chart_background")
        val panel = colorValue(colors, "workout_panel_background")

        assertEquals(0xD9141923.toInt(), glass)
        assertEquals(glass, chart)
        assertEquals(glass, panel)
        // Keep the existing glass RGB; do not restyle overlay colors for this opacity match.
        assertEquals(0x14, (glass shr 16) and 0xFF)
        assertEquals(0x19, (glass shr 8) and 0xFF)
        assertEquals(0x23, glass and 0xFF)
    }

    @Test
    fun stackingTheGlassFillTwiceMakesTheChartDarkerThanTheWorkoutPanel() {
        val glass = 0xD9141923.toInt()
        val once = glass ushr 24
        val twice = compositeAlpha(once, once)
        val thrice = compositeAlpha(twice, once)

        assertEquals(0xD9, once)
        assertTrue("two stacked #D9 fills must be more opaque than one", twice > once)
        assertTrue("three stacked #D9 fills must be more opaque than two", thrice > twice)
        assertEquals(0xF9, twice)
        assertEquals(0xFE, thrice)
    }

    @Test
    fun liveChartWindowUsesOneGlassFillIncludingTheToggleStrip() {
        val chartManager = readRepoFile("src/main/java/io/github/avikulin/thud/service/ChartManager.kt")
        val panelManager = readRepoFile("src/main/java/io/github/avikulin/thud/service/WorkoutPanelManager.kt")
        val chart = readRepoFile("src/main/java/io/github/avikulin/thud/ui/components/WorkoutChart.kt")
        val coursePanel = readRepoFile("src/main/java/io/github/avikulin/thud/ui/components/CoursePanelView.kt")
        val courseRoute = readRepoFile("src/main/java/io/github/avikulin/thud/ui/components/CourseRouteView.kt")
        val courseElevation = readRepoFile("src/main/java/io/github/avikulin/thud/ui/components/CourseElevationView.kt")

        assertTrue(chartManager.contains("background = HudGlassTiles.panelDrawable(context)"))
        assertTrue(panelManager.contains("background = HudGlassTiles.panelDrawable(service)"))

        // Live overlay: the container glass is the only fill. Chart lines stay opaque.
        assertTrue(chartManager.contains("fillsBackground = false"))
        assertTrue(chart.contains("var fillsBackground"))
        assertTrue(chart.contains("if (fillsBackground)"))
        assertTrue(chart.contains("canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), backgroundPaint)"))
        assertFalse(chart.contains("alpha ="))

        assertFalse(coursePanel.contains("setBackgroundColor(ContextCompat.getColor(context, R.color.chart_background))"))
        assertFalse(courseRoute.contains("R.color.chart_background"))
        assertFalse(courseElevation.contains("R.color.chart_background"))
        assertFalse(courseRoute.contains("canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), backgroundPaint)"))
        assertFalse(courseElevation.contains("canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), backgroundPaint)"))
    }

    @Test
    fun editorPreviewStillPaintsTheChartBackgroundFill() {
        val editorLayout = readRepoFile("src/main/res/layout/activity_workout_editor_new.xml")
        val editor = readRepoFile("src/main/java/io/github/avikulin/thud/ui/editor/WorkoutEditorActivityNew.kt")
        val chart = readRepoFile("src/main/java/io/github/avikulin/thud/ui/components/WorkoutChart.kt")

        assertTrue(editorLayout.contains("""android:background="@color/chart_background""""))
        assertFalse(editor.contains("fillsBackground = false"))
        assertTrue(chart.contains("var fillsBackground: Boolean = true") || chart.contains("var fillsBackground = true"))
        assertTrue(chart.contains("backgroundColor = ContextCompat.getColor(context, R.color.chart_background)"))
    }

    private fun compositeAlpha(dst: Int, src: Int): Int {
        val srcA = src / 255.0
        val dstA = dst / 255.0
        return ((srcA + dstA * (1.0 - srcA)) * 255.0).toInt()
    }

    private fun colorValue(colorsXml: String, name: String): Int {
        val match = Regex("""<color name="$name">(#[0-9A-Fa-f]{8})</color>""").find(colorsXml)
            ?: error("Missing color $name")
        return match.groupValues[1].substring(1).toLong(16).toInt()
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
