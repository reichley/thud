package io.github.avikulin.thud.service

import android.app.Service
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.ViewOutlineProvider
import android.view.WindowManager
import io.github.avikulin.thud.R
import io.github.avikulin.thud.data.entity.Workout
import io.github.avikulin.thud.domain.engine.ExecutionStep
import io.github.avikulin.thud.domain.engine.WorkoutExecutionState
import io.github.avikulin.thud.ui.panel.WorkoutPanelLayout
import io.github.avikulin.thud.ui.panel.WorkoutPanelView

/**
 * Manages the workout panel overlay lifecycle and updates.
 */
class WorkoutPanelManager(
    private val service: Service,
    private val windowManager: WindowManager,
    private val state: ServiceStateHolder
) {
    companion object {
        private const val TAG = "WorkoutPanelManager"
        private const val REFRESH_INTERVAL_MS = 500L
    }

    /**
     * Callback interface for workout panel control events.
     */
    interface Listener {
        fun onNextStepClicked()
        fun onPrevStepClicked()
        fun onResetToStepClicked()
        fun onStopClicked()
    }

    var listener: Listener? = null

    private var workoutPanelView: WorkoutPanelView? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var refreshTimerActive = false
    private val refreshHandler = Handler(Looper.getMainLooper())
    private val refreshRunnable = object : Runnable {
        override fun run() {
            getWorkoutState?.invoke()?.let { state ->
                applyAdjustmentDisplay()
                workoutPanelView?.updateState(state)
                refreshLayout()
            }
            refreshHandler.postDelayed(this, REFRESH_INTERVAL_MS)
        }
    }

    // Callback to get current workout state for refresh
    var getWorkoutState: (() -> WorkoutExecutionState?)? = null

    /** Speed coefficient, incline offset, and current belt pace for the detail lines. */
    var getAdjustmentDisplay: (() -> Triple<Double, Double, Double>)? = null

    val isVisible: Boolean
        get() = state.isWorkoutPanelVisible.get()

    /**
     * Show the workout panel overlay.
     * Re-uses existing view if available to preserve data.
     */
    fun showPanel() {
        if (state.isWorkoutPanelVisible.get()) return

        val resources = service.resources
        val panelWidthFraction = resources.getFloat(R.dimen.workout_panel_width_fraction)
        val panelTopOffsetFraction = resources.getFloat(R.dimen.workout_panel_top_offset_fraction)

        val panelWidth = OverlayHelper.calculateWidth(state.screenWidth, panelWidthFraction)
        val panelYOffset = OverlayHelper.calculateHeight(state.screenHeight, panelTopOffsetFraction)
        val edgeMargin = resources.getDimensionPixelSize(R.dimen.overlay_edge_margin)

        // Re-use existing view if available, otherwise create new one
        val view = workoutPanelView ?: WorkoutPanelView(service).apply {
            // Set threshold values for HR display
            userLthrBpm = state.userLthrBpm
            // Set up control callbacks
            onNextStepClicked = { listener?.onNextStepClicked() }
            onPrevStepClicked = { listener?.onPrevStepClicked() }
            onResetToStepClicked = { listener?.onResetToStepClicked() }
            onStopClicked = { listener?.onStopClicked() }
            background = HudGlassTiles.panelDrawable(service)
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }.also { workoutPanelView = it }

        val panelHeight = computePanelHeight(view)
        val params = OverlayHelper.createOverlayParams(
            width = panelWidth,
            height = panelHeight,
            gravity = Gravity.START or Gravity.TOP,
            x = edgeMargin,
            y = panelYOffset
        )
        panelParams = params

        windowManager.addView(view, params)
        state.isWorkoutPanelVisible.set(true)
        Log.d(TAG, "Workout panel shown height=$panelHeight")
    }

    /**
     * Hide the workout panel overlay.
     * Removes from window manager but keeps the view so data is preserved.
     */
    fun hidePanel() {
        if (!state.isWorkoutPanelVisible.get()) return

        // Stop refresh timer
        stopRefresh()

        // Remove from window manager but keep view reference (preserves data)
        workoutPanelView?.let {
            try {
                windowManager.removeView(it)
            } catch (e: Exception) {
                Log.e(TAG, "Error removing workout panel: ${e.message}")
            }
        }
        panelParams = null
        state.isWorkoutPanelVisible.set(false)
        Log.d(TAG, "Workout panel hidden")
    }

    /**
     * Recalculate overlay height from current steps and chart visibility.
     * Safe to call when the panel is hidden.
     */
    fun refreshLayout() {
        if (!state.isWorkoutPanelVisible.get()) return
        val view = workoutPanelView ?: return
        val params = panelParams ?: return
        val newHeight = computePanelHeight(view)
        if (params.height == newHeight) return
        params.height = newHeight
        try {
            windowManager.updateViewLayout(view, params)
            Log.d(TAG, "Workout panel resized to $newHeight")
        } catch (e: Exception) {
            Log.e(TAG, "Error resizing workout panel: ${e.message}")
        }
    }

    /**
     * Update the panel with workout info.
     */
    fun setWorkoutInfo(workout: Workout, steps: List<ExecutionStep>, phaseCounts: Triple<Int, Int, Int>? = null) {
        workoutPanelView?.apply {
            userLthrBpm = state.userLthrBpm
            setWorkoutName(workout.name)
            setSteps(steps, phaseCounts)
        }
        refreshLayout()
    }

    /**
     * Update the panel with workout name and steps.
     */
    fun setWorkoutName(name: String) {
        workoutPanelView?.setWorkoutName(name)
    }

    /**
     * Update the panel steps.
     */
    fun setSteps(steps: List<ExecutionStep>, phaseCounts: Triple<Int, Int, Int>? = null) {
        workoutPanelView?.setSteps(steps, phaseCounts)
        refreshLayout()
    }

    /**
     * Update panel state.
     */
    fun updateState(executionState: WorkoutExecutionState) {
        applyAdjustmentDisplay()
        workoutPanelView?.updateState(executionState)
        refreshLayout()
    }

    private fun applyAdjustmentDisplay() {
        val display = getAdjustmentDisplay?.invoke() ?: return
        workoutPanelView?.setAdjustmentDisplay(display.first, display.second, display.third)
    }

    /** Redraw pace and distance labels after the unit system changes. */
    fun invalidatePanel() {
        workoutPanelView?.post { workoutPanelView?.invalidate() }
    }

    /**
     * Start periodic panel refresh.
     */
    fun startRefresh() {
        if (refreshTimerActive) return
        refreshTimerActive = true
        refreshHandler.post(refreshRunnable)
        Log.d(TAG, "Started workout panel refresh timer")
    }

    /**
     * Stop periodic panel refresh.
     */
    fun stopRefresh() {
        if (!refreshTimerActive) return
        refreshHandler.removeCallbacks(refreshRunnable)
        refreshTimerActive = false
        Log.d(TAG, "Stopped workout panel refresh timer")
    }

    /**
     * Clean up resources.
     */
    fun cleanup() {
        stopRefresh()
        refreshHandler.removeCallbacksAndMessages(null)

        workoutPanelView?.let {
            workoutPanelView = null
            try {
                windowManager.removeView(it)
            } catch (e: Exception) {
                Log.e(TAG, "Error removing workout panel: ${e.message}")
            }
        }
        panelParams = null
        state.isWorkoutPanelVisible.set(false)
    }

    private fun computePanelHeight(view: WorkoutPanelView): Int {
        val resources = service.resources
        val panelTopOffsetFraction = resources.getFloat(R.dimen.workout_panel_top_offset_fraction)
        val panelHeightFraction = resources.getFloat(R.dimen.workout_panel_height_fraction)
        val chartHeightFraction = resources.getFloat(R.dimen.chart_height_fraction)
        val edgeMargin = resources.getDimensionPixelSize(R.dimen.overlay_edge_margin)
        val panelYOffset = OverlayHelper.calculateHeight(state.screenHeight, panelTopOffsetFraction)
        val defaultMaxHeight = OverlayHelper.calculateHeight(state.screenHeight, panelHeightFraction)
        val chartHeight = OverlayHelper.calculateHeight(state.screenHeight, chartHeightFraction)

        val maxHeight = WorkoutPanelLayout.maxHeightPx(
            WorkoutPanelLayout.ScreenSpec(
                screenHeightPx = state.screenHeight,
                panelYOffsetPx = panelYOffset,
                chartHeightPx = chartHeight,
                edgeMarginPx = edgeMargin,
                defaultMaxHeightPx = defaultMaxHeight,
                chartVisible = state.isChartVisible.get()
            )
        )
        return WorkoutPanelLayout.resolvedHeightPx(view.desiredContentHeightPx(), maxHeight)
    }
}
