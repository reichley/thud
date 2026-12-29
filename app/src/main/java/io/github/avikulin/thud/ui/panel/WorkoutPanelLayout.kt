package io.github.avikulin.thud.ui.panel

/**
 * Pure workout-panel sizing. Height follows the loaded steps and is capped so
 * the overlay never covers the bottom chart.
 */
object WorkoutPanelLayout {

    data class ContentSpec(
        val stepCount: Int,
        val panelPaddingPx: Int,
        val headerHeightPx: Int,
        val stepItemHeightPx: Int,
        val stepItemMarginPx: Int,
        val controlButtonSizePx: Int,
        val currentStepDetailHeightPx: Int = 0
    )

    data class ScreenSpec(
        val screenHeightPx: Int,
        val panelYOffsetPx: Int,
        val chartHeightPx: Int,
        val edgeMarginPx: Int,
        val defaultMaxHeightPx: Int,
        val chartVisible: Boolean
    )

    fun buttonAreaHeightPx(controlButtonSizePx: Int, panelPaddingPx: Int): Int {
        val buttonHeight = (controlButtonSizePx * 1.5f).toInt()
        return buttonHeight + panelPaddingPx.coerceAtLeast(0) * 2
    }

    data class ButtonSlot(val left: Float, val right: Float) {
        val width: Float get() = (right - left).coerceAtLeast(0f)
    }

    data class ControlButtonRow(
        val prev: ButtonSlot,
        val stop: ButtonSlot,
        val reset: ButtonSlot,
        val next: ButtonSlot
    )

    /**
     * Four equal-width controls: Prev, Stop, Reset/Play, Next.
     * Stop sits between Prev and Next, with a wider gap on both sides so a
     * reach for Prev or Next is less likely to land on Stop.
     */
    fun controlButtonRow(
        panelWidthPx: Int,
        panelPaddingPx: Int,
        buttonMarginPx: Int,
        stopGapPx: Int
    ): ControlButtonRow {
        val padding = panelPaddingPx.coerceAtLeast(0).toFloat()
        val margin = buttonMarginPx.coerceAtLeast(0).toFloat()
        val stopGap = stopGapPx.coerceAtLeast(buttonMarginPx.coerceAtLeast(0)).toFloat()
        val width = panelWidthPx.coerceAtLeast(0).toFloat()
        val gaps = stopGap + stopGap + margin
        val available = (width - 2f * padding - gaps).coerceAtLeast(0f)
        val buttonWidth = available / 4f

        val prevLeft = padding
        val prevRight = prevLeft + buttonWidth
        val stopLeft = prevRight + stopGap
        val stopRight = stopLeft + buttonWidth
        val resetLeft = stopRight + stopGap
        val resetRight = resetLeft + buttonWidth
        val nextLeft = resetRight + margin
        val nextRight = nextLeft + buttonWidth
        return ControlButtonRow(
            prev = ButtonSlot(prevLeft, prevRight),
            stop = ButtonSlot(stopLeft, stopRight),
            reset = ButtonSlot(resetLeft, resetRight),
            next = ButtonSlot(nextLeft, nextRight)
        )
    }

    fun stepListHeightPx(stepCount: Int, stepItemHeightPx: Int, stepItemMarginPx: Int): Int {
        val steps = stepCount.coerceAtLeast(0)
        if (steps == 0) return 0
        val margin = stepItemMarginPx.coerceAtLeast(0)
        return margin + steps * stepItemHeightPx.coerceAtLeast(0) + margin
    }

    fun contentHeightPx(spec: ContentSpec): Int {
        val padding = spec.panelPaddingPx.coerceAtLeast(0)
        val header = spec.headerHeightPx.coerceAtLeast(0)
        val detail = spec.currentStepDetailHeightPx.coerceAtLeast(0)
        val list = stepListHeightPx(spec.stepCount, spec.stepItemHeightPx, spec.stepItemMarginPx)
        val buttons = buttonAreaHeightPx(spec.controlButtonSizePx, padding)
        return (padding + header + list + detail + buttons).coerceAtLeast(1)
    }

    fun chartTopPx(screenHeightPx: Int, chartHeightPx: Int, edgeMarginPx: Int): Int {
        return screenHeightPx - edgeMarginPx.coerceAtLeast(0) - chartHeightPx.coerceAtLeast(0)
    }

    /**
     * Maximum panel height.
     *
     * Chart visible: `screenHeight - panelYOffset - (chartHeight + 2 * edgeMargin)`
     * so the panel bottom stays [edgeMargin] above the chart top.
     *
     * Chart hidden: the existing default fraction, but never past the bottom
     * [edgeMargin].
     */
    fun maxHeightPx(spec: ScreenSpec): Int {
        val minHeight = 1
        val screen = spec.screenHeightPx.coerceAtLeast(minHeight)
        val yOffset = spec.panelYOffsetPx.coerceAtLeast(0)
        val margin = spec.edgeMarginPx.coerceAtLeast(0)
        val availableToBottom = (screen - yOffset - margin).coerceAtLeast(minHeight)
        return if (spec.chartVisible) {
            val reserved = spec.chartHeightPx.coerceAtLeast(0) + 2 * margin
            (screen - yOffset - reserved).coerceAtLeast(minHeight)
        } else {
            minOf(spec.defaultMaxHeightPx.coerceAtLeast(minHeight), availableToBottom)
        }
    }

    fun resolvedHeightPx(contentHeightPx: Int, maxHeightPx: Int, minHeightPx: Int = 1): Int {
        val minHeight = minHeightPx.coerceAtLeast(1)
        val maxHeight = maxHeightPx.coerceAtLeast(minHeight)
        return contentHeightPx.coerceAtLeast(minHeight).coerceAtMost(maxHeight)
    }
}
