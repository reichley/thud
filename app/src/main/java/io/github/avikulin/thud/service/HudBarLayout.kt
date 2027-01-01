package io.github.avikulin.thud.service

/**
 * HUD bar width math for the 1920×1080 @ 160 dpi console.
 * Metric tiles share leftover width after volume, fan, and service buttons.
 * When Screenshot and Controller are both shown they stack in one normal
 * button slot so leftover tile width matches the single-optional-button case.
 */
object HudBarLayout {

    data class ConsoleSpec(
        val screenWidthPx: Int,
        val edgeMarginPx: Int,
        val tileGapPx: Int,
        val boxPaddingPx: Int,
        val boxMarginPx: Int,
        val volumeTileWidthPx: Int,
        val serviceButtonWidthPx: Int,
        val serviceButtonHeightPx: Int,
        val optionalStackGapPx: Int,
        val userButtonWidthPx: Int,
        val metricTileCount: Int = 10
    ) {
        companion object {
            /** NordicTrack Commercial 2450 console: 1920×1080, 160 dpi (1 dp = 1 px). */
            val NORDICTRACK_2450 = ConsoleSpec(
                screenWidthPx = 1920,
                edgeMarginPx = 8,
                tileGapPx = 6,
                boxPaddingPx = 4,
                boxMarginPx = 2,
                volumeTileWidthPx = 72,
                serviceButtonWidthPx = 80,
                serviceButtonHeightPx = 80,
                optionalStackGapPx = 2,
                // padding 8+4 + 40 dp icon + 5-character 28 sp name + 8 dp text pad
                userButtonWidthPx = 145
            )
        }
    }

    data class ButtonSize(val widthPx: Int, val heightPx: Int)

    data class TextSample(
        val text: String,
        val textSizeSp: Float,
        val letterSpacing: Float,
        val widthFactor: Float
    )

    fun compactOptionalButtons(showScreenshot: Boolean, showController: Boolean): Boolean =
        showScreenshot && showController

    fun optionalButtonsOccupiedWidthPx(
        showScreenshot: Boolean,
        showController: Boolean,
        fullWidthPx: Int,
        gapPx: Int
    ): Int {
        if (!showScreenshot && !showController) return 0
        return gapPx + fullWidthPx
    }

    fun optionalButtonsOccupiedWidthIfFullPx(
        showScreenshot: Boolean,
        showController: Boolean,
        fullWidthPx: Int,
        gapPx: Int
    ): Int {
        var width = 0
        if (showScreenshot) width += gapPx + fullWidthPx
        if (showController) width += gapPx + fullWidthPx
        return width
    }

    fun optionalButtonSizePx(
        showScreenshot: Boolean,
        showController: Boolean,
        fullWidthPx: Int,
        fullHeightPx: Int,
        stackGapPx: Int
    ): ButtonSize {
        return if (compactOptionalButtons(showScreenshot, showController)) {
            ButtonSize(fullWidthPx, (fullHeightPx - stackGapPx) / 2)
        } else {
            ButtonSize(fullWidthPx, fullHeightPx)
        }
    }

    fun hudWidthPx(spec: ConsoleSpec): Int =
        (spec.screenWidthPx - 2 * spec.edgeMarginPx).coerceAtLeast(0)

    fun metricTileWidthPx(
        spec: ConsoleSpec,
        showScreenshot: Boolean,
        showController: Boolean
    ): Float = metricTileWidthPx(
        spec,
        optionalButtonsOccupiedWidthPx(
            showScreenshot,
            showController,
            spec.serviceButtonWidthPx,
            spec.tileGapPx
        )
    )

    fun metricTileWidthIfOptionalButtonsStayFullPx(
        spec: ConsoleSpec,
        showScreenshot: Boolean,
        showController: Boolean
    ): Float = metricTileWidthPx(
        spec,
        optionalButtonsOccupiedWidthIfFullPx(
            showScreenshot,
            showController,
            spec.serviceButtonWidthPx,
            spec.tileGapPx
        )
    )

    fun estimatedTextWidthPx(sample: TextSample): Float {
        if (sample.text.isEmpty()) return 0f
        val glyphs = sample.text.length * sample.textSizeSp * sample.widthFactor
        val spacing = if (sample.text.length == 1) {
            0f
        } else {
            sample.letterSpacing * sample.textSizeSp * (sample.text.length - 1)
        }
        return glyphs + spacing
    }

    /**
     * Longest HUD labels / units that must stay fully visible on the console.
     * Width factors are conservative condensed estimates at 160 dpi.
     */
    fun consoleLabelSamples(): List<TextSample> = listOf(
        TextSample("HEART RATE", 10f, 0.08f, 0.62f),
        TextSample("RECONNECTING", 10f, 0.04f, 0.62f),
        TextSample("FOOT POD", 10f, 0.08f, 0.62f),
        TextSample("INCLINE", 10f, 0.08f, 0.62f),
        TextSample("(12.0 km/h)", 10f, 0.04f, 0.62f),
        TextSample("(12.0 mph)", 10f, 0.04f, 0.62f),
        TextSample("AVERAGE", 10f, 0.04f, 0.62f)
    )

    private fun metricTileWidthPx(spec: ConsoleSpec, optionalOccupiedPx: Int): Float {
        val metricGaps = spec.metricTileCount * spec.tileGapPx
        val volumeAndFan = 2 * (spec.volumeTileWidthPx + 2 * spec.boxMarginPx)
        val alwaysOnService =
            6 * spec.serviceButtonWidthPx + spec.userButtonWidthPx + 6 * spec.tileGapPx
        val remain = hudWidthPx(spec) - metricGaps - volumeAndFan - alwaysOnService - optionalOccupiedPx
        return remain / spec.metricTileCount.toFloat()
    }
}
