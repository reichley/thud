package io.github.avikulin.thud.service

import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import io.github.avikulin.thud.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Inflates the live HUD at the NordicTrack 1920×1080 @ 160 dpi size and
 * checks that metric text still fits when optional buttons are shown.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w1920dp-h1080dp-mdpi")
class HudBarInflationTest {

    @Test
    fun metricOrderPutsPaceAndInclineBesideVolume() {
        val hud = inflateHud()
        val row = (hud as ViewGroup).getChildAt(0) as LinearLayout
        val ids = (0 until row.childCount).map { row.getChildAt(it) }
        val climb = ids.indexOfFirst { it.findViewById<View>(R.id.tvClimb) != null }
        val tss = ids.indexOfFirst { it.id == R.id.tssBox }
        val pace = ids.indexOfFirst { it.id == R.id.paceBox }
        val incline = ids.indexOfFirst { it.id == R.id.inclineBox }
        val volume = ids.indexOfFirst { it.id == R.id.volumeBox }
        assertEquals(0, climb)
        assertEquals(1, tss)
        assertTrue(pace > tss)
        assertEquals(pace + 1, incline)
        assertEquals(incline + 1, volume)
    }

    @Test
    fun bothOptionalButtonsStackAtHalfHeightAndKeepMetricTextVisible() {
        assertInflatedHudFits(showScreenshot = true, showController = true, expectStacked = true)
    }

    @Test
    fun singleOptionalButtonKeepsNormalSizeAndMetricTextVisible() {
        assertInflatedHudFits(showScreenshot = true, showController = false, expectStacked = false)
        assertInflatedHudFits(showScreenshot = false, showController = true, expectStacked = false)
    }

    @Test
    fun defaultHudWithoutOptionalButtonsKeepsMetricTextVisible() {
        assertInflatedHudFits(showScreenshot = false, showController = false, expectStacked = false)
    }

    private fun assertInflatedHudFits(
        showScreenshot: Boolean,
        showController: Boolean,
        expectStacked: Boolean
    ) {
        val context = themedContext()
        val hud = inflateHud()
        val spec = HudBarLayout.ConsoleSpec.NORDICTRACK_2450
        val hudWidth = HudBarLayout.hudWidthPx(spec)
        val hudHeight = (1080 * 0.09f).toInt()
        applyOptionalButtons(hud, showScreenshot, showController)
        hud.measure(
            View.MeasureSpec.makeMeasureSpec(hudWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(hudHeight, View.MeasureSpec.EXACTLY)
        )
        hud.layout(0, 0, hudWidth, hudHeight)

        val camera = hud.findViewById<ImageView>(R.id.btnCamera)
        val remote = hud.findViewById<ImageView>(R.id.btnRemote)
        val full = spec.serviceButtonWidthPx
        if (showScreenshot) {
            assertEquals(full, camera.width)
            if (expectStacked) {
                assertEquals((spec.serviceButtonHeightPx - spec.optionalStackGapPx) / 2, camera.height)
            } else {
                assertEquals(spec.serviceButtonHeightPx, camera.height)
            }
        }
        if (showController) {
            assertEquals(full, remote.width)
            if (expectStacked) {
                assertEquals((spec.serviceButtonHeightPx - spec.optionalStackGapPx) / 2, remote.height)
            } else {
                assertEquals(spec.serviceButtonHeightPx, remote.height)
            }
        }

        fillLongMetricText(hud)
        val tiles = metricTiles(hud)
        for (tile in tiles) {
            assertTrue("Metric tile ${tile.id} has no width", tile.width > 0)
            for (i in 0 until tile.childCount) {
                val child = tile.getChildAt(i) as? TextView ?: continue
                if (child.visibility != View.VISIBLE) continue
                val text = child.text?.toString().orEmpty()
                if (text.isEmpty()) continue
                val needed = measureTextPx(child, text)
                val available = (tile.width - tile.paddingLeft - tile.paddingRight).toFloat()
                assertTrue(
                    "\"$text\" needs ${"%.1f".format(needed)}px in tile width ${tile.width} " +
                        "(screenshot=$showScreenshot controller=$showController)",
                    needed <= available + 0.5f
                )
            }
        }
    }

    private fun inflateHud(): ViewGroup {
        val context = themedContext()
        return LayoutInflater.from(context).inflate(R.layout.hud_top, null) as ViewGroup
    }

    private fun themedContext() =
        RuntimeEnvironment.getApplication().apply { setTheme(R.style.Theme_TreadmillHUD) }

    private fun applyOptionalButtons(hud: View, showScreenshot: Boolean, showController: Boolean) {
        HudOptionalButtons.apply(
            hud.context,
            hud.findViewById(R.id.optionalHudButtons),
            hud.findViewById(R.id.btnCamera),
            hud.findViewById(R.id.btnRemote),
            showScreenshot,
            showController
        )
        hud.findViewById<TextView>(R.id.btnUserName).text = "Guest"
    }

    private fun fillLongMetricText(hud: View) {
        hud.findViewById<TextView>(R.id.tvPace).text = "12:34"
        hud.findViewById<TextView>(R.id.tvRawSpeed).text = "(12.0 km/h)"
        hud.findViewById<TextView>(R.id.tvIncline).text = "-10.0%"
        hud.findViewById<TextView>(R.id.tvHeartRate).text = "188"
        hud.findViewById<TextView>(R.id.tvHrSubtitle).apply {
            text = "AVERAGE"
            visibility = View.VISIBLE
        }
        hud.findViewById<TextView>(R.id.tvDfaValue).text = "0.75"
        hud.findViewById<TextView>(R.id.tvFootPodValue).text = "180"
        hud.findViewById<TextView>(R.id.tvBreathingValue).text = "42.0"
        hud.findViewById<TextView>(R.id.tvTime).text = "59:59"
        hud.findViewById<TextView>(R.id.tvTelemetryStatus).apply {
            text = "RECONNECTING"
            visibility = View.VISIBLE
        }
        hud.findViewById<TextView>(R.id.tvDistance).text = "12.34"
        hud.findViewById<TextView>(R.id.tvClimb).text = "1234 ft"
        hud.findViewById<TextView>(R.id.tvTrainingMetrics).text = "188"
        hud.findViewById<TextView>(R.id.btnUserName).text = "Guest"
    }

    private fun metricTiles(hud: View): List<LinearLayout> {
        val row = (hud as ViewGroup).getChildAt(0) as LinearLayout
        return (0 until row.childCount)
            .map { row.getChildAt(it) }
            .filterIsInstance<LinearLayout>()
            .filter { it.id != R.id.volumeBox && it.id != R.id.fanBox && it.id != R.id.serviceButtonsBox }
    }

    private fun measureTextPx(view: TextView, text: String): Float {
        val paint = view.paint
        paint.textSize = view.textSize
        paint.typeface = view.typeface ?: Typeface.create("sans-serif-condensed", Typeface.NORMAL)
        paint.letterSpacing = view.letterSpacing
        return paint.measureText(text)
    }
}
