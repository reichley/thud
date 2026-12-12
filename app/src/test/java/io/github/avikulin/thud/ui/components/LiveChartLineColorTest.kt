package io.github.avikulin.thud.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.sqrt

/**
 * The live chart paints HR and power from color resources. Unit tests cannot
 * inflate the view, so this checks the resource values and that the draw path
 * uses those series colors for both the line and the current-value diamond.
 */
class LiveChartLineColorTest {

    @Test
    fun heartRateAndPowerLinesUseTheLighterSeriesColors() {
        val colors = readRepoFile("src/main/res/values/colors.xml")

        assertTrue(colors.contains("""<color name="chart_hr_line">#FF7A7A</color>"""))
        assertTrue(colors.contains("""<color name="chart_power_line">#7CFF8A</color>"""))

        // Toggles stay the saturated colors the buttons already use.
        assertTrue(colors.contains("""<color name="chart_hr">#FF4444</color>"""))
        assertTrue(colors.contains("""<color name="chart_power">#44FF44</color>"""))

        // Neighbors the new lines must not collapse into.
        assertTrue(colors.contains("""<color name="hr_zone_1">#9999B8</color>"""))
        assertTrue(colors.contains("""<color name="chart_speed">#FFCA28</color>"""))
        assertTrue(colors.contains("""<color name="chart_ve">#7EEBFF</color>"""))
        assertTrue(colors.contains("""<color name="chart_background">#AA2A2A48</color>"""))
    }

    @Test
    fun lighterRedAndGreenStayDistinctOnTheDarkChart() {
        val hrLine = 0xFF7A7A
        val powerLine = 0x7CFF8A
        val hrToggle = 0xFF4444
        val powerToggle = 0x44FF44
        val zone1 = 0x9999B8
        val speed = 0xFFCA28
        val ve = 0x7EEBFF
        val background = 0x2A2A48

        assertTrue(luminance(hrLine) > luminance(hrToggle))
        assertTrue(luminance(powerLine) > luminance(powerToggle))
        assertTrue(distance(hrLine, zone1) > 100.0)
        assertTrue(distance(hrLine, background) > 150.0)
        assertTrue(distance(powerLine, speed) > 150.0)
        assertTrue(distance(powerLine, ve) > 100.0)
        assertTrue(distance(powerLine, background) > 150.0)
        assertTrue(distance(hrLine, powerLine) > 150.0)
    }

    @Test
    fun linesAndDiamondsUseTheSeriesColorsNotZoneColors() {
        val chart = readRepoFile("src/main/java/io/github/avikulin/thud/ui/components/WorkoutChart.kt")

        assertTrue(chart.contains("R.color.chart_hr_line"))
        assertTrue(chart.contains("R.color.chart_power_line"))
        assertTrue(chart.contains("hrPaint.color = hrLineColor"))
        assertTrue(chart.contains("powerPaint.color = powerLineColor"))
        assertTrue(chart.contains("markerPaint.color = hrLineColor"))
        assertTrue(chart.contains("markerPaint.color = powerLineColor"))

        assertFalse(chart.contains("hrPaint.color = segment.color"))
        assertFalse(chart.contains("powerPaint.color = segment.dimmedColor"))
        assertFalse(chart.contains("markerPaint.color = hrZoneColors"))
        assertFalse(chart.contains("markerPaint.color = powerZoneDimmedColors"))
    }

    @Test
    fun ventilationThresholdsAreSavedWithTheOtherZoneSettings() {
        val settings = readRepoFile("src/main/java/io/github/avikulin/thud/service/SettingsManager.kt")
        assertTrue(settings.contains("const val PREF_VE_ZONE_VT1"))
        assertTrue(settings.contains("const val PREF_VE_ZONE_VT2"))
        assertTrue(settings.contains("const val PREF_VE_ZONE_VO2_MAX"))
        assertTrue(settings.contains("putFloat(PREF_VE_ZONE_VT1, state.veZoneVt1.toFloat())"))
        assertTrue(settings.contains("getVeThresholds()"))
        assertTrue(settings.contains("ZoneSlider.Mode.VE"))

        val hud = readRepoFile("src/main/java/io/github/avikulin/thud/service/HUDDisplayManager.kt")
        assertTrue(hud.contains("VentilationZones.getZone("))
        assertTrue(hud.contains("TymewearManager.METRIC_MINUTE_VENTILATION"))
    }

    @Test
    fun zonesSettingsShowsTheFourVentilationNames() {
        val strings = readRepoFile("src/main/res/values/strings.xml")
        assertTrue(strings.contains("""<string name="settings_ve_zones_title">Minute Ventilation Zones (vol/min)</string>"""))
        assertTrue(strings.contains("""<string name="ve_zone_endurance">Endurance</string>"""))
        assertTrue(strings.contains("""<string name="ve_zone_vt1">VT1</string>"""))
        assertTrue(strings.contains("""<string name="ve_zone_vt2">VT2</string>"""))
        assertTrue(strings.contains("""<string name="ve_zone_vo2max">VO2 Max</string>"""))
        assertTrue(strings.contains("""<string name="ve_divider_vo2max">VO2</string>"""))
    }

    private fun luminance(rgb: Int): Double {
        val r = (rgb shr 16) and 0xFF
        val g = (rgb shr 8) and 0xFF
        val b = rgb and 0xFF
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun distance(a: Int, b: Int): Double {
        val dr = ((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)
        val dg = ((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)
        val db = (a and 0xFF) - (b and 0xFF)
        return sqrt((dr * dr + dg * dg + db * db).toDouble())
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
