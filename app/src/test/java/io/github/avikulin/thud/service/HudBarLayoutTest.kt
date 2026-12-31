package io.github.avikulin.thud.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1920×1080 @ 160 dpi console: metric tiles share leftover HUD width.
 * When Controller and Screenshot are both on, they share one normal
 * button slot so leftover width matches the single-optional-button case
 * and left-side labels / values stay untruncated.
 */
class HudBarLayoutTest {

    private val console = HudBarLayout.ConsoleSpec.NORDICTRACK_2450

    @Test
    fun bothOptionalButtonsShareOneNormalSlot() {
        assertFalse(HudBarLayout.compactOptionalButtons(showScreenshot = false, showController = false))
        assertFalse(HudBarLayout.compactOptionalButtons(showScreenshot = true, showController = false))
        assertFalse(HudBarLayout.compactOptionalButtons(showScreenshot = false, showController = true))
        assertTrue(HudBarLayout.compactOptionalButtons(showScreenshot = true, showController = true))

        val full = console.serviceButtonWidthPx
        val gap = console.tileGapPx
        assertEquals(0, HudBarLayout.optionalButtonsOccupiedWidthPx(false, false, full, gap))
        assertEquals(gap + full, HudBarLayout.optionalButtonsOccupiedWidthPx(true, false, full, gap))
        assertEquals(gap + full, HudBarLayout.optionalButtonsOccupiedWidthPx(false, true, full, gap))
        assertEquals(gap + full, HudBarLayout.optionalButtonsOccupiedWidthPx(true, true, full, gap))
    }

    @Test
    fun stackedButtonsKeepAFullWidthTouchTarget() {
        val full = console.serviceButtonWidthPx
        val height = console.serviceButtonHeightPx
        val stacked = HudBarLayout.optionalButtonSizePx(
            showScreenshot = true,
            showController = true,
            fullWidthPx = full,
            fullHeightPx = height,
            stackGapPx = console.optionalStackGapPx
        )
        assertEquals(full, stacked.widthPx)
        assertTrue("Stacked half-height must stay hittable", stacked.heightPx >= 36)
        assertEquals(height, stacked.heightPx * 2 + console.optionalStackGapPx)

        val single = HudBarLayout.optionalButtonSizePx(
            showScreenshot = true,
            showController = false,
            fullWidthPx = full,
            fullHeightPx = height,
            stackGapPx = console.optionalStackGapPx
        )
        assertEquals(full, single.widthPx)
        assertEquals(height, single.heightPx)
    }

    @Test
    fun compactBothRestoresMetricTileWidthToTheSingleButtonCase() {
        val neither = HudBarLayout.metricTileWidthPx(console, showScreenshot = false, showController = false)
        val cameraOnly = HudBarLayout.metricTileWidthPx(console, showScreenshot = true, showController = false)
        val remoteOnly = HudBarLayout.metricTileWidthPx(console, showScreenshot = false, showController = true)
        val both = HudBarLayout.metricTileWidthPx(console, showScreenshot = true, showController = true)
        val bothIfFullSize = HudBarLayout.metricTileWidthIfOptionalButtonsStayFullPx(
            console,
            showScreenshot = true,
            showController = true
        )

        assertEquals(cameraOnly, remoteOnly)
        assertEquals(cameraOnly, both)
        assertTrue(both > bothIfFullSize)
        assertTrue(neither > cameraOnly)
    }

    @Test
    fun leftSideMetricTextFitsOnTheConsoleInBothConfigurations() {
        val configurations = listOf(
            false to false,
            true to false,
            false to true,
            true to true
        )
        for ((screenshot, controller) in configurations) {
            val tile = HudBarLayout.metricTileWidthPx(console, screenshot, controller)
            val content = tile - 2 * console.boxPaddingPx
            for (sample in HudBarLayout.consoleLabelSamples()) {
                val width = HudBarLayout.estimatedTextWidthPx(sample)
                assertTrue(
                    "\"${sample.text}\" needs ${"%.1f".format(width)}px but tile content is ${"%.1f".format(content)}px " +
                        "(screenshot=$screenshot controller=$controller)",
                    width <= content
                )
            }
        }
    }

    @Test
    fun fullSizeBothButtonsWouldClipConsoleMetricText() {
        val tile = HudBarLayout.metricTileWidthIfOptionalButtonsStayFullPx(
            console,
            showScreenshot = true,
            showController = true
        )
        val content = tile - 2 * console.boxPaddingPx
        val clipped = HudBarLayout.consoleLabelSamples().filter {
            HudBarLayout.estimatedTextWidthPx(it) > content
        }
        assertTrue(
            "Expected at least one metric string to overflow when both optional buttons stay full size",
            clipped.isNotEmpty()
        )
    }
}
