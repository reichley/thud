package io.github.avikulin.thud.service

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import io.github.avikulin.thud.util.FanLevel
import io.github.avikulin.thud.util.HeartRateZones
import io.github.avikulin.thud.util.PowerZones
import io.github.avikulin.thud.util.VentilationZones
import io.github.avikulin.thud.R
import io.github.avikulin.thud.util.PaceConverter
import io.github.avikulin.thud.util.Units
import com.ifit.glassos.workout.WorkoutState
import java.util.Locale
import kotlin.math.floor

/**
 * Manages the main HUD overlay lifecycle and display updates.
 */
class HUDDisplayManager(
    private val service: Service,
    private val windowManager: WindowManager,
    private val state: ServiceStateHolder
) {
    companion object {
        private const val TAG = "HUDDisplayManager"
    }

    /**
     * Callback interface for HUD button events.
     */
    interface Listener {
        fun onPaceBoxClicked()
        fun onInclineBoxClicked()
        fun onHrBoxClicked()
        fun onDfaBoxClicked()
        fun onFootPodBoxClicked()
        fun onBreathingBoxClicked()
        fun onWorkoutsClicked()
        fun onChartClicked()
        fun onCameraClicked()
        fun onBluetoothClicked()
        fun onRemoteClicked()
        fun onUserClicked()
        fun onSettingsClicked()
        fun onMinimizeClicked()
        fun onCloseClicked()
        fun onFanUpClicked()
        fun onFanDownClicked()
    }

    var listener: Listener? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    // View references
    private var topView: View? = null
    private var tvIncline: TextView? = null
    private var tvPace: TextView? = null
    private var tvRawSpeed: TextView? = null
    private var tvTime: TextView? = null
    private var tvTelemetryStatus: TextView? = null
    private var tvDistance: TextView? = null
    private var tvDistanceUnit: TextView? = null
    private var tvHeartRate: TextView? = null
    private var tvHrLabel: TextView? = null
    private var tvHrSubtitle: TextView? = null
    private var tvClimb: TextView? = null
    private var paceBox: View? = null
    private var inclineBox: View? = null
    private var hrBox: View? = null
    private var dfaBox: View? = null
    private var tvDfaLabel: TextView? = null
    private var tvDfaValue: TextView? = null
    private var tvDfaSubtitle: TextView? = null
    private var footPodBox: View? = null
    private var tvFootPodLabel: TextView? = null
    private var tvFootPodValue: TextView? = null
    private var tvFootPodUnit: TextView? = null
    private var breathingBox: View? = null
    private var tvBreathingLabel: TextView? = null
    private var tvBreathingValue: TextView? = null
    private var tvBreathingUnit: TextView? = null
    private var tvTrainingMetrics: TextView? = null
    private var btnVolumeUp: View? = null
    private var btnVolumeDown: View? = null
    private var btnFanUp: View? = null
    private var btnFanDown: View? = null
    private var tvFanState: TextView? = null
    private var btnWorkouts: View? = null
    private var btnChart: ImageView? = null
    private var btnCamera: ImageView? = null
    private var optionalHudButtons: LinearLayout? = null
    private var btnBluetooth: View? = null
    private var btnRemote: ImageView? = null
    private var btnUser: View? = null
    private var btnUserName: TextView? = null
    private var btnSettings: View? = null
    private var btnMinimize: View? = null
    private var btnClose: View? = null

    // Callback for calculated values (distance, elevation)
    var getCalculatedDistance: (() -> Double)? = null
    var getCalculatedElevation: (() -> Double)? = null
    var getWorkoutElapsedSeconds: (() -> Int)? = null

    // Current treadmill workout state for pace box display
    private var currentTreadmillState: WorkoutState = WorkoutState.WORKOUT_STATE_IDLE
    private var lastSpeedKph: Double = 0.0
    private var lastInclinePercent: Double = Double.NaN
    private var lastHeartRateBpm: Double = Double.NaN
    private var lastDistanceDisplay: Double = Double.NaN
    private var lastClimbDisplay: Double = Double.NaN
    private var lastTelemetryLinkState = TelemetryFreshness.LinkState.LIVE

    // Cached colors — initialized in showHud() to avoid repeated ContextCompat.getColor lookups
    private var colorTextPrimary = 0
    private var colorTextLabel = 0
    private var colorTextLabelDim = 0
    private var colorHrZone3 = 0
    private var colorHrLine = 0
    private var colorPowerLine = 0
    private var colorVeLine = 0
    private var colorToggleOnTint = 0
    private var colorToggleOffTint = 0
    private var colorRemoteNoPermissionTint = 0
    private var colorRemoteMode1Tint = 0
    private var colorRemoteMode2Tint = 0
    private var currentRemoteState = RemoteButtonState.OFF
    private var colorDfaAerobic = 0
    private var colorDfaTransition = 0
    private var colorDfaAnaerobic = 0
    private var colorDfaNoData = 0
    private var colorDfaWaiting = 0

    enum class RemoteButtonState { NO_PERMISSION, OFF, MODE1, MODE2 }
    private val zoneColors = IntArray(6)  // Zone 0-5 colors (shared by HR and Power zones)
    private val veZoneColors = IntArray(5)  // VE zone 0 (no data) plus Endurance, VT1, VT2, VO2 Max

    val isVisible: Boolean
        get() = state.isHudVisible.get()

    // Lightweight formatters to avoid String.format() / Formatter allocation in hot paths.
    // Integer arithmetic splits into integer + fractional parts.
    private fun fmtOneDecimal(v: Double): String {
        val negative = v < 0
        val abs = if (negative) -v else v
        val i = abs.toInt()
        val f = ((abs - i) * 10 + 0.5).toInt()
        return if (f >= 10) {
            if (negative) "-${i + 1}.0" else "${i + 1}.0"
        } else {
            if (negative) "-$i.$f" else "$i.$f"
        }
    }

    private fun fmtTwoDecimal(v: Double): String {
        val i = v.toInt()
        val f = ((v - i) * 100 + 0.5).toInt()
        return if (f >= 100) "${i + 1}.00"
        else if (f < 10) "$i.0$f"
        else "$i.$f"
    }

    /**
     * Show the HUD overlay.
     */
    @SuppressLint("InflateParams")
    fun showHud() {
        // Atomically check if hidden and set to visible; return if already visible
        if (!state.isHudVisible.compareAndSet(false, true)) return

        mainHandler.post {
            val layoutInflater = service.getSystemService(Context.LAYOUT_INFLATER_SERVICE) as LayoutInflater
            val resources = service.resources
            val hudHeightFraction = resources.getFloat(R.dimen.hud_height_fraction)
            val edgeMargin = resources.getDimensionPixelSize(R.dimen.overlay_edge_margin)

            topView = layoutInflater.inflate(R.layout.hud_top, null)
            val hudWidth = (state.screenWidth - 2 * edgeMargin).coerceAtLeast(0)
            val hudHeight = OverlayHelper.calculateHeight(state.screenHeight, hudHeightFraction)
            val hudParams = OverlayHelper.createOverlayParams(
                width = hudWidth,
                height = hudHeight,
                gravity = Gravity.TOP or Gravity.START,
                x = edgeMargin,
                y = edgeMargin
            )

            // Initialize text views before the overlay is shown, so the first frame
            // uses the active unit instead of the metric layout defaults.
            tvIncline = topView?.findViewById(R.id.tvIncline)
            tvPace = topView?.findViewById(R.id.tvPace)
            tvRawSpeed = topView?.findViewById(R.id.tvRawSpeed)
            tvTime = topView?.findViewById(R.id.tvTime)
            tvTelemetryStatus = topView?.findViewById(R.id.tvTelemetryStatus)
            tvDistance = topView?.findViewById(R.id.tvDistance)
            tvDistanceUnit = topView?.findViewById(R.id.tvDistanceUnit)
            tvHeartRate = topView?.findViewById(R.id.tvHeartRate)
            tvHrLabel = topView?.findViewById(R.id.tvHrLabel)
            tvHrSubtitle = topView?.findViewById(R.id.tvHrSubtitle)
            tvClimb = topView?.findViewById(R.id.tvClimb)

            // Initialize touchable boxes
            paceBox = topView?.findViewById(R.id.paceBox)
            inclineBox = topView?.findViewById(R.id.inclineBox)
            hrBox = topView?.findViewById(R.id.hrBox)
            dfaBox = topView?.findViewById(R.id.dfaBox)
            tvDfaLabel = topView?.findViewById(R.id.tvDfaLabel)
            tvDfaValue = topView?.findViewById(R.id.tvDfaValue)
            tvDfaSubtitle = topView?.findViewById(R.id.tvDfaSubtitle)
            footPodBox = topView?.findViewById(R.id.footPodBox)
            tvFootPodLabel = topView?.findViewById(R.id.tvFootPodLabel)
            tvFootPodValue = topView?.findViewById(R.id.tvFootPodValue)
            tvFootPodUnit = topView?.findViewById(R.id.tvFootPodUnit)
            breathingBox = topView?.findViewById(R.id.breathingBox)
            tvBreathingLabel = topView?.findViewById(R.id.tvBreathingLabel)
            tvBreathingValue = topView?.findViewById(R.id.tvBreathingValue)
            tvBreathingUnit = topView?.findViewById(R.id.tvBreathingUnit)
            tvTrainingMetrics = topView?.findViewById(R.id.tvTrainingMetrics)
            btnVolumeUp = topView?.findViewById(R.id.btnVolumeUp)
            btnVolumeDown = topView?.findViewById(R.id.btnVolumeDown)
            btnFanUp = topView?.findViewById(R.id.btnFanUp)
            btnFanDown = topView?.findViewById(R.id.btnFanDown)
            tvFanState = topView?.findViewById(R.id.tvFanState)
            btnWorkouts = topView?.findViewById(R.id.btnWorkouts)
            btnChart = topView?.findViewById(R.id.btnChart)
            btnCamera = topView?.findViewById(R.id.btnCamera)
            optionalHudButtons = topView?.findViewById(R.id.optionalHudButtons)
            btnBluetooth = topView?.findViewById(R.id.btnBluetooth)
            btnRemote = topView?.findViewById(R.id.btnRemote)
            btnUser = topView?.findViewById(R.id.btnUser)
            btnUserName = topView?.findViewById(R.id.btnUserName)
            btnSettings = topView?.findViewById(R.id.btnSettings)
            btnMinimize = topView?.findViewById(R.id.btnMinimize)
            btnClose = topView?.findViewById(R.id.btnClose)

            // Cache colors to avoid repeated ContextCompat.getColor lookups in update methods
            colorTextPrimary = ContextCompat.getColor(service, R.color.text_primary)
            colorTextLabel = ContextCompat.getColor(service, R.color.text_label)
            colorTextLabelDim = ContextCompat.getColor(service, R.color.text_label_dim)
            colorHrZone3 = ContextCompat.getColor(service, R.color.hr_zone_3)
            colorHrLine = ContextCompat.getColor(service, R.color.chart_hr_line)
            colorPowerLine = ContextCompat.getColor(service, R.color.chart_power_line)
            colorVeLine = ContextCompat.getColor(service, R.color.chart_ve)
            applyDefaultTileBackgrounds()
            colorToggleOnTint = ContextCompat.getColor(service, R.color.toggle_button_on_tint)
            colorToggleOffTint = ContextCompat.getColor(service, R.color.toggle_button_off_tint)
            colorRemoteNoPermissionTint = ContextCompat.getColor(service, R.color.remote_no_permission_tint)
            colorRemoteMode1Tint = ContextCompat.getColor(service, R.color.remote_mode1_tint)
            colorRemoteMode2Tint = ContextCompat.getColor(service, R.color.remote_mode2_tint)
            for (zone in 0..5) {
                zoneColors[zone] = ContextCompat.getColor(service, HeartRateZones.getZoneColorResId(zone))
            }
            for (zone in 0..4) {
                veZoneColors[zone] = ContextCompat.getColor(service, VentilationZones.getZoneColorResId(zone))
            }
            colorDfaAerobic = ContextCompat.getColor(service, R.color.dfa_zone_aerobic)
            colorDfaTransition = ContextCompat.getColor(service, R.color.dfa_zone_transition)
            colorDfaAnaerobic = ContextCompat.getColor(service, R.color.dfa_zone_anaerobic)
            colorDfaNoData = ContextCompat.getColor(service, R.color.dfa_zone_no_data)
            colorDfaWaiting = ContextCompat.getColor(service, R.color.dfa_zone_waiting)

            // Set up touch handlers
            paceBox?.setOnClickListener { listener?.onPaceBoxClicked() }
            inclineBox?.setOnClickListener { listener?.onInclineBoxClicked() }
            hrBox?.setOnClickListener { listener?.onHrBoxClicked() }
            dfaBox?.setOnClickListener { listener?.onDfaBoxClicked() }
            footPodBox?.setOnClickListener { listener?.onFootPodBoxClicked() }
            breathingBox?.setOnClickListener { listener?.onBreathingBoxClicked() }
            btnVolumeUp?.setOnClickListener { adjustMediaVolume(AudioManager.ADJUST_RAISE) }
            btnVolumeDown?.setOnClickListener { adjustMediaVolume(AudioManager.ADJUST_LOWER) }
            btnFanUp?.setOnClickListener { listener?.onFanUpClicked() }
            btnFanDown?.setOnClickListener { listener?.onFanDownClicked() }
            btnWorkouts?.setOnClickListener { listener?.onWorkoutsClicked() }
            btnChart?.setOnClickListener { listener?.onChartClicked() }
            btnCamera?.setOnClickListener { listener?.onCameraClicked() }
            btnBluetooth?.setOnClickListener { listener?.onBluetoothClicked() }
            btnRemote?.setOnClickListener { listener?.onRemoteClicked() }
            btnUser?.setOnClickListener { listener?.onUserClicked() }
            btnSettings?.setOnClickListener { listener?.onSettingsClicked() }
            btnMinimize?.setOnClickListener { listener?.onMinimizeClicked() }
            btnClose?.setOnClickListener { listener?.onCloseClicked() }

            applyOptionalHudButtonVisibilityNow(
                state.hudShowScreenshotButton,
                state.hudShowControllerButton
            )

            // Refresh display with current values, then show the overlay.
            refreshHudDisplay()
            windowManager.addView(topView, hudParams)

            Log.d(TAG, "HUD shown")
        }
    }

    /**
     * Hide the HUD overlay.
     */
    fun hideHud() {
        // Atomically check if visible and set to hidden; return if already hidden
        if (!state.isHudVisible.compareAndSet(true, false)) return

        mainHandler.post {
            // Remove HUD view
            topView?.let {
                try {
                    windowManager.removeView(it)
                } catch (e: Exception) {
                    Log.e(TAG, "Error removing HUD: ${e.message}")
                }
            }

            // Clear references
            topView = null
            tvIncline = null
            tvPace = null
            tvRawSpeed = null
            tvTime = null
            tvTelemetryStatus = null
            tvDistance = null
            tvDistanceUnit = null
            tvHeartRate = null
            tvHrLabel = null
            tvHrSubtitle = null
            tvClimb = null
            paceBox = null
            inclineBox = null
            hrBox = null
            dfaBox = null
            tvDfaLabel = null
            tvDfaValue = null
            tvDfaSubtitle = null
            footPodBox = null
            tvFootPodLabel = null
            tvFootPodValue = null
            tvFootPodUnit = null
            breathingBox = null
            tvBreathingLabel = null
            tvBreathingValue = null
            tvBreathingUnit = null
            tvTrainingMetrics = null
            btnVolumeUp = null
            btnVolumeDown = null
            btnFanUp = null
            btnFanDown = null
            tvFanState = null
            btnWorkouts = null
            btnChart = null
            btnCamera = null
            optionalHudButtons = null
            btnBluetooth = null
            btnRemote = null
            btnUser = null
            btnUserName = null
            btnSettings = null
            btnMinimize = null
            btnClose = null

            Log.d(TAG, "HUD hidden")
        }
    }

    /** Apply the default glass tile background to every metric box. */
    private fun applyDefaultTileBackgrounds() {
        val root = topView as? android.view.ViewGroup ?: return
        val row = root.getChildAt(0) as? android.view.ViewGroup ?: return
        for (i in 0 until row.childCount) {
            val child = row.getChildAt(i)
            if (child.id != R.id.serviceButtonsBox) {
                HudGlassTiles.apply(child)
            }
        }
    }

    /**
     * Refresh all HUD display values with current state.
     */
    fun refreshHudDisplay() {
        // Reset cached values so the full refresh always takes effect
        lastInclinePercent = Double.NaN
        lastHeartRateBpm = Double.NaN
        lastDistanceDisplay = Double.NaN
        lastClimbDisplay = Double.NaN
        lastSpeedKph = state.currentSpeedKph
        updatePaceDisplay()
        tvRawSpeed?.text = formatRawSpeed(state.currentSpeedKph)
        tvIncline?.text = "${fmtOneDecimal(state.currentInclinePercent)}%"
        tvHeartRate?.text = if (state.currentHeartRateBpm > 0) state.currentHeartRateBpm.toInt().toString() else "--"
        tvHeartRate?.setTextColor(if (state.currentHeartRateBpm > 0) colorHrLine else colorTextPrimary)

        val distance = getCalculatedDistance?.invoke() ?: 0.0
        val elevation = getCalculatedElevation?.invoke() ?: 0.0
        val flooredDistance = Units.floorHudDistance(distance)
        lastDistanceDisplay = flooredDistance
        tvDistance?.text = fmtTwoDecimal(flooredDistance)
        tvDistanceUnit?.text = Units.distanceUnitLabel()
        lastClimbDisplay = climbDisplayValue(elevation)
        tvClimb?.text = Units.formatClimb(elevation)

        // Update HR box background color based on current zone
        updateHrBoxColor(state.currentHeartRateBpm)

        // Use workout-relative time from recorder (resets when workout starts)
        val elapsedSeconds = getWorkoutElapsedSeconds?.invoke() ?: state.currentElapsedSeconds
        tvTime?.text = PaceConverter.formatDuration(elapsedSeconds)
        updateFanState(state.currentFanLevel)
        updateTelemetryLinkState(lastTelemetryLinkState)
    }

    /**
     * Non-intrusive TIME-box subtitle: DATA STALE or RECONNECTING.
     * Hidden while GlassOS telemetry is live so frozen numbers are obvious.
     */
    fun updateTelemetryLinkState(linkState: TelemetryFreshness.LinkState) {
        lastTelemetryLinkState = linkState
        mainHandler.post {
            val statusView = tvTelemetryStatus ?: return@post
            when (linkState) {
                TelemetryFreshness.LinkState.LIVE -> {
                    statusView.visibility = View.INVISIBLE
                }
                TelemetryFreshness.LinkState.STALE -> {
                    statusView.text = service.getString(R.string.hud_telemetry_stale)
                    statusView.visibility = View.VISIBLE
                }
                TelemetryFreshness.LinkState.RECONNECTING -> {
                    statusView.text = service.getString(R.string.hud_telemetry_reconnecting)
                    statusView.visibility = View.VISIBLE
                }
            }
        }
    }

    fun updateFanState(level: Int) {
        mainHandler.post {
            tvFanState?.text = service.getString(fanStateStringRes(level))
        }
    }

    private fun fanStateStringRes(level: Int): Int = when (level) {
        FanLevel.OFF -> R.string.hud_fan_state_off
        FanLevel.LOW -> R.string.hud_fan_state_low
        FanLevel.MEDIUM -> R.string.hud_fan_state_medium
        FanLevel.HIGH -> R.string.hud_fan_state_high
        FanLevel.AUTO -> R.string.hud_fan_state_auto
        else -> R.string.hud_fan_state_unknown
    }

    /**
     * Update pace display.
     */
    fun updatePace(kph: Double) {
        if (kph == lastSpeedKph) return
        lastSpeedKph = kph
        mainHandler.post {
            updatePaceDisplay()
            tvRawSpeed?.text = formatRawSpeed(kph)
        }
    }

    /**
     * Update the pace box display based on treadmill workout state.
     */
    fun updatePaceBoxState(workoutState: WorkoutState) {
        currentTreadmillState = workoutState
        mainHandler.post {
            updatePaceDisplay()
        }
    }

    /**
     * Update pace display based on current state:
     * - No run in progress (idle, speed=0): Show play icon ▶ with green background
     * - Running (speed > 0): Show pace with normal background
     * - Paused: Show pause icon ❚❚ with normal background
     */
    private fun updatePaceDisplay() {
        val isIdle = currentTreadmillState != WorkoutState.WORKOUT_STATE_PAUSED &&
                (currentTreadmillState != WorkoutState.WORKOUT_STATE_RUNNING || lastSpeedKph <= 0)

        val displayText = when {
            currentTreadmillState == WorkoutState.WORKOUT_STATE_PAUSED -> "❚❚"
            currentTreadmillState == WorkoutState.WORKOUT_STATE_RUNNING && lastSpeedKph > 0 -> {
                PaceConverter.formatPaceFromSpeed(state.getDisplayAdjustedSpeed())
            }
            else -> "▶"  // Idle or stopped
        }
        tvPace?.text = displayText

        // Idle uses a stronger green glass tint so the play tile still reads as ready to start.
        if (isIdle) {
            HudGlassTiles.apply(paceBox, colorHrZone3, HudGlassTiles.STRONG_TINT_STRENGTH)
        } else {
            HudGlassTiles.apply(paceBox)
        }
    }

    /**
     * Update incline display.
     */
    fun updateIncline(percent: Double) {
        if (percent == lastInclinePercent) return
        lastInclinePercent = percent
        mainHandler.post {
            tvIncline?.text = "${fmtOneDecimal(percent)}%"
        }
    }

    /**
     * Update heart rate display.
     */
    fun updateHeartRate(bpm: Double) {
        if (bpm == lastHeartRateBpm) return
        lastHeartRateBpm = bpm
        mainHandler.post {
            tvHeartRate?.text = if (bpm > 0) bpm.toInt().toString() else "--"
            tvHeartRate?.setTextColor(if (bpm > 0) colorHrLine else colorTextPrimary)
            updateHrBoxColor(bpm)
        }
    }

    /**
     * Update HR sensor connection status (label color).
     *
     * @param connected Whether the HR sensor is connected
     */
    fun updateHrSensorStatus(connected: Boolean, reconnecting: Boolean = false) {
        mainHandler.post {
            tvHrLabel?.setTextColor(if (connected) colorTextLabel else colorTextLabelDim)
        }
    }

    /**
     * Update the HR box subtitle showing the active primary sensor's short name (or "AVERAGE").
     * Empty when no sensor connected — INVISIBLE (not GONE) to preserve layout alignment.
     */
    fun updateHrSubtitle(shortName: String) {
        mainHandler.post {
            tvHrSubtitle?.text = shortName
            tvHrSubtitle?.visibility = if (shortName.isEmpty()) View.INVISIBLE else View.VISIBLE
            tvHrSubtitle?.setTextColor(colorTextPrimary)
        }
    }

    /**
     * Update elapsed time display.
     * Uses workout-relative time from recorder if available.
     */
    fun updateElapsedTime(seconds: Int) {
        mainHandler.post {
            // Use workout-relative time (resets when workout starts)
            val elapsedSeconds = getWorkoutElapsedSeconds?.invoke() ?: seconds
            tvTime?.text = PaceConverter.formatDuration(elapsedSeconds)
        }
    }

    /**
     * Update distance display.
     */
    fun updateDistance(distanceKm: Double) {
        // Floor to 2 decimal places of the display unit (never round up)
        val floored = Units.floorHudDistance(distanceKm)
        if (floored == lastDistanceDisplay) return
        lastDistanceDisplay = floored
        mainHandler.post {
            tvDistance?.text = fmtTwoDecimal(floored)
            tvDistanceUnit?.text = Units.distanceUnitLabel()
        }
    }

    /**
     * Update climb/elevation display. Meters, or feet when imperial is selected.
     */
    fun updateClimb(elevationM: Double) {
        val display = climbDisplayValue(elevationM)
        if (display == lastClimbDisplay) return
        lastClimbDisplay = display
        mainHandler.post {
            tvClimb?.text = Units.formatClimb(elevationM)
        }
    }

    private fun formatRawSpeed(kph: Double): String =
        "(${fmtOneDecimal(Units.toDisplaySpeed(kph))} ${Units.speedUnitLabel()})"

    private fun climbDisplayValue(elevationM: Double): Double =
        if (Units.isImperial()) floor(Units.metersToFeet(elevationM)) else floor(elevationM)

    /**
     * Update HR box background color based on heart rate zone.
     */
    private fun updateHrBoxColor(bpm: Double) {
        hrBox?.let { box ->
            val zone = HeartRateZones.getZone(bpm, state.hrZone2Start, state.hrZone3Start, state.hrZone4Start, state.hrZone5Start)
            HudGlassTiles.apply(box, zoneColors[if (zone == 0) 1 else zone])
        }
    }

    /**
     * Update foot pod display based on selected metric and current values.
     *
     * @param metric The selected metric type: "power", "cadence", "stryd_pace"
     * @param connected Whether the foot pod is connected
     */
    fun updateFootPod(metric: String, connected: Boolean, reconnecting: Boolean = false) {
        mainHandler.post {
            if (!connected) {
                tvFootPodValue?.text = if (reconnecting) {
                    service.getString(R.string.bt_status_reconnecting)
                } else {
                    service.getString(R.string.foot_pod_not_connected)
                }
                tvFootPodLabel?.text = service.getString(R.string.label_foot_pod)
                tvFootPodUnit?.text = ""
                HudGlassTiles.apply(footPodBox)
                tvFootPodLabel?.setTextColor(colorTextLabelDim)
                tvFootPodValue?.setTextColor(colorTextPrimary)
                tvFootPodUnit?.setTextColor(colorTextLabel)
                return@post
            }

            // Update based on selected metric
            val (value, label, unit) = when (metric) {
                "power" -> {
                    // Show breakdown: RAW + INCLINE for calibration
                    val rawPower = state.currentRawPowerWatts
                    val inclinePower = state.currentPowerWatts - rawPower
                    val inclineStr = if (inclinePower >= 0) {
                        "+%.0f"
                    } else {
                        "%.0f"  // Negative already has minus sign
                    }
                    Triple(
                        String.format(Locale.US, "%.0f", state.currentPowerWatts),
                        service.getString(R.string.metric_power),
                        String.format(Locale.US, "%.0f $inclineStr", rawPower, inclinePower)
                    )
                }
                "cadence" -> Triple(
                    // Double strides/min to steps/min for display
                    if (state.currentCadenceSpm > 0) (state.currentCadenceSpm * 2).toString() else "--",
                    service.getString(R.string.metric_cadence),
                    service.getString(R.string.unit_spm)
                )
                "stryd_pace" -> {
                    // Calculate pace from Stryd speed (direct measurement from foot pod)
                    val paceStr = if (state.currentStrydSpeedKph > 0) {
                        PaceConverter.formatPaceFromSpeed(state.currentStrydSpeedKph)
                    } else "--"
                    Triple(
                        paceStr,
                        service.getString(R.string.metric_stryd_pace),
                        Units.paceSuffix()
                    )
                }
                else -> Triple(
                    // Double strides/min to steps/min for display
                    if (state.currentCadenceSpm > 0) (state.currentCadenceSpm * 2).toString() else "--",
                    service.getString(R.string.metric_cadence),
                    service.getString(R.string.unit_spm)
                )
            }

            tvFootPodValue?.text = value
            tvFootPodLabel?.text = label
            tvFootPodUnit?.text = unit

            // Set background color based on metric and zone
            val bgZone = when (metric) {
                "power" -> {
                    val power = state.currentPowerWatts
                    if (power > 0) {
                        val zone = PowerZones.getZone(
                            power,
                            state.powerZone2Start, state.powerZone3Start,
                            state.powerZone4Start, state.powerZone5Start
                        )
                        if (zone == 0) 1 else zone
                    } else 1
                }
                else -> 1  // Zone 1 for cadence/pace (no zone concept)
            }
            HudGlassTiles.apply(footPodBox, zoneColors[bgZone])
            tvFootPodLabel?.setTextColor(colorTextLabel)
            tvFootPodValue?.setTextColor(if (metric == "power") colorPowerLine else colorTextPrimary)
            tvFootPodUnit?.setTextColor(colorTextLabel)
        }
    }

    /**
     * Update the Tymewear tile. [metric] is one of [TymewearManager.METRIC_BREATH_RATE],
     * [TymewearManager.METRIC_TIDAL_VOLUME], or [TymewearManager.METRIC_MINUTE_VENTILATION].
     */
    fun updateBreathing(metric: String, connected: Boolean, reconnecting: Boolean = false) {
        mainHandler.post {
            if (!connected) {
                tvBreathingValue?.text = if (reconnecting) {
                    service.getString(R.string.bt_status_reconnecting)
                } else {
                    service.getString(R.string.breathing_not_connected)
                }
                tvBreathingLabel?.text = service.getString(R.string.label_breathing)
                tvBreathingUnit?.text = ""
                HudGlassTiles.apply(breathingBox)
                tvBreathingLabel?.setTextColor(colorTextLabelDim)
                tvBreathingValue?.setTextColor(colorTextPrimary)
                tvBreathingUnit?.setTextColor(colorTextLabel)
                return@post
            }

            val (value, label, unit) = when (metric) {
                TymewearManager.METRIC_TIDAL_VOLUME -> Triple(
                    state.tymeTidalVolume.toString(),
                    service.getString(R.string.metric_tidal_volume),
                    service.getString(R.string.unit_vol_per_br)
                )
                TymewearManager.METRIC_MINUTE_VENTILATION -> Triple(
                    fmtOneDecimal(state.tymeMinuteVolume),
                    service.getString(R.string.metric_minute_vent),
                    service.getString(R.string.unit_vol_per_min)
                )
                else -> Triple(
                    fmtOneDecimal(state.tymeBreathRateBrpm),
                    service.getString(R.string.metric_breath_rate),
                    service.getString(R.string.unit_brpm)
                )
            }
            tvBreathingValue?.text = value
            tvBreathingLabel?.text = label
            tvBreathingUnit?.text = unit
            // Minute ventilation follows the same tile-color rule as HR and power:
            // the background is the current zone. Breath rate and tidal volume stay
            // on the neutral zone color, the way cadence stays neutral on the foot pod.
            val bgColor = if (metric == TymewearManager.METRIC_MINUTE_VENTILATION) {
                val zone = VentilationZones.getZone(
                    state.tymeMinuteVolume,
                    state.veZoneVt1,
                    state.veZoneVt2,
                    state.veZoneVo2Max
                )
                veZoneColors[zone]
            } else {
                zoneColors[1]
            }
            HudGlassTiles.apply(breathingBox, bgColor)
            tvBreathingLabel?.setTextColor(colorTextLabel)
            tvBreathingValue?.setTextColor(
                if (metric == TymewearManager.METRIC_MINUTE_VENTILATION) colorVeLine else colorTextPrimary
            )
            tvBreathingUnit?.setTextColor(colorTextLabel)
        }
    }

    /**
     * Update TSS display.
     *
     * @param tss Training Stress Score (power or HR based)
     */
    fun updateTrainingMetrics(tss: Double) {
        mainHandler.post {
            val tssText = if (tss > 0) {
                tss.toInt().toString()
            } else {
                service.getString(R.string.default_tss)
            }
            tvTrainingMetrics?.text = tssText
        }
    }

    /**
     * Show or hide the optional Screenshot and Controller buttons.
     * Defaults come from settings; callers can pass preview values while
     * the settings dialog is open.
     */
    fun applyOptionalHudButtonVisibility(
        showScreenshot: Boolean = state.hudShowScreenshotButton,
        showController: Boolean = state.hudShowControllerButton
    ) {
        mainHandler.post {
            applyOptionalHudButtonVisibilityNow(showScreenshot, showController)
        }
    }

    private fun applyOptionalHudButtonVisibilityNow(
        showScreenshot: Boolean,
        showController: Boolean
    ) {
        val group = optionalHudButtons ?: return
        val camera = btnCamera ?: return
        val remote = btnRemote ?: return
        HudOptionalButtons.apply(
            service,
            group,
            camera,
            remote,
            showScreenshot,
            showController
        )
    }

    /**
     * Update camera button appearance to reflect enabled/disabled state.
     */
    fun updateCameraButtonState(isEnabled: Boolean) {
        mainHandler.post {
            updateToggleButtonStyle(btnCamera, isEnabled)
        }
    }

    /**
     * Update chart button appearance to reflect enabled/disabled state.
     */
    fun updateChartButtonState(isEnabled: Boolean) {
        mainHandler.post {
            updateToggleButtonStyle(btnChart, isEnabled)
        }
    }

    /**
     * Update remote button to reflect current state:
     * NO_PERMISSION (red), OFF (gray), MODE1/take-over (green), MODE2/pass-through (blue).
     */
    fun updateRemoteButtonState(state: RemoteButtonState) {
        mainHandler.post {
            val btn = btnRemote ?: return@post
            currentRemoteState = state
            when (state) {
                RemoteButtonState.NO_PERMISSION ->
                    setButtonStyle(btn, R.drawable.service_button_remote_no_permission, colorRemoteNoPermissionTint)
                RemoteButtonState.OFF ->
                    setButtonStyle(btn, R.drawable.service_button_border, colorToggleOffTint)
                RemoteButtonState.MODE1 ->
                    setButtonStyle(btn, R.drawable.service_button_remote_mode1, colorRemoteMode1Tint)
                RemoteButtonState.MODE2 ->
                    setButtonStyle(btn, R.drawable.service_button_remote_mode2, colorRemoteMode2Tint)
            }
        }
    }

    /**
     * Flash the remote button briefly to indicate a key press was received.
     * Uses mode-appropriate blink color (green for Mode 1, blue for Mode 2).
     */
    fun blinkRemoteButton() {
        mainHandler.post {
            val btn = btnRemote ?: return@post
            val blinkRes = if (RemoteControlBridge.isActive)
                R.drawable.service_button_remote_mode1_blink else R.drawable.service_button_remote_mode2_blink
            btn.setBackgroundResource(blinkRes)
            mainHandler.postDelayed({
                updateRemoteButtonState(currentRemoteState)
            }, 200L)
        }
    }

    /**
     * Apply button styling: background drawable and icon tint.
     * All service buttons use shape drawables with rounded corners and borders.
     */
    private fun setButtonStyle(button: ImageView, backgroundRes: Int, tintColor: Int) {
        button.setBackgroundResource(backgroundRes)
        button.setColorFilter(tintColor, android.graphics.PorterDuff.Mode.SRC_IN)
    }

    /**
     * Apply toggle button styling (on/off).
     */
    private fun updateToggleButtonStyle(button: ImageView?, isOn: Boolean) {
        button ?: return
        if (isOn) {
            setButtonStyle(button, R.drawable.service_button_toggle_on, colorToggleOnTint)
        } else {
            setButtonStyle(button, R.drawable.service_button_border, colorToggleOffTint)
        }
    }

    /**
     * Clean up resources.
     */
    fun cleanup() {
        mainHandler.removeCallbacksAndMessages(null)

        topView?.let { view ->
            topView = null
            try {
                windowManager.removeView(view)
            } catch (e: Exception) {
                Log.e(TAG, "Error removing HUD: ${e.message}")
            }
        }
        state.isHudVisible.set(false)
    }

    /**
     * Get overlay-relative bounds for a HUD box.
     * getLocationOnScreen() returns absolute screen coords (includes status bar),
     * but overlay LayoutParams.y is relative to the overlay coordinate system
     * (starts below status bar). Subtract HUD root's screen y to correct.
     */
    private fun getBoxBounds(box: View?): IntArray? {
        val b = box ?: return null
        val root = topView ?: return null
        val boxLoc = IntArray(2)
        val rootLoc = IntArray(2)
        b.getLocationOnScreen(boxLoc)
        root.getLocationOnScreen(rootLoc)
        return intArrayOf(boxLoc[0], boxLoc[1] - rootLoc[1], b.width, b.height)
    }

    /**
     * Update the user button to show the first 5 characters of the profile name.
     */
    fun updateUserButton(profileName: String) {
        mainHandler.post {
            btnUserName?.text = if (profileName.length > 5) profileName.take(5) else profileName
        }
    }

    fun getUserButtonBounds(): IntArray? = getBoxBounds(btnUser)

    /**
     * Returns the absolute screen X of the close button's right edge,
     * used by PopupManager to right-align the user dropdown.
     */
    fun getCloseButtonRightEdge(): Int {
        val close = btnClose ?: return 0
        val loc = IntArray(2)
        close.getLocationOnScreen(loc)
        return loc[0] + close.width
    }

    fun getFootPodBoxBounds(): IntArray? = getBoxBounds(footPodBox)

    fun getHrBoxBounds(): IntArray? = getBoxBounds(hrBox)

    fun getDfaBoxBounds(): IntArray? = getBoxBounds(dfaBox)

    /**
     * Update DFA alpha1 display value with smooth gradient background.
     * Green (1.0) → Amber (0.75) → Red (0.5), clamped at extremes.
     */
    fun updateDfaAlpha1(alpha1: Double, isValid: Boolean) {
        mainHandler.post {
            if (!isValid) {
                tvDfaValue?.text = "--"
                tvDfaValue?.setTextColor(colorTextPrimary)
                HudGlassTiles.apply(dfaBox, colorDfaNoData)
                return@post
            }
            val dfaColor = dfaGradientColor(alpha1)
            tvDfaValue?.text = String.format(Locale.US, "%.2f", alpha1)
            tvDfaValue?.setTextColor(dfaColor)
            HudGlassTiles.apply(dfaBox, dfaColor)
        }
    }

    /**
     * Show DFA box in "waiting" state with countdown timer.
     * Blue-grey background (HR zone 1 color) distinguishes from dark "no sensor" state.
     */
    fun updateDfaWaitingForData(remainingSeconds: Int) {
        mainHandler.post {
            val minutes = remainingSeconds / 60
            val seconds = remainingSeconds % 60
            tvDfaValue?.text = String.format(Locale.US, "%d:%02d", minutes, seconds)
            tvDfaValue?.setTextColor(colorTextPrimary)
            HudGlassTiles.apply(dfaBox, colorDfaWaiting)
        }
    }

    /**
     * Smooth gradient: green at 1.0 → amber at 0.75 → red at 0.5.
     * Values above 1.0 clamp to green, below 0.5 clamp to red.
     */
    private fun dfaGradientColor(alpha1: Double): Int {
        val clamped = alpha1.coerceIn(0.5, 1.0)
        return when {
            clamped >= 0.75 -> {
                val fraction = ((1.0 - clamped) / 0.25).toFloat()
                blendArgb(colorDfaAerobic, colorDfaTransition, fraction)
            }
            else -> {
                val fraction = ((0.75 - clamped) / 0.25).toFloat()
                blendArgb(colorDfaTransition, colorDfaAnaerobic, fraction)
            }
        }
    }

    private fun blendArgb(color1: Int, color2: Int, fraction: Float): Int {
        val f = fraction.coerceIn(0f, 1f)
        val a = ((color1 ushr 24) + ((color2 ushr 24).toInt() - (color1 ushr 24).toInt()) * f).toInt()
        val r = (((color1 shr 16) and 0xFF) + (((color2 shr 16) and 0xFF) - ((color1 shr 16) and 0xFF)) * f).toInt()
        val g = (((color1 shr 8) and 0xFF) + (((color2 shr 8) and 0xFF) - ((color1 shr 8) and 0xFF)) * f).toInt()
        val b = ((color1 and 0xFF) + ((color2 and 0xFF) - (color1 and 0xFF)) * f).toInt()
        return android.graphics.Color.argb(a, r, g, b)
    }

    /**
     * Update DFA box subtitle showing the active sensor's short name.
     * Empty when no sensor selected — INVISIBLE (not GONE) to preserve layout alignment.
     */
    fun updateDfaSubtitle(shortName: String) {
        mainHandler.post {
            tvDfaSubtitle?.text = shortName
            tvDfaSubtitle?.visibility = if (shortName.isEmpty()) View.INVISIBLE else View.VISIBLE
            tvDfaSubtitle?.setTextColor(colorTextPrimary)
        }
    }

    /**
     * Update DFA sensor connection status (label color).
     *
     * @param connected Whether at least one RR-capable sensor is connected
     */
    fun updateDfaSensorStatus(connected: Boolean) {
        mainHandler.post {
            tvDfaLabel?.setTextColor(if (connected) colorTextLabel else colorTextLabelDim)
        }
    }

    /**
     * Raise or lower STREAM_MUSIC and show the system volume UI.
     * Used because the treadmill's physical volume keys do not always reach Chrome/YouTube.
     */
    private fun adjustMediaVolume(direction: Int) {
        val audioManager = service.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            direction,
            AudioManager.FLAG_SHOW_UI
        )
    }
}
