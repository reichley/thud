package io.github.avikulin.thud.service

import android.app.Service
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import io.github.avikulin.thud.R
import io.github.avikulin.thud.data.model.WorkoutDataPoint
import io.github.avikulin.thud.ui.components.CoursePanelView
import io.github.avikulin.thud.ui.components.LiveChartSeriesVisibility
import io.github.avikulin.thud.ui.components.WorkoutChart

/**
 * Manages the workout chart overlay lifecycle and updates.
 */
class ChartManager(
    private val service: Service,
    private val windowManager: WindowManager,
    private val state: ServiceStateHolder,
    private val workoutRecorder: WorkoutRecorder
) {
    companion object {
        private const val TAG = "ChartManager"
        private const val CHART_UPDATE_INTERVAL_MS = 1000L
        private const val PREF_SHOW_SPEED = "chart_show_speed"
        private const val PREF_SHOW_INCLINE = "chart_show_incline"
        private const val PREF_SHOW_HR = "chart_show_hr"
        private const val PREF_SHOW_POWER = "chart_show_power"
        private const val PREF_SHOW_VE = "chart_show_ve"
        private const val PREF_CHART_ZOOM_MODE = "chart_zoom_mode"
    }

    private val prefs: SharedPreferences = service.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)

    private var containerView: LinearLayout? = null
    private var chartView: WorkoutChart? = null
    private var coursePanelView: CoursePanelView? = null
    private var plotHost: FrameLayout? = null
    private var toggleSpeedBtn: TextView? = null
    private var toggleInclineBtn: TextView? = null
    private var toggleHrBtn: TextView? = null
    private var togglePowerBtn: TextView? = null
    private var toggleVeBtn: TextView? = null
    private var toggleFullScaleBtn: TextView? = null
    private var toggleCourseBtn: TextView? = null
    private var courseMode: CourseModeManager? = null
    var onPickCourse: (() -> Unit)? = null
    /** Fired after the chart overlay is shown or hidden so sibling overlays can relayout. */
    var onVisibilityChanged: (() -> Unit)? = null
    private val chartUpdateHandler = Handler(Looper.getMainLooper())
    private var chartTimerActive = false
    private val chartUpdateRunnable = object : Runnable {
        override fun run() {
            updateChart()
            if (state.isChartVisible.get()) {
                chartUpdateHandler.postDelayed(this, CHART_UPDATE_INTERVAL_MS)
            } else {
                chartTimerActive = false
                Log.d(TAG, "Chart update timer stopped - chart no longer visible")
            }
        }
    }

    // Visibility states (persisted to SharedPreferences)
    private var showSpeed = true
    private var showIncline = true
    private var showHr = true
    private var showPower = true
    private var showVe = true
    private var zoomMode = WorkoutChart.ChartZoomMode.TIMEFRAME
    // Sensor flags last pushed onto the live chart. Null until the first apply.
    private var appliedStrydConnected: Boolean? = null
    private var appliedTymeConnected: Boolean? = null

    // For detecting phase transitions (MAIN→COOLDOWN auto-switches zoom from MAIN_PHASE)
    private var lastStepIndex = -1

    // Cached drawables for zoom mode icons
    private var zoomTimeframeDrawable: android.graphics.drawable.Drawable? = null
    private var zoomMainPhaseDrawable: android.graphics.drawable.Drawable? = null
    private var zoomFullDrawable: android.graphics.drawable.Drawable? = null
    private var zoomIconSize = 0
    private var toggleButtonHeight = 0

    // Cached toggle button colors (static + per-series)
    private val colorToggleActiveStroke = ContextCompat.getColor(service, R.color.chart_toggle_active_stroke)
    private val colorToggleInactiveText = ContextCompat.getColor(service, R.color.chart_toggle_inactive_text)
    private val colorToggleInactiveBg = ContextCompat.getColor(service, R.color.chart_toggle_inactive_background)
    private val colorToggleInactiveStroke = ContextCompat.getColor(service, R.color.chart_toggle_inactive_stroke)
    private val resolvedColorCache = HashMap<Int, Int>(12)

    val isVisible: Boolean
        get() = state.isChartVisible.get()

    /**
     * Show the chart overlay.
     * Re-uses existing view if available to preserve data.
     */
    fun showChart() {
        if (state.isChartVisible.get()) return

        // Set flag immediately to prevent duplicate calls
        state.isChartVisible.set(true)

        // Load visibility preferences
        loadVisibilityPreferences()

        val resources = service.resources
        val chartHeightFraction = resources.getFloat(R.dimen.chart_height_fraction)
        val edgeMargin = resources.getDimensionPixelSize(R.dimen.overlay_edge_margin)
        val totalWidth = (state.screenWidth - 2 * edgeMargin).coerceAtLeast(0)
        val chartHeight = OverlayHelper.calculateHeight(state.screenHeight, chartHeightFraction)
        val toggleButtonWidth = resources.getDimensionPixelSize(R.dimen.chart_toggle_button_width)

        val chartParams = OverlayHelper.createOverlayParams(
            width = totalWidth,
            height = chartHeight,
            gravity = Gravity.BOTTOM or Gravity.START,
            x = edgeMargin,
            y = edgeMargin
        )

        // Create or re-use container
        val container = containerView ?: createChartContainer(
            totalWidth,
            chartHeight,
            toggleButtonWidth
        ).also { containerView = it }

        windowManager.addView(container, chartParams)

        // Apply visibility states to chart
        applyVisibilityToChart()
        applyCourseSlotMode()

        // Start periodic chart updates
        scheduleChartUpdate()
        Log.d(TAG, "Chart shown")
        onVisibilityChanged?.invoke()
    }

    /**
     * Create the chart container with toggle buttons and chart.
     */
    private fun createChartContainer(
        totalWidth: Int,
        chartHeight: Int,
        toggleWidth: Int
    ): LinearLayout {
        val context = service

        // Main horizontal container
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = ViewGroup.LayoutParams(totalWidth, chartHeight)
            background = HudGlassTiles.panelDrawable(context)
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }

        // Left side: vertical toggle buttons
        val toggleContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(toggleWidth, chartHeight)
        }

        // Course/Metrics plus the series toggles share the column. Power and VE are
        // hidden (GONE) until their sensor is attached, and the remaining buttons
        // take the free space.
        val baseTextSizePx = context.resources.getDimension(R.dimen.chart_toggle_button_text_size)
        val iconSize = (baseTextSizePx * 1.28f).toInt()

        toggleCourseBtn = createToggleButton(
            context,
            context.getString(R.string.course_toggle_course),
            R.color.course_toggle,
            R.color.course_toggle_dim,
            courseMode?.isCourseSlot() == true
        ) {
            courseMode?.toggleSlotMode()
            applyCourseSlotMode()
        }
        toggleCourseBtn?.typeface = Typeface.DEFAULT_BOLD
        toggleContainer.addView(toggleCourseBtn)

        // Speed: runner drawable (tinted to speed color)
        toggleSpeedBtn = createToggleButton(context, "", R.color.chart_speed, R.color.chart_speed_dim, showSpeed) {
            showSpeed = !showSpeed
            saveVisibilityPreferences()
            applyVisibilityToChart()
            updateToggleButtonState(toggleSpeedBtn!!, showSpeed, R.color.chart_speed, R.color.chart_speed_dim)
        }
        setToggleDrawableIcon(toggleSpeedBtn!!, R.drawable.ic_runner, iconSize, showSpeed, R.color.chart_speed)
        toggleContainer.addView(toggleSpeedBtn)

        // Incline: mountains drawable (tinted to incline color)
        toggleInclineBtn = createToggleButton(context, "", R.color.chart_incline, R.color.chart_incline_dim, showIncline) {
            showIncline = !showIncline
            saveVisibilityPreferences()
            applyVisibilityToChart()
            updateToggleButtonState(toggleInclineBtn!!, showIncline, R.color.chart_incline, R.color.chart_incline_dim)
        }
        setToggleDrawableIcon(toggleInclineBtn!!, R.drawable.ic_mountains, iconSize, showIncline, R.color.chart_incline)
        toggleContainer.addView(toggleInclineBtn)

        // HR: heart pulse drawable (tinted to HR color)
        toggleHrBtn = createToggleButton(context, "", R.color.chart_hr, R.color.chart_hr_dim, showHr) {
            showHr = !showHr
            saveVisibilityPreferences()
            applyVisibilityToChart()
            updateToggleButtonState(toggleHrBtn!!, showHr, R.color.chart_hr, R.color.chart_hr_dim)
        }
        setToggleDrawableIcon(toggleHrBtn!!, R.drawable.ic_heart_pulse, iconSize, showHr, R.color.chart_hr)
        toggleContainer.addView(toggleHrBtn)

        // Power: lightning bolt drawable (tinted to power color). Hidden until Stryd is connected.
        togglePowerBtn = createToggleButton(context, "", R.color.chart_power, R.color.chart_power_dim, showPower) {
            showPower = !showPower
            saveVisibilityPreferences()
            applyVisibilityToChart()
            updateToggleButtonState(togglePowerBtn!!, showPower, R.color.chart_power, R.color.chart_power_dim)
        }
        setToggleDrawableIcon(togglePowerBtn!!, R.drawable.ic_lightning, iconSize, showPower, R.color.chart_power)
        toggleContainer.addView(togglePowerBtn)

        // Minute ventilation: text label in the VE color. Hidden until Tymewear is connected.
        toggleVeBtn = createToggleButton(
            context,
            context.getString(R.string.metric_minute_vent),
            R.color.chart_ve,
            R.color.chart_ve_dim,
            showVe
        ) {
            showVe = !showVe
            saveVisibilityPreferences()
            applyVisibilityToChart()
            updateToggleButtonState(toggleVeBtn!!, showVe, R.color.chart_ve, R.color.chart_ve_dim)
        }
        toggleVeBtn?.typeface = Typeface.DEFAULT_BOLD
        toggleContainer.addView(toggleVeBtn)

        // Zoom mode: cycles TIMEFRAME(stopwatch) → MAIN_PHASE(bar chart) → FULL(⇕), always chart_fit_dim background
        zoomTimeframeDrawable = ContextCompat.getDrawable(context, R.drawable.ic_stopwatch)
        zoomMainPhaseDrawable = ContextCompat.getDrawable(context, R.drawable.ic_chart_bar)
        zoomFullDrawable = ContextCompat.getDrawable(context, R.drawable.ic_zoom_vertical)
        zoomIconSize = iconSize
        toggleFullScaleBtn = createToggleButton(context, "", R.color.chart_fit, R.color.chart_fit_dim, true) {
            zoomMode = chartView?.cycleZoomMode() ?: zoomMode
            saveVisibilityPreferences()
            updateZoomButtonAppearance()
        }
        watchIconCentering(toggleFullScaleBtn!!, zoomIconSize)
        updateZoomButtonAppearance()
        toggleContainer.addView(toggleFullScaleBtn)

        container.addView(toggleContainer)

        // Right side: metrics chart or course panel in the same slot
        val chart = chartView ?: WorkoutChart(context).apply {
            fillsBackground = false
            applyUserSettings(WorkoutChart.ChartUserSettings(
                lthrBpm = state.userLthrBpm,
                ftpWatts = state.userFtpWatts,
                hrZone2Start = state.hrZone2Start,
                hrZone3Start = state.hrZone3Start,
                hrZone4Start = state.hrZone4Start,
                hrZone5Start = state.hrZone5Start,
                powerZone2Start = state.powerZone2Start,
                powerZone3Start = state.powerZone3Start,
                powerZone4Start = state.powerZone4Start,
                powerZone5Start = state.powerZone5Start
                // hrMinBpm uses default (60 BPM) for live chart - needs wide range
            ))
            setZoomMode(zoomMode)
            setZoomTimeframeMinutes(state.chartZoomTimeframeMinutes)
        }.also { chartView = it }
        chart.fillsBackground = false

        val plotParams = LinearLayout.LayoutParams(
            totalWidth - toggleWidth,
            chartHeight
        )
        val host = plotHost ?: FrameLayout(context).also { plotHost = it }
        host.layoutParams = plotParams
        if (chart.parent != null) {
            (chart.parent as? ViewGroup)?.removeView(chart)
        }
        chart.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        if (chart.parent == null) host.addView(chart)

        val panel = coursePanelView ?: CoursePanelView(context).also { created ->
            created.onPickCourse = { onPickCourse?.invoke() }
            created.onToggleAutoIncline = {
                val manager = courseMode
                if (manager != null) manager.setAutoIncline(!manager.autoIncline)
            }
            created.onCycleGradeScale = {
                val manager = courseMode
                if (manager != null) {
                    val scales = CourseModeManager.GRADE_SCALES
                    val next = scales[(scales.indexOf(manager.gradeScalePercent) + 1).mod(scales.size)]
                    manager.setGradeScale(next)
                }
            }
            created.onToggleTopo = {
                val manager = courseMode
                if (manager != null) manager.setTopoEnabled(!manager.topoEnabled)
            }
            created.onSeekCourseDistance = { distanceM ->
                courseMode?.seekToCourseDistance(distanceM)
            }
            coursePanelView = created
        }
        if (panel.parent != null) {
            (panel.parent as? ViewGroup)?.removeView(panel)
        }
        panel.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        if (panel.parent == null) host.addView(panel)
        if (host.parent != null) {
            (host.parent as? ViewGroup)?.removeView(host)
        }
        container.addView(host)

        return container
    }

    fun attachCourseMode(manager: CourseModeManager) {
        courseMode = manager
        manager.onStateChanged = {
            chartUpdateHandler.post {
                applyCourseSlotMode()
                refreshCoursePanel()
            }
        }
    }

    private fun applyCourseSlotMode() {
        val courseSlot = courseMode?.isCourseSlot() == true
        chartView?.visibility = if (courseSlot) View.GONE else View.VISIBLE
        coursePanelView?.visibility = if (courseSlot) View.VISIBLE else View.GONE
        val seriesVisibility = if (courseSlot) View.GONE else View.VISIBLE
        toggleSpeedBtn?.visibility = seriesVisibility
        toggleInclineBtn?.visibility = seriesVisibility
        toggleHrBtn?.visibility = seriesVisibility
        toggleFullScaleBtn?.visibility = seriesVisibility
        if (courseSlot) {
            togglePowerBtn?.visibility = View.GONE
            toggleVeBtn?.visibility = View.GONE
        } else {
            applyVisibilityToChart()
        }
        toggleCourseBtn?.let { btn ->
            val active = courseSlot
            btn.text = service.getString(
                if (active) R.string.course_toggle_metrics else R.string.course_toggle_course
            )
            updateToggleButtonState(btn, active, R.color.course_toggle, R.color.course_toggle_dim)
        }
        refreshCoursePanel()
    }

    fun refreshCoursePanel() {
        val manager = courseMode ?: return
        coursePanelView?.bind(manager.snapshot(), workoutRecorder.getWorkoutData())
    }

    /**
     * Create a toggle button for line visibility.
     */
    private fun createToggleButton(
        context: Context,
        symbol: String,
        colorResId: Int,
        dimColorResId: Int,
        initialState: Boolean,
        onClick: () -> Unit
    ): TextView {
        val resources = context.resources
        val margin = resources.getDimensionPixelSize(R.dimen.chart_toggle_button_margin)
        val textSizePx = resources.getDimension(R.dimen.chart_toggle_button_text_size)
        return TextView(context).apply {
            text = symbol
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, textSizePx)
            gravity = Gravity.CENTER
            val params = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            params.setMargins(margin, margin, margin, margin)
            layoutParams = params
            // Make it look like a button with rounded corners
            setPadding(0, 0, 0, 0)
            setOnClickListener { onClick() }
            updateToggleButtonState(this, initialState, colorResId, dimColorResId)
        }
    }

    /**
     * Update toggle button visual state.
     * Uses bright color for symbol, dim color for background when active.
     */
    private fun updateToggleButtonState(button: TextView, isActive: Boolean, colorResId: Int, dimColorResId: Int) {
        val resources = service.resources
        val color = resolvedColorCache.getOrPut(colorResId) { ContextCompat.getColor(service, colorResId) }
        val dimColor = resolvedColorCache.getOrPut(dimColorResId) { ContextCompat.getColor(service, dimColorResId) }
        val cornerRadius = resources.getDimension(R.dimen.chart_toggle_button_corner_radius)
        val strokeWidth = resources.getDimensionPixelSize(R.dimen.chart_toggle_button_stroke_width)

        if (isActive) {
            button.setTextColor(color)
            button.compoundDrawables.forEach { d -> d?.let { DrawableCompat.setTint(it, color) } }
            button.background = createRoundedDrawable(dimColor, cornerRadius, colorToggleActiveStroke, strokeWidth)
            button.alpha = 1.0f
        } else {
            button.setTextColor(colorToggleInactiveText)
            button.compoundDrawables.forEach { d -> d?.let { DrawableCompat.setTint(it, colorToggleInactiveText) } }
            button.background = createRoundedDrawable(colorToggleInactiveBg, cornerRadius, colorToggleInactiveStroke, strokeWidth)
            button.alpha = 0.7f
        }
    }

    /**
     * Set a vector drawable icon on a toggle button, centered vertically and tinted to match state.
     * Must be called AFTER createToggleButton (which sets the initial toggle state colors).
     */
    private fun setToggleDrawableIcon(
        button: TextView,
        drawableResId: Int,
        iconSize: Int,
        isActive: Boolean,
        colorResId: Int
    ) {
        val drawable = ContextCompat.getDrawable(service, drawableResId)?.mutate() ?: return
        drawable.setBounds(0, 0, iconSize, iconSize)
        // Tint to match current toggle state (fixes white-on-first-draw)
        val tintColor = if (isActive) {
            resolvedColorCache.getOrPut(colorResId) { ContextCompat.getColor(service, colorResId) }
        } else {
            colorToggleInactiveText
        }
        DrawableCompat.setTint(drawable, tintColor)
        button.text = ""
        button.setCompoundDrawables(null, drawable, null, null)
        button.compoundDrawablePadding = 0
        watchIconCentering(button, iconSize)
    }

    /**
     * Top compound drawables don't follow gravity, so pad them to the button's current height.
     * Height changes when Power or VE toggles collapse out of the column.
     */
    private fun watchIconCentering(button: TextView, iconSize: Int) {
        button.addOnLayoutChangeListener { v, _, top, _, bottom, _, oldTop, _, oldBottom ->
            val height = bottom - top
            if (height <= 0 || height == oldBottom - oldTop) return@addOnLayoutChangeListener
            val topPad = (height - iconSize) / 2
            if (v.paddingTop != topPad) {
                v.setPadding(0, topPad.coerceAtLeast(0), 0, 0)
            }
        }
    }

    /**
     * Create a rounded rectangle drawable for button background.
     */
    private fun createRoundedDrawable(color: Int, cornerRadius: Float, strokeColor: Int, strokeWidth: Int): android.graphics.drawable.Drawable {
        return android.graphics.drawable.GradientDrawable().apply {
            setColor(color)
            setCornerRadius(cornerRadius)
            setStroke(strokeWidth, strokeColor)
        }
    }

    /**
     * Apply visibility states to chart.
     */
    private fun applyVisibilityToChart() {
        val series = LiveChartSeriesVisibility.resolve(
            LiveChartSeriesVisibility.Toggles(
                showSpeed = showSpeed,
                showIncline = showIncline,
                showHr = showHr,
                showPower = showPower,
                showMinuteVentilation = showVe
            ),
            LiveChartSeriesVisibility.Sensors(
                strydConnected = state.strydConnected,
                tymewearConnected = state.tymeConnected
            )
        )
        appliedStrydConnected = state.strydConnected
        appliedTymeConnected = state.tymeConnected
        chartView?.apply {
            showSpeedLine = series.showSpeed
            showInclineLine = series.showIncline
            showHrLine = series.showHr
            showPowerLine = series.showPower
            showVeLine = series.showMinuteVentilation
            setZoomMode(zoomMode)
            setZoomTimeframeMinutes(state.chartZoomTimeframeMinutes)
            invalidate()
        }
        // Hide the on-chart toggles while the sensor is gone. The saved booleans stay put.
        togglePowerBtn?.visibility = if (series.showPowerToggle) View.VISIBLE else View.GONE
        toggleVeBtn?.visibility = if (series.showMinuteVentilationToggle) View.VISIBLE else View.GONE
    }

    /**
     * Load visibility preferences from SharedPreferences.
     */
    private fun loadVisibilityPreferences() {
        showSpeed = prefs.getBoolean(PREF_SHOW_SPEED, true)
        showIncline = prefs.getBoolean(PREF_SHOW_INCLINE, true)
        showHr = prefs.getBoolean(PREF_SHOW_HR, true)
        showPower = prefs.getBoolean(PREF_SHOW_POWER, true)
        showVe = prefs.getBoolean(PREF_SHOW_VE, true)
        val zoomModeOrdinal = prefs.getInt(PREF_CHART_ZOOM_MODE, WorkoutChart.ChartZoomMode.TIMEFRAME.ordinal)
        zoomMode = WorkoutChart.ChartZoomMode.entries.getOrElse(zoomModeOrdinal) { WorkoutChart.ChartZoomMode.TIMEFRAME }
    }

    /**
     * Save visibility preferences to SharedPreferences.
     */
    private fun saveVisibilityPreferences() {
        prefs.edit()
            .putBoolean(PREF_SHOW_SPEED, showSpeed)
            .putBoolean(PREF_SHOW_INCLINE, showIncline)
            .putBoolean(PREF_SHOW_HR, showHr)
            .putBoolean(PREF_SHOW_POWER, showPower)
            .putBoolean(PREF_SHOW_VE, showVe)
            .putInt(PREF_CHART_ZOOM_MODE, zoomMode.ordinal)
            .apply()
    }

    /** Update zoom button drawable icon for the current mode. */
    private fun updateZoomButtonAppearance() {
        val btn = toggleFullScaleBtn ?: return
        val sourceDrawable = when (zoomMode) {
            WorkoutChart.ChartZoomMode.TIMEFRAME -> zoomTimeframeDrawable
            WorkoutChart.ChartZoomMode.MAIN_PHASE -> zoomMainPhaseDrawable
            WorkoutChart.ChartZoomMode.FULL -> zoomFullDrawable
        } ?: return
        btn.text = ""
        val drawable = sourceDrawable.mutate()
        drawable.setBounds(0, 0, zoomIconSize, zoomIconSize)
        DrawableCompat.setTint(drawable, btn.currentTextColor)
        btn.setCompoundDrawables(null, drawable, null, null)
        btn.compoundDrawablePadding = 0
        val buttonHeight = if (btn.height > 0) btn.height else toggleButtonHeight
        val topPad = ((buttonHeight - zoomIconSize) / 2).coerceAtLeast(0)
        btn.setPadding(0, topPad, 0, 0)
    }

    /**
     * Update the zoom timeframe from settings.
     */
    fun updateZoomTimeframe(minutes: Int) {
        chartView?.setZoomTimeframeMinutes(minutes)
    }

    /**
     * Hide the chart overlay.
     * Removes from window manager but keeps the view so data is preserved.
     */
    fun hideChart() {
        if (!state.isChartVisible.get() && containerView == null) return

        // Set flag immediately to prevent race conditions
        state.isChartVisible.set(false)

        // Stop chart updates
        chartUpdateHandler.removeCallbacks(chartUpdateRunnable)
        chartTimerActive = false

        // Remove from window manager but keep view reference (preserves data)
        containerView?.let {
            try {
                windowManager.removeView(it)
            } catch (e: Exception) {
                Log.e(TAG, "Error removing chart: ${e.message}")
            }
        }
        Log.d(TAG, "Chart hidden")
        onVisibilityChanged?.invoke()
    }

    /**
     * Toggle chart visibility.
     */
    fun toggleChart() {
        if (state.isChartVisible.get()) {
            hideChart()
        } else {
            showChart()
        }
    }

    /**
     * Schedule periodic chart updates.
     */
    private fun scheduleChartUpdate() {
        chartTimerActive = true
        chartUpdateHandler.postDelayed(chartUpdateRunnable, CHART_UPDATE_INTERVAL_MS)
    }

    /**
     * Ensure the refresh timer is running. Called from telemetry updates
     * to self-heal if the timer stopped unexpectedly.
     */
    fun ensureRefreshRunning() {
        if (!chartTimerActive && state.isChartVisible.get() && containerView != null) {
            Log.d(TAG, "Restarting chart refresh timer (self-heal)")
            scheduleChartUpdate()
        }
    }

    /**
     * Update chart with current workout data.
     * Chart only reads data - recording is done by HUDService.onTelemetryUpdated()
     * which has access to proper step index from the workout engine.
     */
    fun updateChart() {
        if (state.strydConnected != appliedStrydConnected || state.tymeConnected != appliedTymeConnected) {
            applyVisibilityToChart()
        }
        chartView?.setData(workoutRecorder.getWorkoutData())
        if (courseMode?.isCourseSlot() == true) {
            refreshCoursePanel()
        }
    }

    /** Redraw axis labels after the unit system changes. Does not send a speed. */
    fun invalidateChart() {
        chartUpdateHandler.post { chartView?.invalidate() }
    }

    /**
     * Clear chart paths and feed fresh data, forcing a full rebuild.
     * Use after data point values change retroactively (e.g., HR sensor rebinding).
     */
    fun forceFullUpdate() {
        chartView?.clearData()
        updateChart()
    }

    /**
     * Update chart with new HR zone settings.
     */
    fun updateHRZones() {
        chartView?.setHRZones(state.hrZone2Start, state.hrZone3Start, state.hrZone4Start, state.hrZone5Start)
    }

    /**
     * Update chart with new Power zone settings.
     */
    fun updatePowerZones() {
        chartView?.setPowerZones(
            state.powerZone2Start,
            state.powerZone3Start,
            state.powerZone4Start,
            state.powerZone5Start
        )
    }

    /**
     * Update chart threshold values (LTHR, FTP).
     * Should be called when user settings change.
     */
    fun updateThresholds() {
        chartView?.apply {
            lthrBpm = state.userLthrBpm
            ftpWatts = state.userFtpWatts
        }
    }

    /**
     * Set planned workout segments on the chart.
     * Posts to main thread for thread safety.
     */
    fun setPlannedSegments(segments: List<WorkoutChart.PlannedSegment>) {
        chartUpdateHandler.post {
            chartView?.setPlannedSegments(segments)
        }
    }

    /**
     * Clear planned segments from the chart.
     * Posts to main thread for thread safety.
     */
    fun clearPlannedSegments() {
        chartUpdateHandler.post {
            lastStepIndex = -1
            chartView?.clearPlannedSegments()
            // MAIN_PHASE is meaningless without segments — downgrade to TIMEFRAME
            if (zoomMode == WorkoutChart.ChartZoomMode.MAIN_PHASE) {
                zoomMode = WorkoutChart.ChartZoomMode.TIMEFRAME
                chartView?.setZoomMode(zoomMode)
                updateZoomButtonAppearance()
                saveVisibilityPreferences()
            }
        }
    }

    /**
     * Update adjustment coefficients for drawing future step targets.
     * Past steps are not drawn since actual data covers them.
     * Current and future steps are drawn with coefficient applied and positioned
     * relative to actual execution time (handles overrun/underrun from Prev/Next).
     * Posts to main thread for thread safety.
     *
     * @param currentStepIndex Which step we're currently on
     * @param speedCoeff Speed adjustment coefficient
     * @param inclineOffset Incline adjustment offset (0.0 = no adjustment)
     * @param stepElapsedMs How long we've been in the current step (for positioning future segments)
     * @param workoutElapsedMs Total workout elapsed time from engine (for accurate timing)
     */
    fun setAdjustmentCoefficients(
        currentStepIndex: Int,
        speedCoeff: Double,
        inclineOffset: Double,
        stepElapsedMs: Long = 0,
        workoutElapsedMs: Long = 0,
        perStepCoefficients: Map<String, Pair<Double, Double>>? = null
    ) {
        chartUpdateHandler.post {
            val chart = chartView ?: return@post

            // Auto-switch from MAIN_PHASE to TIMEFRAME when entering cooldown
            if (zoomMode == WorkoutChart.ChartZoomMode.MAIN_PHASE && currentStepIndex != lastStepIndex) {
                val prevPhase = chart.getStepPhase(lastStepIndex)
                val newPhase = chart.getStepPhase(currentStepIndex)
                if (prevPhase == WorkoutChart.WorkoutPhase.MAIN && newPhase == WorkoutChart.WorkoutPhase.COOLDOWN) {
                    zoomMode = WorkoutChart.ChartZoomMode.TIMEFRAME
                    chart.setZoomMode(zoomMode)
                    saveVisibilityPreferences()
                    updateZoomButtonAppearance()
                    Log.d(TAG, "Auto-switched zoom from MAIN_PHASE to TIMEFRAME on cooldown entry")
                }
            }
            lastStepIndex = currentStepIndex

            chart.setAdjustmentCoefficients(currentStepIndex, speedCoeff, inclineOffset, stepElapsedMs, workoutElapsedMs, perStepCoefficients)
        }
    }

    /**
     * Clear all chart data.
     * Posts to main thread for thread safety.
     */
    fun clearData() {
        chartUpdateHandler.post {
            chartView?.clearData()
        }
    }

    /**
     * Set chart data directly.
     * Posts to main thread for thread safety.
     */
    fun setData(data: List<WorkoutDataPoint>) {
        chartUpdateHandler.post {
            chartView?.setData(data)
        }
    }

    /**
     * Clean up resources.
     */
    fun cleanup() {
        chartUpdateHandler.removeCallbacks(chartUpdateRunnable)
        chartTimerActive = false

        containerView?.let {
            try {
                windowManager.removeView(it)
            } catch (e: Exception) {
                Log.e(TAG, "Error removing chart: ${e.message}")
            }
        }
        containerView = null
        chartView = null
        coursePanelView = null
        plotHost = null
        toggleSpeedBtn = null
        toggleInclineBtn = null
        toggleHrBtn = null
        togglePowerBtn = null
        toggleVeBtn = null
        toggleFullScaleBtn = null
        toggleCourseBtn = null
        courseMode?.onStateChanged = null
        courseMode = null
        state.isChartVisible.set(false)
        onVisibilityChanged?.invoke()
    }
}
