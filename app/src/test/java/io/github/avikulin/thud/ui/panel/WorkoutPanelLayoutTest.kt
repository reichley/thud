package io.github.avikulin.thud.ui.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Workout panel height is derived from step count and capped so the panel
 * never covers the bottom chart. These cases lock that math for the
 * 1920×1080 console and for small / empty layouts.
 */
class WorkoutPanelLayoutTest {

    // Pixel sizes matching dimens.xml at mdpi, as used on the 1920×1080 console.
    private val padding = 12
    private val header = 48
    private val stepHeight = 40
    private val stepMargin = 4
    private val buttonSize = 44

    private val screenHeight = 1080
    private val panelYOffset = 108 // 0.10 * 1080
    private val chartHeight = 378 // 0.35 * 1080
    private val edgeMargin = 8
    private val defaultMaxHeight = 540 // 0.50 * 1080

    private fun content(stepCount: Int, detailHeight: Int = 0): Int =
        WorkoutPanelLayout.contentHeightPx(
            WorkoutPanelLayout.ContentSpec(
                stepCount = stepCount,
                panelPaddingPx = padding,
                headerHeightPx = header,
                stepItemHeightPx = stepHeight,
                stepItemMarginPx = stepMargin,
                controlButtonSizePx = buttonSize,
                currentStepDetailHeightPx = detailHeight
            )
        )

    private fun maxHeight(chartVisible: Boolean, height: Int = screenHeight): Int =
        WorkoutPanelLayout.maxHeightPx(
            WorkoutPanelLayout.ScreenSpec(
                screenHeightPx = height,
                panelYOffsetPx = if (height == screenHeight) panelYOffset else (height * 0.10f).toInt(),
                chartHeightPx = if (height == screenHeight) chartHeight else (height * 0.35f).toInt(),
                edgeMarginPx = edgeMargin,
                defaultMaxHeightPx = if (height == screenHeight) defaultMaxHeight else (height * 0.50f).toInt(),
                chartVisible = chartVisible
            )
        )

    private fun resolved(stepCount: Int, chartVisible: Boolean, detailHeight: Int = 0): Int {
        val contentHeight = content(stepCount, detailHeight)
        val max = maxHeight(chartVisible)
        return WorkoutPanelLayout.resolvedHeightPx(contentHeight, max)
    }

    @Test
    fun oneStepShrinksToContentHeight() {
        val height = resolved(stepCount = 1, chartVisible = true)
        assertEquals(content(1), height)
        assertTrue("1-step panel should be shorter than the old fixed 50% height", height < defaultMaxHeight)
    }

    @Test
    fun threeStepsShrinkToContentHeight() {
        val height = resolved(stepCount = 3, chartVisible = true)
        assertEquals(content(3), height)
        assertTrue(height < defaultMaxHeight)
        assertTrue(content(3) > content(1))
    }

    @Test
    fun fiveStepsShrinkToContentHeight() {
        val height = resolved(stepCount = 5, chartVisible = true)
        assertEquals(content(5), height)
        assertTrue(height < defaultMaxHeight)
        assertTrue(content(5) > content(3))
    }

    @Test
    fun twentyStepsCapAboveChartWhenChartVisible() {
        val height = resolved(stepCount = 20, chartVisible = true)
        val max = maxHeight(chartVisible = true)
        assertEquals(max, height)
        assertTrue(content(20) > max)

        val chartTop = WorkoutPanelLayout.chartTopPx(screenHeight, chartHeight, edgeMargin)
        val panelBottom = panelYOffset + height
        assertTrue(
            "panel bottom $panelBottom must stay at or above chartTop-gap ${chartTop - edgeMargin}",
            panelBottom <= chartTop - edgeMargin
        )
    }

    @Test
    fun thirtyStepsAlsoStayAboveChart() {
        val height = resolved(stepCount = 30, chartVisible = true)
        val chartTop = WorkoutPanelLayout.chartTopPx(screenHeight, chartHeight, edgeMargin)
        assertTrue(panelYOffset + height <= chartTop - edgeMargin)
        assertEquals(maxHeight(chartVisible = true), height)
    }

    @Test
    fun chartVisibleMaxHeightUsesChartClearanceFormula() {
        val expected = screenHeight - panelYOffset - (chartHeight + 2 * edgeMargin)
        assertEquals(expected, maxHeight(chartVisible = true))
    }

    @Test
    fun chartHiddenAllowsDefaultFractionWhileStillCappingToScreen() {
        val hiddenMax = maxHeight(chartVisible = false)
        val available = screenHeight - panelYOffset - edgeMargin
        assertEquals(minOf(defaultMaxHeight, available), hiddenMax)
        assertTrue(hiddenMax > 0)
    }

    @Test
    fun shortWorkoutShrinksWhetherChartIsVisibleOrHidden() {
        val visible = resolved(stepCount = 3, chartVisible = true)
        val hidden = resolved(stepCount = 3, chartVisible = false)
        assertEquals(content(3), visible)
        assertEquals(content(3), hidden)
    }

    @Test
    fun longWorkoutUsesHiddenMaxWhenChartIsHidden() {
        val height = resolved(stepCount = 20, chartVisible = false)
        assertEquals(maxHeight(chartVisible = false), height)
        assertTrue(content(20) > height)
        assertTrue(panelYOffset + height <= screenHeight - edgeMargin)
    }

    @Test
    fun zeroStepsStillHasPositiveChromeHeight() {
        val height = content(0)
        assertTrue(height > 0)
        val resolvedHeight = WorkoutPanelLayout.resolvedHeightPx(height, maxHeight(chartVisible = true))
        assertTrue(resolvedHeight > 0)
        assertEquals(height, resolvedHeight)
    }

    @Test
    fun smallScreenKeepsPositiveMinHeightAndClearsChart() {
        val smallHeight = 240
        val yOffset = 24
        val chart = 84
        val spec = WorkoutPanelLayout.ScreenSpec(
            screenHeightPx = smallHeight,
            panelYOffsetPx = yOffset,
            chartHeightPx = chart,
            edgeMarginPx = edgeMargin,
            defaultMaxHeightPx = 120,
            chartVisible = true
        )
        val max = WorkoutPanelLayout.maxHeightPx(spec)
        assertTrue(max > 0)

        val resolvedHeight = WorkoutPanelLayout.resolvedHeightPx(content(20), max)
        assertTrue(resolvedHeight > 0)
        val chartTop = WorkoutPanelLayout.chartTopPx(smallHeight, chart, edgeMargin)
        assertTrue(yOffset + resolvedHeight <= chartTop - edgeMargin)
    }

    @Test
    fun tinyScreenNeverReturnsZeroOrNegativeHeight() {
        val spec = WorkoutPanelLayout.ScreenSpec(
            screenHeightPx = 40,
            panelYOffsetPx = 20,
            chartHeightPx = 30,
            edgeMarginPx = 8,
            defaultMaxHeightPx = 20,
            chartVisible = true
        )
        val max = WorkoutPanelLayout.maxHeightPx(spec)
        assertTrue(max >= 1)
        val resolvedHeight = WorkoutPanelLayout.resolvedHeightPx(contentHeightPx = 0, maxHeightPx = max)
        assertTrue(resolvedHeight >= 1)
    }

    @Test
    fun currentStepDetailIncreasesContentHeight() {
        val withoutDetail = content(stepCount = 4, detailHeight = 0)
        val withDetail = content(stepCount = 4, detailHeight = 80)
        assertEquals(withoutDetail + 80, withDetail)
    }

    @Test
    fun stopSitsBetweenPreviousAndNext() {
        val row = controlRow()
        assertTrue(row.prev.right <= row.stop.left)
        assertTrue(row.stop.right <= row.reset.left)
        assertTrue(row.reset.right <= row.next.left)
        assertEquals(padding.toFloat(), row.prev.left, 0.01f)
        assertEquals((panelWidth - padding).toFloat(), row.next.right, 0.01f)
    }

    @Test
    fun stopHasExtraGapSoPreviousAndNextAreHarderToHitByAccident() {
        val row = controlRow()
        val prevToStop = row.stop.left - row.prev.right
        val stopToReset = row.reset.left - row.stop.right
        val resetToNext = row.next.left - row.reset.right
        assertEquals(stopGap.toFloat(), prevToStop, 0.01f)
        assertEquals(stopGap.toFloat(), stopToReset, 0.01f)
        assertEquals(buttonMargin.toFloat(), resetToNext, 0.01f)
        assertTrue(prevToStop > resetToNext)
        assertTrue(stopToReset > resetToNext)
    }

    @Test
    fun fourControlButtonsStayWideEnoughToHitOnTheConsolePanel() {
        val row = controlRow()
        val minHitWidth = 48f
        assertTrue(row.prev.width >= minHitWidth)
        assertTrue(row.stop.width >= minHitWidth)
        assertTrue(row.reset.width >= minHitWidth)
        assertTrue(row.next.width >= minHitWidth)
        assertEquals(row.prev.width, row.stop.width, 0.01f)
        assertEquals(row.stop.width, row.next.width, 0.01f)
    }

    private val buttonMargin = 8
    private val stopGap = 16
    // 1920 console * 0.20 panel width. Wider than the old 0.15 so four buttons stay hittable.
    private val panelWidth = 384

    private fun controlRow(): WorkoutPanelLayout.ControlButtonRow =
        WorkoutPanelLayout.controlButtonRow(
            panelWidthPx = panelWidth,
            panelPaddingPx = padding,
            buttonMarginPx = buttonMargin,
            stopGapPx = stopGap
        )
}
