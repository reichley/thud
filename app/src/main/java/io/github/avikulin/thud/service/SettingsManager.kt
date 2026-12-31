package io.github.avikulin.thud.service

import android.app.Service
import android.content.SharedPreferences
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import android.text.InputFilter
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.EditText
import android.widget.Toast
import io.github.avikulin.thud.R
import io.github.avikulin.thud.data.db.TreadmillHudDatabase
import io.github.avikulin.thud.data.entity.SpeedCalibrationPoint
import io.github.avikulin.thud.ui.components.OneKnobSlider
import io.github.avikulin.thud.ui.components.OverlayDropdown
import io.github.avikulin.thud.ui.components.SpeedCalibrationChart
import io.github.avikulin.thud.ui.components.ZoneSlider
import io.github.avikulin.thud.util.InclineMapping
import io.github.avikulin.thud.util.PaceConverter
import io.github.avikulin.thud.util.SettingsNumberInput
import io.github.avikulin.thud.util.SpeedCalibrationManager
import io.github.avikulin.thud.util.VentilationZones
import io.github.avikulin.thud.util.UnitSystem
import io.github.avikulin.thud.util.Units
import io.github.avikulin.thud.util.UserProfileInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs

/**
 * Manages the settings dialog UI and preference persistence.
 */
class SettingsManager(
    private val service: Service,
    private val windowManager: WindowManager,
    private val prefs: SharedPreferences,
    private val state: ServiceStateHolder
) {
    companion object {
        private const val TAG = "SettingsManager"

        // SharedPreferences name — dynamic per profile.
        // Updated by ProfileManager on startup and profile switch.
        @Volatile
        @JvmStatic
        var PREFS_NAME = "TreadmillHUD"
            private set

        fun updatePrefsName(name: String) {
            PREFS_NAME = name
        }

        // SharedPreferences keys
        const val PREF_PACE_COEFFICIENT = "pace_coefficient"
        const val PREF_SPEED_CALIBRATION_B = "speed_calibration_b"
        const val PREF_SPEED_CALIBRATION_AUTO = "speed_calibration_auto"
        const val PREF_SPEED_CALIBRATION_RUN_WINDOW = "speed_calibration_run_window"
        const val PREF_SPEED_CALIBRATION_DEGREE = "speed_calibration_degree"
        const val PREF_SPEED_CALIBRATION_C0 = "speed_calibration_c0"
        const val PREF_SPEED_CALIBRATION_C1 = "speed_calibration_c1"
        const val PREF_SPEED_CALIBRATION_C2 = "speed_calibration_c2"
        const val PREF_SPEED_CALIBRATION_C3 = "speed_calibration_c3"
        const val PREF_SPEED_CALIBRATION_C4 = "speed_calibration_c4"
        const val PREF_SPEED_CALIBRATION_C5 = "speed_calibration_c5"
        const val PREF_CALIBRATION_INCLINE_MIN = "calibration_incline_min"
        const val PREF_CALIBRATION_INCLINE_MAX = "calibration_incline_max"
        const val PREF_FIT_USE_STRYD_SPEED = "fit_use_stryd_speed"
        const val PREF_FIT_INCLUDE_COURSE_GPS = "fit_include_course_gps"
        const val PREF_INCLINE_ADJUSTMENT = "incline_adjustment"
        /** Set once the old default adjustment of 1% has been migrated to 0. */
        const val PREF_INCLINE_TRUE_ZERO = "incline_adjustment_true_zero"
        const val PREF_INCLINE_POWER_COEFFICIENT = "incline_power_coefficient"
        const val PREF_CHART_VISIBLE = "chart_visible"
        const val PREF_WORKOUT_PANEL_VISIBLE = "workout_panel_visible"
        const val PREF_COURSE_SLOT_MODE = "course_slot_mode"
        const val PREF_COURSE_AUTO_INCLINE = "course_auto_incline"
        const val PREF_COURSE_GRADE_SCALE = "course_grade_scale"
        const val PREF_COURSE_SELECTED_ID = "course_selected_id"
        const val PREF_COURSE_TOPO_ENABLED = "course_topo_enabled"
        const val PREF_THRESHOLD_PACE_KPH = "threshold_pace_kph"
        const val PREF_DEFAULT_INCLINE = "default_incline"

        // Treadmill capability settings
        const val PREF_TREADMILL_MIN_SPEED_KPH = "treadmill_min_speed_kph"
        const val PREF_TREADMILL_MAX_SPEED_KPH = "treadmill_max_speed_kph"
        const val PREF_TREADMILL_MIN_INCLINE = "treadmill_min_incline"
        const val PREF_TREADMILL_MAX_INCLINE = "treadmill_max_incline"
        const val PREF_TREADMILL_INCLINE_STEP = "treadmill_incline_step"

        // User profile settings
        const val PREF_UNIT_SYSTEM = "unit_system"
        const val PREF_USER_WEIGHT_KG = "user_weight_kg"
        const val PREF_USER_AGE = "user_age"
        const val PREF_USER_IS_MALE = "user_is_male"
        const val PREF_USER_HR_REST = "user_hr_rest"
        const val PREF_USER_FTP_WATTS = "user_ftp_watts"

        // Foot pod settings
        const val PREF_FOOT_POD_METRIC = "foot_pod_metric"

        // Tymewear HUD tile: breath_rate, tidal_volume, minute_ventilation
        const val PREF_TYMEWEAR_METRIC = "tymewear_metric"

        // LTHR and zone percentage settings (zone start boundaries)
        const val PREF_USER_LTHR_BPM = "user_lthr_bpm"
        // Keys use legacy names for backward compatibility with saved user settings
        const val PREF_HR_ZONE2_START_PERCENT = "hr_zone1_max_percent"
        const val PREF_HR_ZONE3_START_PERCENT = "hr_zone2_max_percent"
        const val PREF_HR_ZONE4_START_PERCENT = "hr_zone3_max_percent"
        const val PREF_HR_ZONE5_START_PERCENT = "hr_zone4_max_percent"
        const val PREF_POWER_ZONE2_START_PERCENT = "power_zone1_max_percent"
        const val PREF_POWER_ZONE3_START_PERCENT = "power_zone2_max_percent"
        const val PREF_POWER_ZONE4_START_PERCENT = "power_zone3_max_percent"
        const val PREF_POWER_ZONE5_START_PERCENT = "power_zone4_max_percent"
        // Minute ventilation thresholds (vol/min). Per-profile, same prefs file as HR/Power.
        const val PREF_VE_ZONE_VT1 = "ve_zone_vt1"
        const val PREF_VE_ZONE_VT2 = "ve_zone_vt2"
        const val PREF_VE_ZONE_VO2_MAX = "ve_zone_vo2_max"

        // HR auto-adjust settings
        const val PREF_HR_TREND_WINDOW_SECONDS = "hr_trend_window_seconds"
        const val PREF_HR_TREND_THRESHOLD = "hr_trend_threshold"
        const val PREF_HR_SETTLING_TIME_SECONDS = "hr_settling_time_seconds"
        const val PREF_HR_OUT_OF_RANGE_HOLD_SECONDS = "hr_out_of_range_hold_seconds"
        const val PREF_HR_MIN_TIME_BETWEEN_ADJ_SECONDS = "hr_min_time_between_adj_seconds"
        const val PREF_HR_SPEED_ADJUSTMENT_KPH = "hr_speed_adjustment_kph"
        const val PREF_HR_SPEED_URGENT_ADJUSTMENT_KPH = "hr_speed_urgent_adjustment_kph"
        const val PREF_HR_INCLINE_ADJUSTMENT_PERCENT = "hr_incline_adjustment_percent"
        const val PREF_HR_INCLINE_URGENT_ADJUSTMENT_PERCENT = "hr_incline_urgent_adjustment_percent"
        const val PREF_HR_URGENT_ABOVE_THRESHOLD_BPM = "hr_urgent_above_threshold_bpm"
        const val PREF_HR_MAX_SPEED_ADJUSTMENT_KPH = "hr_max_speed_adjustment_kph"
        const val PREF_HR_MAX_INCLINE_ADJUSTMENT_PERCENT = "hr_max_incline_adjustment_percent"

        // Power auto-adjust settings
        const val PREF_POWER_TREND_WINDOW_SECONDS = "power_trend_window_seconds"
        const val PREF_POWER_TREND_THRESHOLD = "power_trend_threshold"
        const val PREF_POWER_SETTLING_TIME_SECONDS = "power_settling_time_seconds"
        const val PREF_POWER_MIN_TIME_BETWEEN_ADJ_SECONDS = "power_min_time_between_adj_seconds"
        const val PREF_POWER_SPEED_ADJUSTMENT_KPH = "power_speed_adjustment_kph"
        const val PREF_POWER_SPEED_URGENT_ADJUSTMENT_KPH = "power_speed_urgent_adjustment_kph"
        const val PREF_POWER_INCLINE_ADJUSTMENT_PERCENT = "power_incline_adjustment_percent"
        const val PREF_POWER_INCLINE_URGENT_ADJUSTMENT_PERCENT = "power_incline_urgent_adjustment_percent"
        const val PREF_POWER_URGENT_ABOVE_THRESHOLD_WATTS = "power_urgent_above_threshold_watts"
        const val PREF_POWER_MAX_SPEED_ADJUSTMENT_KPH = "power_max_speed_adjustment_kph"
        const val PREF_POWER_MAX_INCLINE_ADJUSTMENT_PERCENT = "power_max_incline_adjustment_percent"

        // FIT Export device identification
        const val PREF_FIT_MANUFACTURER = "fit_manufacturer"
        const val PREF_FIT_PRODUCT_ID = "fit_product_id"
        const val PREF_FIT_DEVICE_SERIAL = "fit_device_serial"
        const val PREF_FIT_SOFTWARE_VERSION = "fit_software_version"

        // Garmin Connect upload
        const val PREF_GARMIN_AUTO_UPLOAD = "garmin_auto_upload"

        // FTMS Server settings
        const val PREF_FTMS_BLE_READ_ENABLED = "ftms_ble_read_enabled"
        const val PREF_FTMS_BLE_CONTROL_ENABLED = "ftms_ble_control_enabled"
        const val PREF_FTMS_DIRCON_READ_ENABLED = "ftms_dircon_read_enabled"
        const val PREF_FTMS_DIRCON_CONTROL_ENABLED = "ftms_dircon_control_enabled"
        const val PREF_FTMS_BLE_DEVICE_NAME = "ftms_ble_device_name"
        const val PREF_FTMS_DIRCON_DEVICE_NAME = "ftms_dircon_device_name"

        // Chart settings
        const val PREF_CHART_ZOOM_TIMEFRAME_MINUTES = "chart_zoom_timeframe_minutes"
        const val PREF_HUD_SHOW_CONTROLLER_BUTTON = "hud_show_controller_button"
        const val PREF_HUD_SHOW_SCREENSHOT_BUTTON = "hud_show_screenshot_button"
        const val PREF_HUD_MINIMIZE_TIMEOUT_SECONDS = "hud_minimize_timeout_seconds"
        const val PREF_SENSOR_IDLE_TIMEOUT_MINUTES = "sensor_idle_timeout_minutes"

        // Remote control settings
        const val PREF_REMOTE_BINDINGS = "remote_bindings"

        // Multi-sensor HR: primary sensor MAC or sentinel
        const val PREF_PRIMARY_HR_MAC = "primary_hr_mac"
        const val HR_PRIMARY_AVERAGE = "AVERAGE"  // sentinel: compute mean of all connected sensors

        // DFA alpha1: primary sensor MAC for HUD display + Garmin upload
        const val PREF_DFA_SENSOR_MAC = "dfa_sensor_mac"

        // Calculated HR settings
        const val PREF_CALC_HR_ENABLED = "calc_hr_enabled"
        const val PREF_CALC_HR_EMA_ALPHA = "calc_hr_ema_alpha"
        const val DEFAULT_CALC_HR_EMA_ALPHA = 0.1
        const val PREF_CALC_HR_ARTIFACT_THRESHOLD = "calc_hr_artifact_threshold"
        const val DEFAULT_CALC_HR_ARTIFACT_THRESHOLD = 20.0
        const val PREF_CALC_HR_MEDIAN_WINDOW = "calc_hr_median_window"
        const val DEFAULT_CALC_HR_MEDIAN_WINDOW = 11

        // DFA alpha1 algorithm configuration
        const val PREF_DFA_WINDOW_DURATION_SEC = "dfa_window_duration_sec"
        const val PREF_DFA_ARTIFACT_THRESHOLD = "dfa_artifact_threshold"
        const val PREF_DFA_MEDIAN_WINDOW = "dfa_median_window"
        const val PREF_DFA_EMA_ALPHA = "dfa_ema_alpha"

        // Defaults
        const val DEFAULT_PACE_COEFFICIENT = 1.0
        const val DEFAULT_INCLINE_ADJUSTMENT = InclineMapping.DEFAULT_ADJUSTMENT
        const val DEFAULT_INCLINE_POWER_COEFFICIENT = 0.5
        const val DEFAULT_THRESHOLD_PACE_KPH = 10.0  // 6:00/km pace
        const val DEFAULT_INCLINE = 0.0

        // User profile defaults
        const val DEFAULT_USER_WEIGHT_KG = 70.0
        const val DEFAULT_USER_AGE = 35
        const val DEFAULT_USER_IS_MALE = true
        const val DEFAULT_USER_HR_REST = 60
        const val DEFAULT_USER_FTP_WATTS = 250 // Running FTP in watts

        // Chart defaults
        const val DEFAULT_CHART_ZOOM_TIMEFRAME_MINUTES = 3

        // Optional HUD buttons default off so they stay hidden until enabled.
        const val DEFAULT_HUD_SHOW_CONTROLLER_BUTTON = false
        const val DEFAULT_HUD_SHOW_SCREENSHOT_BUTTON = false
        const val DEFAULT_HUD_MINIMIZE_TIMEOUT_SECONDS = HudMinimizeTimeout.DEFAULT_SECONDS
        const val DEFAULT_SENSOR_IDLE_TIMEOUT_MINUTES = SensorConnectionPolicy.DEFAULT_IDLE_TIMEOUT_MINUTES

        // DFA alpha1 defaults (matching DfaAlpha1Calculator constructor defaults)
        const val DEFAULT_DFA_WINDOW_DURATION_SEC = 120
        const val DEFAULT_DFA_ARTIFACT_THRESHOLD = 20.0
        const val DEFAULT_DFA_MEDIAN_WINDOW = 11
        const val DEFAULT_DFA_EMA_ALPHA = 0.2

        // Foot pod defaults
        const val DEFAULT_FOOT_POD_METRIC = "cadence"  // cadence, power, gct, vo, stryd_pace
        const val DEFAULT_TYMEWEAR_METRIC = "breath_rate"

        // Treadmill capability defaults (typical home treadmill)
        const val DEFAULT_TREADMILL_MIN_SPEED_KPH = 2.0    // ~60:00/km
        const val DEFAULT_TREADMILL_MAX_SPEED_KPH = 20.0   // 3:00/km
        const val DEFAULT_TREADMILL_MIN_INCLINE = 0.0
        const val DEFAULT_TREADMILL_MAX_INCLINE = 15.0
        const val DEFAULT_TREADMILL_INCLINE_STEP = 0.5

        // LTHR and zone percentage defaults (zone start boundaries)
        const val DEFAULT_USER_LTHR_BPM = 170
        const val DEFAULT_HR_ZONE2_START_PERCENT = 80   // Zone 2 starts at 80% of LTHR
        const val DEFAULT_HR_ZONE3_START_PERCENT = 88
        const val DEFAULT_HR_ZONE4_START_PERCENT = 95
        const val DEFAULT_HR_ZONE5_START_PERCENT = 102
        const val DEFAULT_POWER_ZONE2_START_PERCENT = 55  // Zone 2 starts at 55% of FTP
        const val DEFAULT_POWER_ZONE3_START_PERCENT = 75
        const val DEFAULT_POWER_ZONE4_START_PERCENT = 90
        const val DEFAULT_POWER_ZONE5_START_PERCENT = 105

        // HR auto-adjust defaults (matching AdjustmentController.Config)
        const val DEFAULT_HR_TREND_WINDOW_SECONDS = 30
        const val DEFAULT_HR_TREND_THRESHOLD = 2.0
        const val DEFAULT_HR_SETTLING_TIME_SECONDS = 30
        const val DEFAULT_HR_OUT_OF_RANGE_HOLD_SECONDS = 10
        const val DEFAULT_HR_MIN_TIME_BETWEEN_ADJ_SECONDS = 10
        const val DEFAULT_HR_SPEED_ADJUSTMENT_KPH = 0.1
        const val DEFAULT_HR_SPEED_URGENT_ADJUSTMENT_KPH = 0.5
        const val DEFAULT_HR_INCLINE_ADJUSTMENT_PERCENT = 0.5
        const val DEFAULT_HR_INCLINE_URGENT_ADJUSTMENT_PERCENT = 2.0
        const val DEFAULT_HR_URGENT_ABOVE_THRESHOLD_BPM = 8
        const val DEFAULT_HR_MAX_SPEED_ADJUSTMENT_KPH = 3.0
        const val DEFAULT_HR_MAX_INCLINE_ADJUSTMENT_PERCENT = 5.0

        // Power auto-adjust defaults (faster response than HR)
        const val DEFAULT_POWER_TREND_WINDOW_SECONDS = 20
        const val DEFAULT_POWER_TREND_THRESHOLD = 10.0
        const val DEFAULT_POWER_SETTLING_TIME_SECONDS = 20
        const val DEFAULT_POWER_MIN_TIME_BETWEEN_ADJ_SECONDS = 5
        const val DEFAULT_POWER_SPEED_ADJUSTMENT_KPH = 0.1
        const val DEFAULT_POWER_SPEED_URGENT_ADJUSTMENT_KPH = 0.5
        const val DEFAULT_POWER_INCLINE_ADJUSTMENT_PERCENT = 0.5
        const val DEFAULT_POWER_INCLINE_URGENT_ADJUSTMENT_PERCENT = 2.0
        const val DEFAULT_POWER_URGENT_ABOVE_THRESHOLD_WATTS = 30
        const val DEFAULT_POWER_MAX_SPEED_ADJUSTMENT_KPH = 3.0
        const val DEFAULT_POWER_MAX_INCLINE_ADJUSTMENT_PERCENT = 5.0

        // FIT Export device identification defaults (Forerunner 970)
        const val DEFAULT_FIT_MANUFACTURER = 1              // Garmin
        const val DEFAULT_FIT_PRODUCT_ID = 4565             // Forerunner 970
        const val DEFAULT_FIT_DEVICE_SERIAL = 1234567890L
        const val DEFAULT_FIT_SOFTWARE_VERSION = 1552       // 15.52

        /**
         * Helper to read a value that may have been stored as Int (old) or Float (new).
         * Handles migration from Int to Float storage for zone percentages.
         */
        fun getFloatOrInt(prefs: android.content.SharedPreferences, key: String, default: Int): Double {
            return try {
                prefs.getFloat(key, default.toFloat()).toDouble()
            } catch (e: ClassCastException) {
                // Old value stored as Int, read and convert
                prefs.getInt(key, default).toDouble()
            }
        }
    }

    /**
     * Callback interface for settings events.
     */
    interface Listener {
        fun onSettingsSaved()
        fun onGarminLoginRequested()
        fun isGarminAuthenticated(): Boolean
        fun onProfileDeleteRequested(profileId: String)
        fun onHudOptionalButtonsPreview(showScreenshot: Boolean, showController: Boolean)
    }

    var listener: Listener? = null

    private var settingsDialogView: View? = null
    private var settingsInclinePowerSlider: OneKnobSlider? = null
    private var settingsHrZoneSlider: ZoneSlider? = null
    private var settingsPowerZoneSlider: ZoneSlider? = null
    private var settingsVeZoneSlider: ZoneSlider? = null

    // Tab content containers
    private var dynamicsContent: View? = null
    private var treadmillContent: View? = null
    private var zonesContent: View? = null
    private var autoAdjustContent: View? = null
    private var fitExportContent: View? = null
    private var ftmsContent: View? = null
    private var currentTabIndex = 0
    private val tabButtons = mutableListOf<Button>()

    // User tab — username field
    private var editUsername: EditText? = null
    private var deleteUserDialogView: View? = null

    // Treadmill tab — speed calibration UI
    private var checkAutoCalibrate: CheckBox? = null
    private var dropdownDegree: OverlayDropdown? = null
    private var fieldRunWindow: BoundNumberField? = null
    private var calibrationChart: SpeedCalibrationChart? = null
    private var sliderSlopeA: OneKnobSlider? = null
    private var sliderOffsetB: OneKnobSlider? = null
    private var fieldSlope: BoundNumberField? = null
    private var fieldOffset: BoundNumberField? = null
    private var tvCalibrationEquation: TextView? = null
    private var tvCalibrationOffsetLabel: TextView? = null
    private var cachedCalibrationPoints: List<SpeedCalibrationPoint> = emptyList()
    private var calibrationScope: CoroutineScope? = null
    private var dropdownInclineAdjustment: OverlayDropdown? = null
    private var inclineAdjustmentOptions: List<Double> = emptyList()
    private var degreeOptions: List<Int> = emptyList()
    private var syncingCalibrationInputs = false
    private var editWeight: EditText? = null
    private var editAge: EditText? = null
    private var editHrRest: EditText? = null
    private var editThresholdPace: EditText? = null
    private var weightSuffixView: TextView? = null
    private var paceSuffixView: TextView? = null
    /** Kilograms shown in the weight field, full precision so unit toggles do not drift. */
    private var draftWeightKg: Double = 0.0
    /** km/h shown in the LT-Pace field. Kept exact while the text shows M:SS. */
    private var draftPaceKph: Double = 0.0
    private var buttonMale: Button? = null
    private var buttonFemale: Button? = null
    private var selectedIsMale: Boolean = true
    private var buttonMetric: Button? = null
    private var buttonImperial: Button? = null
    private var draftUnitSystem: UnitSystem = UnitSystem.METRIC

    // Zones tab fields
    private var fieldLthr: BoundNumberField? = null
    private var fieldFtp: BoundNumberField? = null

    // HR auto-adjust fields
    private var fieldHrTrendWindow: BoundNumberField? = null
    private var dropdownHrTrendThreshold: OverlayDropdown? = null
    private var hrTrendThresholdOptions: List<Double> = emptyList()
    private var fieldHrSettlingTime: BoundNumberField? = null
    private var fieldHrOutOfRangeHold: BoundNumberField? = null
    private var fieldHrAdjCooldown: BoundNumberField? = null
    private var fieldHrSpeedAdj: BoundNumberField? = null
    private var fieldHrSpeedUrgentAdj: BoundNumberField? = null
    private var dropdownHrInclineAdj: OverlayDropdown? = null
    private var hrInclineAdjOptions: List<Double> = emptyList()
    private var fieldHrInclineUrgentAdj: BoundNumberField? = null
    private var fieldHrUrgentThreshold: BoundNumberField? = null
    private var fieldHrMaxSpeedAdj: BoundNumberField? = null
    private var fieldHrMaxInclineAdj: BoundNumberField? = null

    // Power auto-adjust fields
    private var fieldPowerTrendWindow: BoundNumberField? = null
    private var fieldPowerTrendThreshold: BoundNumberField? = null
    private var fieldPowerSettlingTime: BoundNumberField? = null
    private var fieldPowerAdjCooldown: BoundNumberField? = null
    private var fieldPowerSpeedAdj: BoundNumberField? = null
    private var fieldPowerSpeedUrgentAdj: BoundNumberField? = null
    private var dropdownPowerInclineAdj: OverlayDropdown? = null
    private var powerInclineAdjOptions: List<Double> = emptyList()
    private var fieldPowerInclineUrgentAdj: BoundNumberField? = null
    private var fieldPowerUrgentThreshold: BoundNumberField? = null
    private var fieldPowerMaxSpeedAdj: BoundNumberField? = null
    private var fieldPowerMaxInclineAdj: BoundNumberField? = null

    // FIT Export tab fields - Garmin Connect
    private var checkFitUseStrydSpeed: CheckBox? = null
    private var dropdownFitIncludeCourseGps: OverlayDropdown? = null
    private var checkGarminAutoUpload: CheckBox? = null
    private var btnGarminLogin: Button? = null

    // FIT Export tab fields
    private var editFitManufacturer: EditText? = null
    private var editFitProductId: EditText? = null
    private var editFitDeviceSerial: EditText? = null
    private var editFitSoftwareVersion: EditText? = null

    // Calculated HR fields
    private var checkCalcHrEnabled: CheckBox? = null
    private var fieldCalcHrEmaAlpha: BoundNumberField? = null
    private var fieldCalcHrArtifactThreshold: BoundNumberField? = null
    private var dropdownCalcHrMedianWindow: OverlayDropdown? = null
    private var calcHrMedianOptions: List<Int> = emptyList()
    private var dropdownSensorIdleTimeout: OverlayDropdown? = null

    // DFA Alpha1 tab fields
    private var dfaAlpha1Content: View? = null
    private var fieldDfaWindowDuration: BoundNumberField? = null
    private var fieldDfaArtifactThreshold: BoundNumberField? = null
    private var dropdownDfaMedianWindow: OverlayDropdown? = null
    private var dfaMedianOptions: List<Int> = emptyList()
    private var fieldDfaEmaAlpha: BoundNumberField? = null

    // Chart tab fields
    private var chartContent: View? = null
    private var fieldZoomTimeframe: BoundNumberField? = null
    private var checkHudShowControllerButton: CheckBox? = null
    private var checkHudShowScreenshotButton: CheckBox? = null
    private var editHudMinimizeTimeout: EditText? = null

    // FTMS tab fields
    private var checkFtmsBleRead: CheckBox? = null
    private var checkFtmsBleControl: CheckBox? = null
    private var checkFtmsDirConRead: CheckBox? = null
    private var checkFtmsDirConControl: CheckBox? = null
    private var editFtmsBleDeviceName: EditText? = null
    private var editFtmsDirConDeviceName: EditText? = null

    private val boundFields = mutableListOf<BoundNumberField>()
    private val overlayDropdowns = mutableListOf<OverlayDropdown>()

    val isDialogVisible: Boolean
        get() = settingsDialogView != null

    /**
     * Load settings from SharedPreferences into state holder.
     */
    fun loadSettings() {
        migrateInclineAdjustment()
        Units.current = UnitSystem.fromPref(prefs.getString(PREF_UNIT_SYSTEM, null))
        state.paceCoefficient = prefs.getFloat(PREF_PACE_COEFFICIENT, DEFAULT_PACE_COEFFICIENT.toFloat()).toDouble()
        state.speedCalibrationB = prefs.getFloat(PREF_SPEED_CALIBRATION_B, 0f).toDouble()
        state.speedCalibrationAuto = prefs.getBoolean(PREF_SPEED_CALIBRATION_AUTO, false)
        state.speedCalibrationRunWindow = prefs.getInt(PREF_SPEED_CALIBRATION_RUN_WINDOW, 30)
        state.speedCalibrationDegree = prefs.getInt(PREF_SPEED_CALIBRATION_DEGREE, 1)
        state.speedCalibrationC0 = prefs.getFloat(PREF_SPEED_CALIBRATION_C0, 0f).toDouble()
        state.speedCalibrationC1 = prefs.getFloat(PREF_SPEED_CALIBRATION_C1, 1f).toDouble()
        state.speedCalibrationC2 = prefs.getFloat(PREF_SPEED_CALIBRATION_C2, 0f).toDouble()
        state.speedCalibrationC3 = prefs.getFloat(PREF_SPEED_CALIBRATION_C3, 0f).toDouble()
        state.speedCalibrationC4 = prefs.getFloat(PREF_SPEED_CALIBRATION_C4, 0f).toDouble()
        state.speedCalibrationC5 = prefs.getFloat(PREF_SPEED_CALIBRATION_C5, 0f).toDouble()
        state.calibrationInclineMinPercent = prefs.getFloat(PREF_CALIBRATION_INCLINE_MIN, 0f).toDouble()
        state.calibrationInclineMaxPercent = prefs.getFloat(PREF_CALIBRATION_INCLINE_MAX, 0f).toDouble()
        state.fitUseStrydSpeed = prefs.getBoolean(PREF_FIT_USE_STRYD_SPEED, true)
        state.fitIncludeCourseGpsDefault = prefs.getBoolean(
            PREF_FIT_INCLUDE_COURSE_GPS,
            CourseGpsExportPolicy.DEFAULT_INCLUDE
        )
        state.inclineAdjustment = prefs.getFloat(
            PREF_INCLINE_ADJUSTMENT,
            DEFAULT_INCLINE_ADJUSTMENT.toFloat()
        ).toDouble()
        state.inclinePowerCoefficient = prefs.getFloat(PREF_INCLINE_POWER_COEFFICIENT, DEFAULT_INCLINE_POWER_COEFFICIENT.toFloat()).toDouble()
        state.thresholdPaceKph = prefs.getFloat(PREF_THRESHOLD_PACE_KPH, DEFAULT_THRESHOLD_PACE_KPH.toFloat()).toDouble()
        Log.d(TAG, "Loaded thresholdPaceKph=${state.thresholdPaceKph} from SharedPreferences")

        // User profile settings
        state.userWeightKg = prefs.getFloat(PREF_USER_WEIGHT_KG, DEFAULT_USER_WEIGHT_KG.toFloat()).toDouble()
        state.userAge = prefs.getInt(PREF_USER_AGE, DEFAULT_USER_AGE)
        state.userIsMale = prefs.getBoolean(PREF_USER_IS_MALE, DEFAULT_USER_IS_MALE)
        state.userHrRest = prefs.getInt(PREF_USER_HR_REST, DEFAULT_USER_HR_REST)

        // LTHR, FTP, and zone percentages
        state.userLthrBpm = prefs.getInt(PREF_USER_LTHR_BPM, DEFAULT_USER_LTHR_BPM)
        state.userFtpWatts = prefs.getInt(PREF_USER_FTP_WATTS, DEFAULT_USER_FTP_WATTS)
        // Zone percentages stored as Float for 1 decimal precision (integer BPM/watt snapping)
        // Migration: older versions stored as Int, so handle ClassCastException
        state.hrZone2StartPercent = getFloatOrInt(prefs, PREF_HR_ZONE2_START_PERCENT, DEFAULT_HR_ZONE2_START_PERCENT)
        state.hrZone3StartPercent = getFloatOrInt(prefs, PREF_HR_ZONE3_START_PERCENT, DEFAULT_HR_ZONE3_START_PERCENT)
        state.hrZone4StartPercent = getFloatOrInt(prefs, PREF_HR_ZONE4_START_PERCENT, DEFAULT_HR_ZONE4_START_PERCENT)
        state.hrZone5StartPercent = getFloatOrInt(prefs, PREF_HR_ZONE5_START_PERCENT, DEFAULT_HR_ZONE5_START_PERCENT)
        state.powerZone2StartPercent = getFloatOrInt(prefs, PREF_POWER_ZONE2_START_PERCENT, DEFAULT_POWER_ZONE2_START_PERCENT)
        state.powerZone3StartPercent = getFloatOrInt(prefs, PREF_POWER_ZONE3_START_PERCENT, DEFAULT_POWER_ZONE3_START_PERCENT)
        state.powerZone4StartPercent = getFloatOrInt(prefs, PREF_POWER_ZONE4_START_PERCENT, DEFAULT_POWER_ZONE4_START_PERCENT)
        state.powerZone5StartPercent = getFloatOrInt(prefs, PREF_POWER_ZONE5_START_PERCENT, DEFAULT_POWER_ZONE5_START_PERCENT)

        val veThresholds = VentilationZones.coerceThresholds(
            prefs.getFloat(PREF_VE_ZONE_VT1, VentilationZones.DEFAULT_VT1.toFloat()).toDouble(),
            prefs.getFloat(PREF_VE_ZONE_VT2, VentilationZones.DEFAULT_VT2.toFloat()).toDouble(),
            prefs.getFloat(PREF_VE_ZONE_VO2_MAX, VentilationZones.DEFAULT_VO2_MAX.toFloat()).toDouble()
        )
        state.veZoneVt1 = veThresholds.vt1
        state.veZoneVt2 = veThresholds.vt2
        state.veZoneVo2Max = veThresholds.vo2Max

        // Recompute cached absolute zone boundaries from updated percentages/thresholds
        state.invalidateHrZoneCaches()
        state.invalidatePowerZoneCaches()

        // HR auto-adjust settings
        state.hrTrendWindowSeconds = prefs.getInt(PREF_HR_TREND_WINDOW_SECONDS, DEFAULT_HR_TREND_WINDOW_SECONDS)
        state.hrTrendThreshold = prefs.getFloat(PREF_HR_TREND_THRESHOLD, DEFAULT_HR_TREND_THRESHOLD.toFloat()).toDouble()
        state.hrSettlingTimeSeconds = prefs.getInt(PREF_HR_SETTLING_TIME_SECONDS, DEFAULT_HR_SETTLING_TIME_SECONDS)
        state.hrOutOfRangeHoldSeconds = prefs.getInt(PREF_HR_OUT_OF_RANGE_HOLD_SECONDS, DEFAULT_HR_OUT_OF_RANGE_HOLD_SECONDS)
        state.hrMinTimeBetweenAdjSeconds = prefs.getInt(PREF_HR_MIN_TIME_BETWEEN_ADJ_SECONDS, DEFAULT_HR_MIN_TIME_BETWEEN_ADJ_SECONDS)
        state.hrSpeedAdjustmentKph = prefs.getFloat(PREF_HR_SPEED_ADJUSTMENT_KPH, DEFAULT_HR_SPEED_ADJUSTMENT_KPH.toFloat()).toDouble()
        state.hrSpeedUrgentAdjustmentKph = prefs.getFloat(PREF_HR_SPEED_URGENT_ADJUSTMENT_KPH, DEFAULT_HR_SPEED_URGENT_ADJUSTMENT_KPH.toFloat()).toDouble()
        state.hrInclineAdjustmentPercent = prefs.getFloat(PREF_HR_INCLINE_ADJUSTMENT_PERCENT, DEFAULT_HR_INCLINE_ADJUSTMENT_PERCENT.toFloat()).toDouble()
        state.hrInclineUrgentAdjustmentPercent = prefs.getFloat(PREF_HR_INCLINE_URGENT_ADJUSTMENT_PERCENT, DEFAULT_HR_INCLINE_URGENT_ADJUSTMENT_PERCENT.toFloat()).toDouble()
        state.hrUrgentAboveThresholdBpm = prefs.getInt(PREF_HR_URGENT_ABOVE_THRESHOLD_BPM, DEFAULT_HR_URGENT_ABOVE_THRESHOLD_BPM)
        state.hrMaxSpeedAdjustmentKph = prefs.getFloat(PREF_HR_MAX_SPEED_ADJUSTMENT_KPH, DEFAULT_HR_MAX_SPEED_ADJUSTMENT_KPH.toFloat()).toDouble()
        state.hrMaxInclineAdjustmentPercent = prefs.getFloat(PREF_HR_MAX_INCLINE_ADJUSTMENT_PERCENT, DEFAULT_HR_MAX_INCLINE_ADJUSTMENT_PERCENT.toFloat()).toDouble()

        // Power auto-adjust settings
        state.powerTrendWindowSeconds = prefs.getInt(PREF_POWER_TREND_WINDOW_SECONDS, DEFAULT_POWER_TREND_WINDOW_SECONDS)
        state.powerTrendThreshold = prefs.getFloat(PREF_POWER_TREND_THRESHOLD, DEFAULT_POWER_TREND_THRESHOLD.toFloat()).toDouble()
        state.powerSettlingTimeSeconds = prefs.getInt(PREF_POWER_SETTLING_TIME_SECONDS, DEFAULT_POWER_SETTLING_TIME_SECONDS)
        state.powerMinTimeBetweenAdjSeconds = prefs.getInt(PREF_POWER_MIN_TIME_BETWEEN_ADJ_SECONDS, DEFAULT_POWER_MIN_TIME_BETWEEN_ADJ_SECONDS)
        state.powerSpeedAdjustmentKph = prefs.getFloat(PREF_POWER_SPEED_ADJUSTMENT_KPH, DEFAULT_POWER_SPEED_ADJUSTMENT_KPH.toFloat()).toDouble()
        state.powerSpeedUrgentAdjustmentKph = prefs.getFloat(PREF_POWER_SPEED_URGENT_ADJUSTMENT_KPH, DEFAULT_POWER_SPEED_URGENT_ADJUSTMENT_KPH.toFloat()).toDouble()
        state.powerInclineAdjustmentPercent = prefs.getFloat(PREF_POWER_INCLINE_ADJUSTMENT_PERCENT, DEFAULT_POWER_INCLINE_ADJUSTMENT_PERCENT.toFloat()).toDouble()
        state.powerInclineUrgentAdjustmentPercent = prefs.getFloat(PREF_POWER_INCLINE_URGENT_ADJUSTMENT_PERCENT, DEFAULT_POWER_INCLINE_URGENT_ADJUSTMENT_PERCENT.toFloat()).toDouble()
        state.powerUrgentAboveThresholdWatts = prefs.getInt(PREF_POWER_URGENT_ABOVE_THRESHOLD_WATTS, DEFAULT_POWER_URGENT_ABOVE_THRESHOLD_WATTS)
        state.powerMaxSpeedAdjustmentKph = prefs.getFloat(PREF_POWER_MAX_SPEED_ADJUSTMENT_KPH, DEFAULT_POWER_MAX_SPEED_ADJUSTMENT_KPH.toFloat()).toDouble()
        state.powerMaxInclineAdjustmentPercent = prefs.getFloat(PREF_POWER_MAX_INCLINE_ADJUSTMENT_PERCENT, DEFAULT_POWER_MAX_INCLINE_ADJUSTMENT_PERCENT.toFloat()).toDouble()

        // FIT Export device identification
        state.fitManufacturer = prefs.getInt(PREF_FIT_MANUFACTURER, DEFAULT_FIT_MANUFACTURER)
        state.fitProductId = prefs.getInt(PREF_FIT_PRODUCT_ID, DEFAULT_FIT_PRODUCT_ID)
        state.fitDeviceSerial = prefs.getLong(PREF_FIT_DEVICE_SERIAL, DEFAULT_FIT_DEVICE_SERIAL)
        state.fitSoftwareVersion = prefs.getInt(PREF_FIT_SOFTWARE_VERSION, DEFAULT_FIT_SOFTWARE_VERSION)

        // Garmin Connect upload
        state.garminAutoUploadEnabled = prefs.getBoolean(PREF_GARMIN_AUTO_UPLOAD, false)

        // Chart settings
        state.chartZoomTimeframeMinutes = prefs.getInt(PREF_CHART_ZOOM_TIMEFRAME_MINUTES, DEFAULT_CHART_ZOOM_TIMEFRAME_MINUTES)

        // Optional HUD buttons (per-profile, hidden unless enabled)
        state.hudShowControllerButton = prefs.getBoolean(
            PREF_HUD_SHOW_CONTROLLER_BUTTON,
            DEFAULT_HUD_SHOW_CONTROLLER_BUTTON
        )
        state.hudShowScreenshotButton = prefs.getBoolean(
            PREF_HUD_SHOW_SCREENSHOT_BUTTON,
            DEFAULT_HUD_SHOW_SCREENSHOT_BUTTON
        )
        state.hudMinimizeTimeoutSeconds = HudMinimizeTimeout.clamp(
            prefs.getInt(PREF_HUD_MINIMIZE_TIMEOUT_SECONDS, DEFAULT_HUD_MINIMIZE_TIMEOUT_SECONDS)
        )
        state.sensorIdleTimeoutMinutes = SensorConnectionPolicy.clampTimeoutMinutes(
            prefs.getInt(PREF_SENSOR_IDLE_TIMEOUT_MINUTES, DEFAULT_SENSOR_IDLE_TIMEOUT_MINUTES)
        )

        // FTMS Server settings (all disabled by default)
        state.ftmsBleReadEnabled = prefs.getBoolean(PREF_FTMS_BLE_READ_ENABLED, false)
        state.ftmsBleControlEnabled = prefs.getBoolean(PREF_FTMS_BLE_CONTROL_ENABLED, false)
        state.ftmsDirConReadEnabled = prefs.getBoolean(PREF_FTMS_DIRCON_READ_ENABLED, false)
        state.ftmsDirConControlEnabled = prefs.getBoolean(PREF_FTMS_DIRCON_CONTROL_ENABLED, false)
        state.ftmsBleDeviceName = prefs.getString(PREF_FTMS_BLE_DEVICE_NAME, "") ?: ""
        state.ftmsDirConDeviceName = prefs.getString(PREF_FTMS_DIRCON_DEVICE_NAME, "") ?: ""

        // Multi-sensor HR primary selection
        state.savedPrimaryHrMac = prefs.getString(PREF_PRIMARY_HR_MAC, HR_PRIMARY_AVERAGE) ?: HR_PRIMARY_AVERAGE

        // DFA alpha1 sensor selection
        state.savedDfaSensorMac = prefs.getString(PREF_DFA_SENSOR_MAC, "") ?: ""

        // Calculated HR settings
        state.calcHrEnabled = prefs.getBoolean(PREF_CALC_HR_ENABLED, false)
        state.calcHrEmaAlpha = prefs.getFloat(PREF_CALC_HR_EMA_ALPHA, DEFAULT_CALC_HR_EMA_ALPHA.toFloat()).toDouble()
        state.calcHrArtifactThreshold = prefs.getFloat(PREF_CALC_HR_ARTIFACT_THRESHOLD, DEFAULT_CALC_HR_ARTIFACT_THRESHOLD.toFloat()).toDouble()
        state.calcHrMedianWindow = prefs.getInt(PREF_CALC_HR_MEDIAN_WINDOW, DEFAULT_CALC_HR_MEDIAN_WINDOW)

        // DFA alpha1 algorithm configuration
        state.dfaWindowDurationSec = prefs.getInt(PREF_DFA_WINDOW_DURATION_SEC, DEFAULT_DFA_WINDOW_DURATION_SEC)
        state.dfaArtifactThreshold = prefs.getFloat(PREF_DFA_ARTIFACT_THRESHOLD, DEFAULT_DFA_ARTIFACT_THRESHOLD.toFloat()).toDouble()
        state.dfaMedianWindow = prefs.getInt(PREF_DFA_MEDIAN_WINDOW, DEFAULT_DFA_MEDIAN_WINDOW)
        state.dfaEmaAlpha = prefs.getFloat(PREF_DFA_EMA_ALPHA, DEFAULT_DFA_EMA_ALPHA.toFloat()).toDouble()

        Log.d(TAG, "Settings loaded: LTHR=${state.userLthrBpm}, FTP=${state.userFtpWatts}")
    }

    /**
     * Persist the user's primary HR sensor choice (MAC or HR_PRIMARY_AVERAGE sentinel).
     */
    fun savePrimaryHrMac(value: String) {
        prefs.edit { putString(PREF_PRIMARY_HR_MAC, value) }
        state.savedPrimaryHrMac = value
    }

    /**
     * Persist the user's DFA alpha1 sensor choice (MAC).
     */
    fun saveDfaSensorMac(value: String) {
        prefs.edit { putString(PREF_DFA_SENSOR_MAC, value) }
        state.savedDfaSensorMac = value
    }

    /**
     * Get threshold pace from preferences (for workout editor).
     */
    fun getThresholdPaceKph(): Double =
        prefs.getFloat(PREF_THRESHOLD_PACE_KPH, DEFAULT_THRESHOLD_PACE_KPH.toFloat()).toDouble()

    /**
     * Set threshold pace in preferences.
     */
    fun setThresholdPaceKph(kph: Double) {
        prefs.edit { putFloat(PREF_THRESHOLD_PACE_KPH, kph.toFloat()) }
        state.thresholdPaceKph = kph
    }

    // ==================== Treadmill Capabilities ====================
    // These values are populated by TelemetryManager when it connects to GlassOS

    /** Minimum speed the treadmill supports (kph) */
    fun getTreadmillMinSpeedKph(): Double =
        prefs.getFloat(PREF_TREADMILL_MIN_SPEED_KPH, DEFAULT_TREADMILL_MIN_SPEED_KPH.toFloat()).toDouble()

    /** Maximum speed the treadmill supports (kph) */
    fun getTreadmillMaxSpeedKph(): Double =
        prefs.getFloat(PREF_TREADMILL_MAX_SPEED_KPH, DEFAULT_TREADMILL_MAX_SPEED_KPH.toFloat()).toDouble()

    /** Minimum incline the treadmill supports (%) */
    fun getTreadmillMinIncline(): Double =
        prefs.getFloat(PREF_TREADMILL_MIN_INCLINE, DEFAULT_TREADMILL_MIN_INCLINE.toFloat()).toDouble()

    /** Maximum incline the treadmill supports (%) */
    fun getTreadmillMaxIncline(): Double =
        prefs.getFloat(PREF_TREADMILL_MAX_INCLINE, DEFAULT_TREADMILL_MAX_INCLINE.toFloat()).toDouble()

    /** Incline adjustment step size (%) - treadmill only supports multiples of this */
    fun getTreadmillInclineStep(): Double =
        prefs.getFloat(PREF_TREADMILL_INCLINE_STEP, DEFAULT_TREADMILL_INCLINE_STEP.toFloat()).toDouble()

    /** Save treadmill capabilities from GlassOS (called by TelemetryManager) */
    fun saveTreadmillCapabilities(minSpeedKph: Double, maxSpeedKph: Double,
                                   minIncline: Double, maxIncline: Double) {
        prefs.edit {
            putFloat(PREF_TREADMILL_MIN_SPEED_KPH, minSpeedKph.toFloat())
            putFloat(PREF_TREADMILL_MAX_SPEED_KPH, maxSpeedKph.toFloat())
            putFloat(PREF_TREADMILL_MIN_INCLINE, minIncline.toFloat())
            putFloat(PREF_TREADMILL_MAX_INCLINE, maxIncline.toFloat())
        }
    }

    /**
     * Existing installs stored the old default of 1% (1% belt = flat outdoor).
     * That value becomes 0 so a flat console reads as 0%. A different stored
     * value is a user choice and is kept. Runs once per profile.
     */
    private fun migrateInclineAdjustment() {
        if (prefs.getBoolean(PREF_INCLINE_TRUE_ZERO, false)) return
        val value = if (prefs.contains(PREF_INCLINE_ADJUSTMENT)) {
            InclineMapping.migrateStoredAdjustment(
                prefs.getFloat(PREF_INCLINE_ADJUSTMENT, 0f).toDouble()
            )
        } else {
            InclineMapping.DEFAULT_ADJUSTMENT
        }
        prefs.edit {
            putFloat(PREF_INCLINE_ADJUSTMENT, value.toFloat())
            putBoolean(PREF_INCLINE_TRUE_ZERO, true)
        }
        Log.d(TAG, "Incline adjustment migrated to $value%")
    }

    /**
     * Show the settings dialog. If already visible, closes it.
     */
    fun showDialog() {
        // If dialog already open, close it
        if (settingsDialogView != null) {
            removeDialog()
            return
        }

        draftUnitSystem = Units.current
        boundFields.clear()
        overlayDropdowns.clear()

        val resources = service.resources

        // Get dimensions from resources
        val dialogPaddingH = resources.getDimensionPixelSize(R.dimen.dialog_padding_horizontal)
        val dialogPaddingV = resources.getDimensionPixelSize(R.dimen.dialog_padding_vertical)
        val buttonsTopMargin = resources.getDimensionPixelSize(R.dimen.dialog_buttons_top_margin)
        val dialogWidthFraction = resources.getFloat(R.dimen.dialog_width_fraction)
        val tabHeight = resources.getDimensionPixelSize(R.dimen.settings_tab_height)
        val tabMargin = resources.getDimensionPixelSize(R.dimen.settings_tab_margin)
        val contentHeight = resources.getDimensionPixelSize(R.dimen.settings_content_height)

        // Create main container
        val container = LinearLayout(service)
        container.orientation = LinearLayout.VERTICAL
        container.setBackgroundColor(ContextCompat.getColor(service, R.color.popup_background))
        container.setPadding(dialogPaddingH, dialogPaddingV, dialogPaddingH, dialogPaddingV)

        // ===== Tab Row =====
        val tabRow = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        tabButtons.clear()
        val tabNames = listOf(
            service.getString(R.string.settings_tab_user),
            service.getString(R.string.settings_tab_treadmill),
            service.getString(R.string.settings_tab_zones),
            service.getString(R.string.settings_tab_auto_adjust),
            service.getString(R.string.settings_tab_fit_export),
            service.getString(R.string.settings_tab_ftms),
            service.getString(R.string.settings_tab_dfa_alpha1),
            service.getString(R.string.settings_tab_chart)
        )

        tabNames.forEachIndexed { index, name ->
            val tabBtn = Button(service).apply {
                text = name
                setTextColor(ContextCompat.getColor(service, R.color.text_primary))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    tabHeight
                ).apply {
                    setMargins(tabMargin, 0, tabMargin, 0)
                }
                setOnClickListener { selectTab(index) }
            }
            tabButtons.add(tabBtn)
            tabRow.addView(tabBtn)
        }
        container.addView(tabRow)

        // ===== Content Area =====
        val contentContainer = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                contentHeight
            ).apply {
                topMargin = buttonsTopMargin / 2
            }
        }

        // Create tab contents
        dynamicsContent = createDynamicsContent()
        treadmillContent = createTreadmillContent()
        zonesContent = createZonesContent()
        autoAdjustContent = createAutoAdjustContent()
        fitExportContent = createFitExportContent()
        ftmsContent = createFtmsContent()
        dfaAlpha1Content = createDfaAlpha1Content()
        chartContent = createChartContent()

        contentContainer.addView(dynamicsContent)
        contentContainer.addView(treadmillContent)
        contentContainer.addView(zonesContent)
        contentContainer.addView(autoAdjustContent)
        contentContainer.addView(fitExportContent)
        contentContainer.addView(ftmsContent)
        contentContainer.addView(dfaAlpha1Content)
        contentContainer.addView(chartContent)

        container.addView(contentContainer)

        // ===== Buttons Row =====
        val buttonsRow = LinearLayout(service)
        buttonsRow.orientation = LinearLayout.HORIZONTAL
        buttonsRow.gravity = Gravity.END
        buttonsRow.setPadding(0, buttonsTopMargin, 0, 0)

        // Cancel button
        val cancelBtn = OverlayHelper.createStyledButton(service, service.getString(R.string.btn_cancel)) {
            Log.d(TAG, "Cancel clicked")
            removeDialog()
        }
        buttonsRow.addView(cancelBtn)

        // Save button
        val saveBtn = OverlayHelper.createStyledButton(service, service.getString(R.string.btn_save)) {
            Log.d(TAG, "Save clicked")
            if (saveSettings()) {
                removeDialog()
            }
        }
        buttonsRow.addView(saveBtn)

        container.addView(buttonsRow)

        settingsDialogView = container

        val dialogWidth = OverlayHelper.calculateWidth(state.screenWidth, dialogWidthFraction)
        // Focusable overlay so EditText can take input. No FLAG_ALT_FOCUSABLE_IM:
        // that flag tells the window manager this window does not use the IME, and
        // LatinIME on the NordicTrack console then stays hidden. ADJUST_PAN keeps
        // the tapped field above the keyboard. STATE_HIDDEN waits for a tap.
        val dialogParams = OverlayHelper.createOverlayParams(dialogWidth, focusable = true).apply {
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
        }
        windowManager.addView(container, dialogParams)

        // Select first tab
        selectTab(0)
    }

    /**
     * Select a tab by index.
     */
    private fun selectTab(index: Int) {
        if (index != currentTabIndex) {
            settingsDialogView?.let { OverlayHelper.hideSoftKeyboard(it) }
            dismissOverlayDropdowns()
        }
        currentTabIndex = index

        // Update tab button appearances
        tabButtons.forEachIndexed { i, btn ->
            val isSelected = i == index
            btn.setBackgroundColor(
                ContextCompat.getColor(service,
                    if (isSelected) R.color.spinner_button_pressed else R.color.spinner_value_background
                )
            )
        }

        // Show/hide content
        dynamicsContent?.visibility = if (index == 0) View.VISIBLE else View.GONE
        treadmillContent?.visibility = if (index == 1) View.VISIBLE else View.GONE
        zonesContent?.visibility = if (index == 2) View.VISIBLE else View.GONE
        autoAdjustContent?.visibility = if (index == 3) View.VISIBLE else View.GONE
        fitExportContent?.visibility = if (index == 4) View.VISIBLE else View.GONE
        ftmsContent?.visibility = if (index == 5) View.VISIBLE else View.GONE
        dfaAlpha1Content?.visibility = if (index == 6) View.VISIBLE else View.GONE
        chartContent?.visibility = if (index == 7) View.VISIBLE else View.GONE
    }

    /**
     * Rebuild the User tab content in-place (e.g., after PIN set/remove changes button state).
     */
    private fun refreshUserTab() {
        val parent = dynamicsContent?.parent as? android.view.ViewGroup ?: return
        val index = parent.indexOfChild(dynamicsContent)
        parent.removeView(dynamicsContent)
        dynamicsContent = createDynamicsContent()
        parent.addView(dynamicsContent, index)
        selectTab(currentTabIndex)
    }

    /**
     * Create the User tab content.
     * Layout: username + PIN/Delete buttons at top, Personal section (weight/age/sex/HR rest/LT-pace).
     */
    private fun createDynamicsContent(): View {
        val textColor = ContextCompat.getColor(service, R.color.text_primary)
        val secondaryColor = ContextCompat.getColor(service, R.color.text_secondary)
        val inputPadding = service.resources.getDimensionPixelSize(R.dimen.dialog_input_padding)
        val rowSpacing = service.resources.getDimensionPixelSize(R.dimen.settings_row_spacing)
        val labelWidth = service.resources.getDimensionPixelSize(R.dimen.settings_label_width)
        val sectionHeaderPadTop = service.resources.getDimensionPixelSize(R.dimen.settings_section_header_padding_top)
        val sectionHeaderSize = service.resources.getDimension(R.dimen.settings_section_header_size)
        val usernameInputWidth = service.resources.getDimensionPixelSize(R.dimen.settings_username_input_width)
        val sectionHeaderColor = ContextCompat.getColor(service, R.color.settings_section_header)

        val activeProfile = ProfileManager.getActiveProfile(service)
        val isGuest = activeProfile.id == ProfileManager.GUEST_PROFILE_ID
        draftWeightKg = state.userWeightKg
        draftPaceKph = state.thresholdPaceKph

        // Helper to create a single row with label and control
        fun createSettingsRow(labelText: String, control: View): LinearLayout {
            return LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing
                }

                val label = TextView(service).apply {
                    text = labelText
                    setTextColor(textColor)
                    layoutParams = LinearLayout.LayoutParams(labelWidth, LinearLayout.LayoutParams.WRAP_CONTENT)
                }
                addView(label)
                addView(control)
            }
        }

        fun createSectionHeader(text: String): TextView {
            return TextView(service).apply {
                this.text = text
                setTextColor(sectionHeaderColor)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, sectionHeaderSize)
                setPadding(0, sectionHeaderPadTop, 0, rowSpacing)
            }
        }

        return LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE

            // ===== Username + PIN/Delete buttons =====
            val topRow = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }

            // Username label
            topRow.addView(TextView(service).apply {
                text = service.getString(R.string.settings_username_label)
                setTextColor(textColor)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = rowSpacing }
            })

            // Username EditText
            editUsername = EditText(service).apply {
                setText(activeProfile.name)
                setTextColor(textColor)
                setBackgroundColor(ContextCompat.getColor(service, R.color.editor_input_background))
                setPadding(inputPadding, inputPadding, inputPadding, inputPadding)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                maxLines = 1
                isSingleLine = true
                imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                setOnEditorActionListener { view, actionId, _ ->
                    if (actionId == EditorInfo.IME_ACTION_DONE) {
                        OverlayHelper.hideSoftKeyboard(view)
                        view.clearFocus()
                        true
                    } else false
                }
                layoutParams = LinearLayout.LayoutParams(usernameInputWidth, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = rowSpacing
                }
                isEnabled = !isGuest
                if (isGuest) setTextColor(secondaryColor)
            }
            editUsername?.let { OverlayHelper.attachSoftKeyboard(it) }
            topRow.addView(editUsername)

            // PIN buttons (not for Guest).
            // This is the only PIN store: ProfileManager.setPin writes the hash that
            // the fresh-start profile gate checks. Do not add a second PIN.
            if (!isGuest) {
                val hasPin = ProfileManager.hasPin(service, activeProfile.id)
                if (hasPin) {
                    // Change Pin button
                    topRow.addView(OverlayHelper.createStyledButton(service, service.getString(R.string.btn_change_pin)) {
                        showChangePinFlow(activeProfile)
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = rowSpacing / 2 }
                    })
                    // Remove Pin button
                    topRow.addView(OverlayHelper.createStyledButton(service, service.getString(R.string.btn_remove_pin)) {
                        showRemovePinFlow(activeProfile)
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = rowSpacing / 2 }
                    })
                } else {
                    // Set Pin button
                    topRow.addView(OverlayHelper.createStyledButton(service, service.getString(R.string.btn_set_pin)) {
                        showSetPinFlow(activeProfile)
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = rowSpacing / 2 }
                    })
                }
                // Spacer to push Delete button to the right
                topRow.addView(View(service).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
                })
                // Delete User button
                topRow.addView(OverlayHelper.createStyledButton(service, service.getString(R.string.btn_delete_user), R.color.delete_button_bg) {
                    showDeleteUserDialog(activeProfile)
                })
            }

            addView(topRow)

            // ===== Section: Personal =====
            addView(createSectionHeader(service.getString(R.string.settings_section_personal)))

            val unitButtonRow = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            buttonMetric = OverlayHelper.createStyledButton(
                service,
                service.getString(R.string.settings_units_metric)
            ) {
                selectUnitSystem(UnitSystem.METRIC)
            }
            unitButtonRow.addView(buttonMetric)
            buttonImperial = OverlayHelper.createStyledButton(
                service,
                service.getString(R.string.settings_units_imperial)
            ) {
                selectUnitSystem(UnitSystem.IMPERIAL)
            }
            unitButtonRow.addView(buttonImperial)
            addView(createSettingsRow(service.getString(R.string.settings_units_label), unitButtonRow))
            updateUnitButtons()

            // Two-column layout for personal fields
            val columnsContainer = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }

            // Left column: Weight, Age, Sex
            val leftColumn = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val weightInput = createProfileInput(
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL,
                imeAction = EditorInfo.IME_ACTION_NEXT,
                suffixText = weightSuffix()
            ) { field ->
                draftWeightKg = UserProfileInput.parseWeightKg(
                    field.text.toString(), draftUnitSystem, draftWeightKg
                )
                setFieldText(field, UserProfileInput.formatWeight(draftWeightKg, draftUnitSystem))
            }
            setFieldText(weightInput.edit, UserProfileInput.formatWeight(draftWeightKg, draftUnitSystem))
            editWeight = weightInput.edit
            weightSuffixView = weightInput.suffix
            leftColumn.addView(createSettingsRow(
                service.getString(R.string.settings_user_weight_label),
                weightInput.view
            ))

            val ageInput = createProfileInput(
                inputType = InputType.TYPE_CLASS_NUMBER,
                imeAction = EditorInfo.IME_ACTION_NEXT,
                suffixText = null
            ) { field ->
                setFieldText(
                    field,
                    UserProfileInput.formatAge(
                        UserProfileInput.parseAge(field.text.toString(), state.userAge)
                    )
                )
            }
            setFieldText(ageInput.edit, UserProfileInput.formatAge(state.userAge))
            editAge = ageInput.edit
            leftColumn.addView(createSettingsRow(
                service.getString(R.string.settings_user_age_label),
                ageInput.view
            ))

            val sexButtonContainer = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL }
            buttonMale = OverlayHelper.createStyledButton(service, service.getString(R.string.settings_sex_male)) {
                updateSexSelection(true)
            }
            sexButtonContainer.addView(buttonMale)
            buttonFemale = OverlayHelper.createStyledButton(service, service.getString(R.string.settings_sex_female)) {
                updateSexSelection(false)
            }
            sexButtonContainer.addView(buttonFemale)
            leftColumn.addView(createSettingsRow(service.getString(R.string.settings_user_sex_label), sexButtonContainer))

            columnsContainer.addView(leftColumn)

            // Right column: HR Rest, Threshold Pace
            val rightColumn = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val hrRestInput = createProfileInput(
                inputType = InputType.TYPE_CLASS_NUMBER,
                imeAction = EditorInfo.IME_ACTION_NEXT,
                suffixText = service.getString(R.string.unit_bpm)
            ) { field ->
                setFieldText(
                    field,
                    UserProfileInput.formatHeartRate(
                        UserProfileInput.parseHeartRate(field.text.toString(), state.userHrRest)
                    )
                )
            }
            setFieldText(hrRestInput.edit, UserProfileInput.formatHeartRate(state.userHrRest))
            editHrRest = hrRestInput.edit
            rightColumn.addView(createSettingsRow(
                service.getString(R.string.settings_user_hr_rest_label),
                hrRestInput.view
            ))

            val paceInput = createProfileInput(
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
                imeAction = EditorInfo.IME_ACTION_DONE,
                suffixText = Units.paceSuffix(draftUnitSystem)
            ) { field ->
                draftPaceKph = UserProfileInput.parsePaceKph(
                    field.text.toString(), draftUnitSystem, draftPaceKph
                )
                setFieldText(field, UserProfileInput.formatPace(draftPaceKph, draftUnitSystem))
            }
            setFieldText(paceInput.edit, UserProfileInput.formatPace(draftPaceKph, draftUnitSystem))
            editThresholdPace = paceInput.edit
            paceSuffixView = paceInput.suffix
            rightColumn.addView(createSettingsRow(
                service.getString(R.string.settings_threshold_pace_label),
                paceInput.view
            ))

            wireProfileIme(editWeight, editAge)
            wireProfileIme(editAge, editHrRest)
            wireProfileIme(editHrRest, editThresholdPace)
            wireProfileIme(editThresholdPace, null)

            columnsContainer.addView(rightColumn)
            addView(columnsContainer)

            // Incline power coefficient (personal: how much incline affects user's power)
            addView(TextView(service).apply {
                text = service.getString(R.string.settings_incline_power_coefficient_label)
                setTextColor(textColor)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = rowSpacing }
            })
            settingsInclinePowerSlider = OneKnobSlider(service).apply {
                minValue = 0.0; maxValue = 1.0
                setValue(state.inclinePowerCoefficient)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = inputPadding }
            }
            addView(settingsInclinePowerSlider)

            // Set initial sex selection
            updateSexSelection(state.userIsMale)
        }
    }

    /**
     * Body Weight, Age, Resting HR, and LT-Pace. The box is 25% larger than the
     * drag spinner it replaced. A unit suffix, when present, is drawn inside
     * the box and is not part of the editable text.
     */
    private fun createProfileInput(
        inputType: Int,
        imeAction: Int,
        suffixText: String?,
        onCommit: (EditText) -> Unit
    ): ProfileInput {
        val resources = service.resources
        val textColor = ContextCompat.getColor(service, R.color.text_primary)
        val textSize = resources.getDimension(R.dimen.settings_profile_input_text_size)
        val pad = resources.getDimensionPixelSize(R.dimen.dialog_input_padding)
        val width = resources.getDimensionPixelSize(R.dimen.settings_profile_input_width)
        val height = resources.getDimensionPixelSize(R.dimen.settings_profile_input_height)

        val edit = EditText(service).apply {
            this.inputType = inputType
            imeOptions = imeAction or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize)
            background = null
            includeFontPadding = false
            setPadding(pad, 0, if (suffixText == null) pad else 0, 0)
            gravity = if (suffixText == null) {
                Gravity.CENTER
            } else {
                Gravity.CENTER_VERTICAL or Gravity.END
            }
            maxLines = 1
            isSingleLine = true
            minEms = 0
            minimumWidth = 0
            minimumHeight = 0
            filters = arrayOf(InputFilter.LengthFilter(16))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        }

        var suffixView: TextView? = null
        val box = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ContextCompat.getDrawable(service, R.drawable.settings_profile_input_bg)
            layoutParams = LinearLayout.LayoutParams(width, height)
            addView(edit)
            if (suffixText != null) {
                val suffix = TextView(service).apply {
                    text = suffixText
                    setTextColor(textColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize)
                    includeFontPadding = false
                    setPadding(0, 0, pad, 0)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }
                suffixView = suffix
                addView(suffix)
            }
        }

        OverlayHelper.attachSoftKeyboard(edit) { hasFocus ->
            if (!hasFocus) onCommit(edit)
        }
        return ProfileInput(box, edit, suffixView)
    }

    private fun wireProfileIme(edit: EditText?, next: EditText?) {
        edit?.setOnEditorActionListener { view, actionId, _ ->
            when (actionId) {
                EditorInfo.IME_ACTION_NEXT -> {
                    if (next != null) next.requestFocus() else view.clearFocus()
                    true
                }
                EditorInfo.IME_ACTION_DONE -> {
                    view.clearFocus()
                    true
                }
                else -> false
            }
        }
    }

    private fun setFieldText(edit: EditText, text: String) {
        if (edit.text.toString() == text) return
        edit.setText(text)
        if (edit.hasFocus()) {
            edit.setSelection(edit.text.length)
        }
    }

    private class ProfileInput(
        val view: LinearLayout,
        val edit: EditText,
        val suffix: TextView?
    )

    private class BoundNumberField(
        val tabIndex: Int,
        val container: LinearLayout,
        val edit: EditText,
        val errorView: TextView,
        val suffixView: TextView?,
        var canonical: Double,
        val format: (Double) -> String,
        val parse: (text: String, formattedCurrent: String, current: Double) -> SettingsNumberInput.Result,
        val rangeText: () -> Pair<String, String>,
        val onAccepted: ((Double) -> Unit)? = null
    ) {
        var enabled: Boolean = true
    }

    private fun createBoundNumberInput(
        tabIndex: Int,
        canonical: Double,
        suffixText: String?,
        signed: Boolean,
        decimal: Boolean,
        compact: Boolean,
        format: (Double) -> String,
        parse: (String, String, Double) -> SettingsNumberInput.Result,
        rangeText: () -> Pair<String, String>,
        imeAction: Int = EditorInfo.IME_ACTION_DONE,
        onAccepted: ((Double) -> Unit)? = null
    ): BoundNumberField {
        val resources = service.resources
        val textColor = ContextCompat.getColor(service, R.color.text_primary)
        val textSize = resources.getDimension(
            if (compact) R.dimen.settings_compact_input_text_size
            else R.dimen.settings_profile_input_text_size
        )
        val pad = resources.getDimensionPixelSize(R.dimen.dialog_input_padding)
        val width = resources.getDimensionPixelSize(
            if (compact) R.dimen.settings_compact_input_width
            else R.dimen.settings_profile_input_width
        )
        val height = resources.getDimensionPixelSize(
            if (compact) R.dimen.settings_compact_input_height
            else R.dimen.settings_profile_input_height
        )

        var inputType = InputType.TYPE_CLASS_NUMBER
        if (decimal) inputType = inputType or InputType.TYPE_NUMBER_FLAG_DECIMAL
        if (signed) inputType = inputType or InputType.TYPE_NUMBER_FLAG_SIGNED

        val edit = EditText(service).apply {
            this.inputType = inputType
            imeOptions = imeAction or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize)
            background = null
            includeFontPadding = false
            setPadding(pad, 0, if (suffixText == null) pad else 0, 0)
            gravity = if (suffixText == null) Gravity.CENTER else Gravity.CENTER_VERTICAL or Gravity.END
            maxLines = 1
            isSingleLine = true
            minEms = 0
            minimumWidth = 0
            minimumHeight = 0
            filters = arrayOf(InputFilter.LengthFilter(16))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        }

        var suffixView: TextView? = null
        val box = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ContextCompat.getDrawable(service, R.drawable.settings_profile_input_bg)
            layoutParams = LinearLayout.LayoutParams(width, height)
            addView(edit)
            if (suffixText != null) {
                val suffix = TextView(service).apply {
                    text = suffixText
                    setTextColor(textColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize)
                    includeFontPadding = false
                    setPadding(0, 0, pad, 0)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }
                suffixView = suffix
                addView(suffix)
            }
        }

        val errorView = TextView(service).apply {
            setTextColor(ContextCompat.getColor(service, R.color.settings_input_error))
            setTextSize(
                TypedValue.COMPLEX_UNIT_PX,
                resources.getDimension(R.dimen.settings_input_error_size)
            )
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val container = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            addView(box)
            addView(errorView)
        }

        val field = BoundNumberField(
            tabIndex, container, edit, errorView, suffixView, canonical,
            format, parse, rangeText, onAccepted
        )
        setFieldText(edit, format(canonical))
        OverlayHelper.attachSoftKeyboard(edit) { hasFocus ->
            if (!hasFocus) commitBoundField(field, showError = true)
        }
        edit.setOnEditorActionListener { view, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_NEXT) {
                view.clearFocus()
                true
            } else {
                false
            }
        }
        boundFields.add(field)
        return field
    }

    private fun createBoundDropdown(
        labels: List<String>,
        initialIndex: Int,
        compact: Boolean,
        widthPx: Int? = null,
        onSelected: (Int) -> Unit
    ): OverlayDropdown {
        val dropdown = OverlayDropdown(service, windowManager, labels, initialIndex, onSelected)
        val width = widthPx ?: service.resources.getDimensionPixelSize(
            if (compact) R.dimen.settings_compact_input_width
            else R.dimen.settings_profile_input_width
        )
        val height = service.resources.getDimensionPixelSize(
            if (compact) R.dimen.settings_compact_input_height
            else R.dimen.settings_profile_input_height
        )
        dropdown.view.layoutParams = LinearLayout.LayoutParams(width, height)
        overlayDropdowns.add(dropdown)
        return dropdown
    }

    private fun setBoundFieldEnabled(field: BoundNumberField?, enabled: Boolean) {
        if (field == null) return
        field.enabled = enabled
        field.edit.isEnabled = enabled
        field.container.alpha = if (enabled) 1.0f else 0.5f
        if (!enabled) clearBoundFieldError(field)
    }

    private fun commitBoundField(field: BoundNumberField, showError: Boolean): Boolean {
        if (!field.enabled) {
            clearBoundFieldError(field)
            return true
        }
        val formatted = field.format(field.canonical)
        val result = field.parse(field.edit.text.toString(), formatted, field.canonical)
        return when (result) {
            is SettingsNumberInput.Result.Ok -> {
                field.canonical = result.value
                setFieldText(field.edit, field.format(field.canonical))
                clearBoundFieldError(field)
                field.onAccepted?.invoke(field.canonical)
                true
            }
            is SettingsNumberInput.Result.Err -> {
                if (showError) showBoundFieldError(field, result.error)
                false
            }
        }
    }

    private fun showBoundFieldError(field: BoundNumberField, error: SettingsNumberInput.Error) {
        val (minText, maxText) = field.rangeText()
        field.errorView.text = when (error) {
            SettingsNumberInput.Error.BLANK -> service.getString(R.string.settings_input_error_blank)
            SettingsNumberInput.Error.NOT_NUMERIC -> service.getString(R.string.settings_input_error_numeric)
            SettingsNumberInput.Error.NOT_FINITE -> service.getString(R.string.settings_input_error_finite)
            SettingsNumberInput.Error.OUT_OF_RANGE ->
                service.getString(R.string.settings_input_error_range, minText, maxText)
            SettingsNumberInput.Error.NOT_INTEGER -> service.getString(R.string.settings_input_error_integer)
            SettingsNumberInput.Error.NOT_ODD -> service.getString(R.string.settings_input_error_odd)
        }
        field.errorView.visibility = View.VISIBLE
    }

    private fun clearBoundFieldError(field: BoundNumberField) {
        field.errorView.text = ""
        field.errorView.visibility = View.GONE
    }

    private fun validateBoundFields(): Boolean {
        var firstTab: Int? = null
        for (field in boundFields) {
            if (!commitBoundField(field, showError = true) && firstTab == null) {
                firstTab = field.tabIndex
            }
        }
        if (firstTab != null) {
            selectTab(firstTab)
            Toast.makeText(service, R.string.settings_save_blocked, Toast.LENGTH_SHORT).show()
            return false
        }
        return true
    }

    private fun dismissOverlayDropdowns() {
        overlayDropdowns.forEach { it.dismiss() }
    }

    private fun optionsIncluding(options: List<Double>, current: Double): List<Double> {
        if (options.any { abs(it - current) < 1e-9 }) return options
        return (options + current).sorted()
    }

    private fun intOptionsIncluding(options: List<Int>, current: Int): List<Int> {
        if (current in options) return options
        return (options + current).sorted()
    }

    private fun indexOfValue(options: List<Double>, value: Double): Int {
        val index = options.indexOfFirst { abs(it - value) < 1e-9 }
        return if (index >= 0) index else 0
    }

    private fun rangePair(min: String, max: String): () -> Pair<String, String> = { min to max }

    private fun createIntField(
        tabIndex: Int,
        value: Int,
        min: Int,
        max: Int,
        suffix: String?,
        compact: Boolean,
        onAccepted: ((Double) -> Unit)? = null
    ): BoundNumberField = createBoundNumberInput(
        tabIndex = tabIndex,
        canonical = value.toDouble(),
        suffixText = suffix,
        signed = false,
        decimal = false,
        compact = compact,
        format = { SettingsNumberInput.formatInt(it.toInt()) },
        parse = { text, formatted, current ->
            SettingsNumberInput.parseInt(text, formatted, current.toInt(), min, max)
        },
        rangeText = rangePair(min.toString(), max.toString()),
        onAccepted = onAccepted
    )

    private fun createDecimalField(
        tabIndex: Int,
        value: Double,
        min: Double,
        max: Double,
        decimals: Int,
        suffix: String?,
        compact: Boolean
    ): BoundNumberField = createBoundNumberInput(
        tabIndex = tabIndex,
        canonical = value,
        suffixText = suffix,
        signed = false,
        decimal = true,
        compact = compact,
        format = { SettingsNumberInput.formatDecimal(it, decimals) },
        parse = { text, formatted, current ->
            SettingsNumberInput.parseDecimal(text, formatted, current, min, max)
        },
        rangeText = rangePair(
            SettingsNumberInput.formatDecimal(min, decimals),
            SettingsNumberInput.formatDecimal(max, decimals)
        )
    )

    private fun createSpeedField(
        tabIndex: Int,
        kph: Double,
        minKph: Double,
        maxKph: Double,
        compact: Boolean
    ): BoundNumberField = createBoundNumberInput(
        tabIndex = tabIndex,
        canonical = kph,
        suffixText = " ${Units.speedUnitLabel(draftUnitSystem)}",
        signed = false,
        decimal = true,
        compact = compact,
        format = { SettingsNumberInput.formatSpeed(it, draftUnitSystem) },
        parse = { text, formatted, current ->
            SettingsNumberInput.parseSpeedKph(text, formatted, current, minKph, maxKph, draftUnitSystem)
        },
        rangeText = {
            SettingsNumberInput.formatSpeed(minKph, draftUnitSystem) to
                SettingsNumberInput.formatSpeed(maxKph, draftUnitSystem)
        }
    )

    /**
     * Update sex button selection visuals and track selected value.
     */
    private fun updateSexSelection(isMale: Boolean) {
        selectedIsMale = isMale
        buttonMale?.backgroundTintList = ContextCompat.getColorStateList(service,
            if (isMale) R.color.spinner_button_pressed else R.color.button_secondary
        )
        buttonFemale?.backgroundTintList = ContextCompat.getColorStateList(service,
            if (!isMale) R.color.spinner_button_pressed else R.color.button_secondary
        )
    }

    private fun updateUnitButtons() {
        val metricSelected = draftUnitSystem == UnitSystem.METRIC
        buttonMetric?.backgroundTintList = ContextCompat.getColorStateList(service,
            if (metricSelected) R.color.spinner_button_pressed else R.color.button_secondary
        )
        buttonImperial?.backgroundTintList = ContextCompat.getColorStateList(service,
            if (!metricSelected) R.color.spinner_button_pressed else R.color.button_secondary
        )
    }

    /**
     * Switch the draft unit system inside the open dialog. Re-expresses weight,
     * LT-pace, and the speed spinners. Does not command the belt; that waits
     * until Save, and Save only writes preferences.
     */
    private fun selectUnitSystem(system: UnitSystem) {
        if (system == draftUnitSystem) return
        val previous = draftUnitSystem
        draftUnitSystem = system
        updateUnitButtons()
        reexpressUnitSpinners(previous)
    }

    private fun reexpressUnitSpinners(from: UnitSystem) {
        reexpressProfileFields(from)
        reexpressSpeedField(fieldHrSpeedAdj, from)
        reexpressSpeedField(fieldHrSpeedUrgentAdj, from)
        reexpressSpeedField(fieldHrMaxSpeedAdj, from)
        reexpressSpeedField(fieldPowerSpeedAdj, from)
        reexpressSpeedField(fieldPowerSpeedUrgentAdj, from)
        reexpressSpeedField(fieldPowerMaxSpeedAdj, from)
        reexpressOffsetField(from)
        reexpressIntercept(from)
        updateCalibrationOffsetLabel()
        refreshCalibrationDisplay()
    }

    private fun massSuffix(): String =
        service.getString(
            if (draftUnitSystem == UnitSystem.IMPERIAL) R.string.unit_lb else R.string.unit_kg
        )

    /** Leading space matches the old spinner, which drew "154.3 lb". */
    private fun weightSuffix(): String = " ${massSuffix()}"

    /**
     * Re-read weight and LT-Pace in the unit being left, then show them in the
     * unit just selected. Unedited text keeps the exact stored kg / km/h.
     */
    private fun reexpressProfileFields(from: UnitSystem) {
        editWeight?.let { field ->
            draftWeightKg = UserProfileInput.parseWeightKg(field.text.toString(), from, draftWeightKg)
            setFieldText(field, UserProfileInput.formatWeight(draftWeightKg, draftUnitSystem))
        }
        weightSuffixView?.text = weightSuffix()
        editThresholdPace?.let { field ->
            draftPaceKph = UserProfileInput.parsePaceKph(field.text.toString(), from, draftPaceKph)
            setFieldText(field, UserProfileInput.formatPace(draftPaceKph, draftUnitSystem))
        }
        paceSuffixView?.text = Units.paceSuffix(draftUnitSystem)
    }

    /** Offset slider shows km/h or mph. The stored intercept stays km/h. Slope is unitless. */
    private fun applyInterceptSlider(interceptKph: Double) {
        val slider = sliderOffsetB ?: return
        val (minB, maxB) = Units.linearInterceptBounds(draftUnitSystem)
        slider.minValue = minB
        slider.maxValue = maxB
        slider.setValue(Units.linearInterceptToDisplay(interceptKph, draftUnitSystem))
    }

    private fun reexpressIntercept(from: UnitSystem) {
        val slider = sliderOffsetB ?: return
        val expected = Units.linearInterceptToDisplay(state.speedCalibrationB, from)
        val interceptKph = if (abs(slider.getValue() - expected) < 1e-4) {
            state.speedCalibrationB
        } else {
            Units.linearInterceptFromDisplay(slider.getValue(), from)
        }
        applyInterceptSlider(interceptKph)
    }

    private fun canonicalInterceptKph(): Double {
        fieldOffset?.let { return it.canonical }
        val slider = sliderOffsetB ?: return state.speedCalibrationB
        val expected = Units.linearInterceptToDisplay(state.speedCalibrationB, draftUnitSystem)
        return if (abs(slider.getValue() - expected) < 1e-4) {
            state.speedCalibrationB
        } else {
            Units.linearInterceptFromDisplay(slider.getValue(), draftUnitSystem)
        }
    }

    private fun currentRunWindow(): Int =
        fieldRunWindow?.canonical?.toInt() ?: state.speedCalibrationRunWindow

    private fun currentDegree(): Int {
        val dropdown = dropdownDegree ?: return state.speedCalibrationDegree
        return degreeOptions.getOrElse(dropdown.selectedIndex) { state.speedCalibrationDegree }
    }

    private fun selectedDropdownValue(dropdown: OverlayDropdown?, options: List<Double>, fallback: Double): Double {
        if (dropdown == null) return fallback
        return options.getOrElse(dropdown.selectedIndex) { fallback }
    }

    private fun updateCalibrationOffsetLabel() {
        tvCalibrationOffsetLabel?.text = service.getString(
            R.string.settings_calibration_intercept_label,
            Units.speedUnitLabel(draftUnitSystem)
        )
    }

    private fun reexpressSpeedField(field: BoundNumberField?, from: UnitSystem) {
        if (field == null) return
        val formattedFrom = SettingsNumberInput.formatSpeed(field.canonical, from)
        val parsed = field.parse(field.edit.text.toString(), formattedFrom, field.canonical)
        if (parsed is SettingsNumberInput.Result.Ok) {
            field.canonical = parsed.value
        }
        field.suffixView?.text = " ${Units.speedUnitLabel(draftUnitSystem)}"
        setFieldText(field.edit, field.format(field.canonical))
        clearBoundFieldError(field)
    }

    private fun reexpressOffsetField(from: UnitSystem) {
        val field = fieldOffset ?: return
        val formattedFrom = SettingsNumberInput.formatOffset(field.canonical, from)
        val parsed = SettingsNumberInput.parseOffsetKph(
            field.edit.text.toString(), formattedFrom, field.canonical, from
        )
        if (parsed is SettingsNumberInput.Result.Ok) {
            field.canonical = parsed.value
        }
        setFieldText(field.edit, field.format(field.canonical))
        clearBoundFieldError(field)
    }

    /**
     * Create the Treadmill tab content.
     * Contains speed calibration UI (auto-calibrate checkbox, run window spinner,
     * scatter chart, slope/offset sliders, equation text) and incline adjustment spinner.
     */
    private fun createTreadmillContent(): View {
        val textColor = ContextCompat.getColor(service, R.color.text_primary)
        val inputPadding = service.resources.getDimensionPixelSize(R.dimen.dialog_input_padding)
        val rowSpacing = service.resources.getDimensionPixelSize(R.dimen.settings_row_spacing)
        val spinnerWidth = service.resources.getDimensionPixelSize(R.dimen.settings_spinner_width)
        val labelWidth = service.resources.getDimensionPixelSize(R.dimen.settings_label_width)
        val isAutoMode = state.speedCalibrationAuto

        val column = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL

            // Auto-calibrate checkbox + degree dropdown + run window field on one row
            // Layout: [✓ "Use"] [1 ▾] ["-degree regression, using the last"] [30] ["runs"]
            checkAutoCalibrate = CheckBox(service).apply {
                text = service.getString(R.string.settings_calibration_use_prefix)
                setTextColor(textColor)
                isChecked = isAutoMode
                setOnCheckedChangeListener { _, checked ->
                    dropdownDegree?.setEnabled(checked)
                    sliderSlopeA?.isEnabled = !checked
                    sliderOffsetB?.isEnabled = !checked
                    setBoundFieldEnabled(fieldSlope, !checked)
                    setBoundFieldEnabled(fieldOffset, !checked)
                    if (checked) recomputeCalibrationFromDb()
                    else refreshCalibrationDisplay()
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            degreeOptions = intOptionsIncluding(
                SettingsNumberInput.degreeOptions(),
                state.speedCalibrationDegree
            )
            dropdownDegree = createBoundDropdown(
                labels = degreeOptions.map { it.toString() },
                initialIndex = degreeOptions.indexOf(state.speedCalibrationDegree).coerceAtLeast(0),
                compact = true,
                widthPx = spinnerWidth
            ) { recomputeCalibrationFromDb() }
            dropdownDegree?.setEnabled(isAutoMode)
            fieldRunWindow = createBoundNumberInput(
                tabIndex = 1,
                canonical = state.speedCalibrationRunWindow.toDouble(),
                suffixText = null,
                signed = false,
                decimal = false,
                compact = true,
                format = { SettingsNumberInput.formatInt(it.toInt()) },
                parse = { text, formatted, current ->
                    SettingsNumberInput.parseInt(
                        text, formatted, current.toInt(),
                        SettingsNumberInput.RUN_WINDOW_MIN, SettingsNumberInput.RUN_WINDOW_MAX
                    )
                },
                rangeText = rangePair(
                    SettingsNumberInput.RUN_WINDOW_MIN.toString(),
                    SettingsNumberInput.RUN_WINDOW_MAX.toString()
                ),
                onAccepted = { recomputeCalibrationFromDb() }
            )
            addView(LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                )
                addView(checkAutoCalibrate)
                addView(dropdownDegree!!.view)
                addView(TextView(service).apply {
                    text = service.getString(R.string.settings_calibration_degree_suffix)
                    setTextColor(textColor)
                })
                addView(fieldRunWindow!!.container.apply {
                    (layoutParams as? LinearLayout.LayoutParams)?.marginStart = inputPadding
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        marginStart = inputPadding
                        marginEnd = inputPadding
                    }
                })
                addView(TextView(service).apply {
                    text = service.getString(R.string.settings_calibration_runs_label)
                    setTextColor(textColor)
                })
            })

            // Scatter chart
            calibrationChart = SpeedCalibrationChart(service).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    service.resources.getDimensionPixelSize(R.dimen.calibration_chart_height)
                ).apply { topMargin = inputPadding }
            }
            addView(calibrationChart)

            // Equation text (centered, just below chart)
            tvCalibrationEquation = TextView(service).apply {
                setTextColor(textColor)
                textSize = 12f
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            addView(tvCalibrationEquation)
            updateCalibrationEquation()  // initial text before data loads

            // Slope (a) slider + decimal entry, kept in sync
            sliderSlopeA = OneKnobSlider(service).apply {
                minValue = SettingsNumberInput.SLOPE_MIN
                maxValue = SettingsNumberInput.SLOPE_MAX
                setValue(state.paceCoefficient)
                isEnabled = !isAutoMode
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
                onValueChangedListener = { value ->
                    if (!syncingCalibrationInputs) {
                        syncingCalibrationInputs = true
                        fieldSlope?.let { field ->
                            field.canonical = value
                            setFieldText(field.edit, field.format(value))
                            clearBoundFieldError(field)
                        }
                        syncingCalibrationInputs = false
                    }
                    refreshCalibrationDisplay()
                }
            }
            fieldSlope = createBoundNumberInput(
                tabIndex = 1,
                canonical = state.paceCoefficient,
                suffixText = null,
                signed = false,
                decimal = true,
                compact = true,
                format = { SettingsNumberInput.formatSlope(it) },
                parse = { text, formatted, current ->
                    SettingsNumberInput.parseSlope(text, formatted, current)
                },
                rangeText = rangePair(
                    SettingsNumberInput.formatSlope(SettingsNumberInput.SLOPE_MIN),
                    SettingsNumberInput.formatSlope(SettingsNumberInput.SLOPE_MAX)
                ),
                onAccepted = { value ->
                    if (!syncingCalibrationInputs) {
                        syncingCalibrationInputs = true
                        sliderSlopeA?.setValue(value)
                        syncingCalibrationInputs = false
                    }
                    refreshCalibrationDisplay()
                }
            )
            setBoundFieldEnabled(fieldSlope, !isAutoMode)
            addView(LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                )
                addView(TextView(service).apply {
                    text = service.getString(R.string.settings_calibration_slope_label)
                    setTextColor(textColor)
                    layoutParams = LinearLayout.LayoutParams(labelWidth, LinearLayout.LayoutParams.WRAP_CONTENT)
                })
                addView(sliderSlopeA)
                addView(fieldSlope!!.container)
            })

            // Offset (b) slider + signed decimal entry, kept in sync
            sliderOffsetB = OneKnobSlider(service).apply {
                isEnabled = !isAutoMode
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
                onValueChangedListener = { display ->
                    if (!syncingCalibrationInputs) {
                        syncingCalibrationInputs = true
                        fieldOffset?.let { field ->
                            field.canonical = Units.linearInterceptFromDisplay(display, draftUnitSystem)
                            setFieldText(field.edit, field.format(field.canonical))
                            clearBoundFieldError(field)
                        }
                        syncingCalibrationInputs = false
                    }
                    refreshCalibrationDisplay()
                }
            }
            applyInterceptSlider(state.speedCalibrationB)
            fieldOffset = createBoundNumberInput(
                tabIndex = 1,
                canonical = state.speedCalibrationB,
                suffixText = null,
                signed = true,
                decimal = true,
                compact = true,
                format = { SettingsNumberInput.formatOffset(it, draftUnitSystem) },
                parse = { text, formatted, current ->
                    SettingsNumberInput.parseOffsetKph(text, formatted, current, draftUnitSystem)
                },
                rangeText = {
                    SettingsNumberInput.formatOffset(
                        Units.CALIBRATION_INTERCEPT_MIN_KPH, draftUnitSystem
                    ) to SettingsNumberInput.formatOffset(
                        Units.CALIBRATION_INTERCEPT_MAX_KPH, draftUnitSystem
                    )
                },
                onAccepted = { kph ->
                    if (!syncingCalibrationInputs) {
                        syncingCalibrationInputs = true
                        applyInterceptSlider(kph)
                        syncingCalibrationInputs = false
                    }
                    refreshCalibrationDisplay()
                }
            )
            setBoundFieldEnabled(fieldOffset, !isAutoMode)
            addView(LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                )
                tvCalibrationOffsetLabel = TextView(service).apply {
                    text = service.getString(
                        R.string.settings_calibration_intercept_label,
                        Units.speedUnitLabel(draftUnitSystem)
                    )
                    setTextColor(textColor)
                    layoutParams = LinearLayout.LayoutParams(labelWidth, LinearLayout.LayoutParams.WRAP_CONTENT)
                }
                addView(tvCalibrationOffsetLabel)
                addView(sliderOffsetB)
                addView(fieldOffset!!.container)
            })

            // Separator
            addView(View(service).apply {
                setBackgroundColor(ContextCompat.getColor(service, R.color.chart_grid))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 1
                ).apply { topMargin = rowSpacing; bottomMargin = rowSpacing }
            })

            // Incline adjustment — label, dropdown, and hint in one row
            inclineAdjustmentOptions = optionsIncluding(
                SettingsNumberInput.inclineAdjustmentOptions(),
                state.inclineAdjustment
            )
            dropdownInclineAdjustment = createBoundDropdown(
                labels = inclineAdjustmentOptions.map { "${SettingsNumberInput.formatIncline(it)}%" },
                initialIndex = indexOfValue(inclineAdjustmentOptions, state.inclineAdjustment),
                compact = true,
                widthPx = spinnerWidth
            ) { }
            addView(LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                )
                addView(TextView(service).apply {
                    text = service.getString(R.string.settings_incline_adjustment_label)
                    setTextColor(textColor)
                    layoutParams = LinearLayout.LayoutParams(labelWidth, LinearLayout.LayoutParams.WRAP_CONTENT)
                })
                addView(dropdownInclineAdjustment!!.view.apply {
                    (layoutParams as LinearLayout.LayoutParams).marginStart = inputPadding
                    (layoutParams as LinearLayout.LayoutParams).marginEnd = inputPadding
                })
                addView(TextView(service).apply {
                    text = service.getString(R.string.settings_incline_adjustment_hint)
                    setTextColor(ContextCompat.getColor(service, R.color.text_label))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                })
            })

            // Load calibration chart data from DB (async)
            calibrationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
            loadCalibrationChartData()
        }

        return ScrollView(service).apply {
            visibility = View.GONE
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
            addView(column)
        }
    }

    /**
     * Query Room DB for calibration points, cache them, and refresh display.
     * Called on tab creation and when run window spinner changes.
     */
    private fun loadCalibrationChartData() {
        val runWindow = currentRunWindow()
        calibrationScope?.launch {
            try {
                val points = withContext(Dispatchers.IO) {
                    TreadmillHudDatabase.getActiveInstance(service)
                        .speedCalibrationDao().getPointsForLastRuns(runWindow)
                }
                cachedCalibrationPoints = points
                refreshCalibrationDisplay()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load calibration data: ${e.message}", e)
            }
        }
    }

    /**
     * Recompute regression from DB data and update chart/sliders.
     * In auto mode, runs polynomial regression and updates state coefficients.
     * In manual mode, just reloads data (run window may have changed).
     */
    private fun recomputeCalibrationFromDb() {
        val runWindow = currentRunWindow()
        val isAuto = checkAutoCalibrate?.isChecked ?: false
        calibrationScope?.launch {
            try {
                val points = withContext(Dispatchers.IO) {
                    TreadmillHudDatabase.getActiveInstance(service)
                        .speedCalibrationDao().getPointsForLastRuns(runWindow)
                }
                cachedCalibrationPoints = points

                if (isAuto) {
                    val degree = currentDegree()
                    state.speedCalibrationDegree = degree
                    val result = SpeedCalibrationManager.computePolynomialRegression(points, degree)
                    if (result != null) {
                        state.speedCalibrationC0 = result.coefficients[0]
                        state.speedCalibrationC1 = result.coefficients.getOrElse(1) { 0.0 }
                        state.speedCalibrationC2 = result.coefficients.getOrElse(2) { 0.0 }
                        state.speedCalibrationC3 = result.coefficients.getOrElse(3) { 0.0 }
                        state.speedCalibrationC4 = result.coefficients.getOrElse(4) { 0.0 }
                        state.speedCalibrationC5 = result.coefficients.getOrElse(5) { 0.0 }
                        state.calibrationInclineMinPercent = result.inclineMinPercent
                        state.calibrationInclineMaxPercent = result.inclineMaxPercent
                    }
                }
                refreshCalibrationDisplay()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to recompute calibration: ${e.message}", e)
            }
        }
    }

    /**
     * Refresh chart and equation text from cached calibration points + current coefficients.
     * Pure UI update — no DB access, no recursion. Safe to call from slider listeners.
     *
     * In auto mode: uses polynomial coefficients from state, passes them to chart for curve drawing.
     * In manual mode: uses linear (a, b) from sliders, chart draws straight line.
     */
    private fun refreshCalibrationDisplay() {
        val isAuto = checkAutoCalibrate?.isChecked ?: state.speedCalibrationAuto
        val allPoints = cachedCalibrationPoints
        val n = allPoints.size

        // Chart shows only near-flat points (0-3% raw incline) for cleaner scatter plot.
        // R² and regression use ALL data (including incline runs).
        val chartPoints = allPoints.filter { it.inclinePercent in 0.0..3.0 }

        // Curve evaluated at user's incline adjustment (their "flat" setting)
        val curveSinIncline = PaceConverter.inclinePercentToSin(state.inclineAdjustment)

        if (isAuto) {
            val coefficients = state.getPolynomialCoefficients()
            val r2 = if (n >= 10) SpeedCalibrationManager.computePolynomialR2(allPoints, coefficients) else 0.0
            // In auto mode, pass a=1,b=0 as unused linear params; polynomial coefficients drive rendering.
            // Coefficients stay in km/h. The chart converts both axes for display.
            calibrationChart?.setData(
                chartPoints, 1.0, 0.0, r2, n, state.minSpeedKph, state.maxSpeedKph,
                coefficients, curveSinIncline, draftUnitSystem
            )
            updateCalibrationEquation(r2, n)
        } else {
            val a = fieldSlope?.canonical ?: sliderSlopeA?.getValue() ?: state.paceCoefficient
            val b = canonicalInterceptKph()
            val r2 = if (n >= 10) SpeedCalibrationManager.computeR2(allPoints, a, b) else 0.0
            calibrationChart?.setData(
                chartPoints, a, b, r2, n, state.minSpeedKph, state.maxSpeedKph,
                displaySystem = draftUnitSystem
            )
            updateCalibrationEquation(r2, n)
        }
    }

    /**
     * Update the equation text display. Pure text — no side effects.
     *
     * Manual mode: `y = 1.000x + 0.00 (R²=0.950) N=23`
     * Auto mode: `y = C0 + C1·x [+ C2·x² [+ C3·x³]] + C4·sin(θ) + C5·x·sin(θ) (R²=0.985) N=23`
     */
    private fun updateCalibrationEquation(r2: Double? = null, n: Int? = null) {
        val isAuto = checkAutoCalibrate?.isChecked ?: state.speedCalibrationAuto
        val r2Str = if (r2 != null) String.format(Locale.US, "  (R²=%.3f)", r2) else ""
        val nStr = if (n != null && n > 0) "  N=$n" else ""

        val unit = Units.speedUnitLabel(draftUnitSystem)
        if (isAuto) {
            // Display coefficients are the same physical fit, written in the draft speed unit.
            val c = Units.polynomialCoefficientsToDisplay(
                state.getPolynomialCoefficients(),
                draftUnitSystem
            )
            val sb = StringBuilder()
            sb.append("y = ")
            sb.append(String.format(Locale.US, "%.3f", c[0]))
            // Speed terms
            val sign1 = if (c[1] >= 0) " + " else " − "
            sb.append(String.format(Locale.US, "%s%.3fx", sign1, abs(c[1])))
            if (state.speedCalibrationDegree >= 2) {
                val sign2 = if (c[2] >= 0) " + " else " − "
                sb.append(String.format(Locale.US, "%s%.4fx²", sign2, abs(c[2])))
            }
            if (state.speedCalibrationDegree >= 3) {
                val sign3 = if (c[3] >= 0) " + " else " − "
                sb.append(String.format(Locale.US, "%s%.5fx³", sign3, abs(c[3])))
            }
            // Incline terms (always shown)
            val sign4 = if (c[4] >= 0) " + " else " − "
            sb.append(String.format(Locale.US, "%s%.3f·sin(θ)", sign4, abs(c[4])))
            val sign5 = if (c[5] >= 0) " + " else " − "
            sb.append(String.format(Locale.US, "%s%.4f·x·sin(θ)", sign5, abs(c[5])))
            sb.append(r2Str)
            sb.append(nStr)
            sb.append("  ($unit)")
            tvCalibrationEquation?.text = sb.toString()
        } else {
            val a = fieldSlope?.canonical ?: sliderSlopeA?.getValue() ?: state.paceCoefficient
            val b = fieldOffset?.let { Units.linearInterceptToDisplay(it.canonical, draftUnitSystem) }
                ?: sliderOffsetB?.getValue()
                ?: Units.linearInterceptToDisplay(state.speedCalibrationB, draftUnitSystem)
            val bSign = if (b >= 0) "+" else "−"
            val bAbs = abs(b)
            tvCalibrationEquation?.text = String.format(
                Locale.US, "y = %.3fx %s %.2f%s%s  (%s)", a, bSign, bAbs, r2Str, nStr, unit
            )
        }
    }

    fun saveFitIncludeCourseGpsDefault(include: Boolean) {
        state.fitIncludeCourseGpsDefault = include
        prefs.edit { putBoolean(PREF_FIT_INCLUDE_COURSE_GPS, include) }
        dropdownFitIncludeCourseGps?.select(if (include) 0 else 1)
    }

    /**
     * Save calibration coefficients to SharedPreferences.
     * Called by HUDService after polynomial regression update.
     * Persists both manual (a, b) and auto (C0..C5, degree) coefficients.
     */
    fun saveCalibrationCoefficients(state: ServiceStateHolder) {
        prefs.edit {
            putFloat(PREF_PACE_COEFFICIENT, state.paceCoefficient.toFloat())
            putFloat(PREF_SPEED_CALIBRATION_B, state.speedCalibrationB.toFloat())
            putInt(PREF_SPEED_CALIBRATION_DEGREE, state.speedCalibrationDegree)
            putFloat(PREF_SPEED_CALIBRATION_C0, state.speedCalibrationC0.toFloat())
            putFloat(PREF_SPEED_CALIBRATION_C1, state.speedCalibrationC1.toFloat())
            putFloat(PREF_SPEED_CALIBRATION_C2, state.speedCalibrationC2.toFloat())
            putFloat(PREF_SPEED_CALIBRATION_C3, state.speedCalibrationC3.toFloat())
            putFloat(PREF_SPEED_CALIBRATION_C4, state.speedCalibrationC4.toFloat())
            putFloat(PREF_SPEED_CALIBRATION_C5, state.speedCalibrationC5.toFloat())
            putFloat(PREF_CALIBRATION_INCLINE_MIN, state.calibrationInclineMinPercent.toFloat())
            putFloat(PREF_CALIBRATION_INCLINE_MAX, state.calibrationInclineMaxPercent.toFloat())
        }
    }

    // ==================== PIN / Delete User Flows ====================

    /**
     * "Set Pin" flow: enter new PIN → repeat → save.
     * Uses PinDialogManager for both steps. On mismatch, shows toast and starts over.
     */
    private fun showSetPinFlow(profile: UserProfile) {
        val pinManager = PinDialogManager(service, windowManager)
        pinManager.showPinDialog(
            profileName = profile.name,
            title = service.getString(R.string.pin_dialog_title_enter_new),
            onPinEntered = { newPin ->
                // Step 2: repeat PIN
                pinManager.showPinDialog(
                    profileName = profile.name,
                    title = service.getString(R.string.pin_dialog_title_repeat),
                    onPinEntered = { repeatPin ->
                        if (newPin == repeatPin) {
                            ProfileManager.setPin(service, profile.id, newPin)
                            Toast.makeText(service, R.string.toast_pin_set, Toast.LENGTH_SHORT).show()
                            Log.d(TAG, "PIN set for profile: ${profile.name}")
                            refreshUserTab()
                        } else {
                            Toast.makeText(service, R.string.toast_pins_dont_match, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onCancelled = {}
                )
            },
            onCancelled = {}
        )
    }

    /**
     * "Change Pin" flow: verify current PIN → enter new → repeat → save.
     */
    private fun showChangePinFlow(profile: UserProfile) {
        val pinManager = PinDialogManager(service, windowManager)
        pinManager.showPinDialog(
            profileName = profile.name,
            title = service.getString(R.string.pin_dialog_title_enter_current),
            onPinEntered = { currentPin ->
                if (ProfileManager.verifyPin(service, profile.id, currentPin)) {
                    // Current PIN correct → proceed with set flow
                    showSetPinFlow(profile)
                } else {
                    Toast.makeText(service, R.string.toast_incorrect_pin, Toast.LENGTH_SHORT).show()
                }
            },
            onCancelled = {}
        )
    }

    /**
     * "Remove Pin" flow: verify current PIN → clear PIN hash.
     */
    private fun showRemovePinFlow(profile: UserProfile) {
        val pinManager = PinDialogManager(service, windowManager)
        pinManager.showPinDialog(
            profileName = profile.name,
            title = service.getString(R.string.pin_dialog_title_enter_to_remove),
            onPinEntered = { pin ->
                if (ProfileManager.verifyPin(service, profile.id, pin)) {
                    ProfileManager.setPin(service, profile.id, null)
                    Toast.makeText(service, R.string.toast_pin_removed, Toast.LENGTH_SHORT).show()
                    Log.d(TAG, "PIN removed for profile: ${profile.name}")
                    refreshUserTab()
                } else {
                    Toast.makeText(service, R.string.toast_incorrect_pin, Toast.LENGTH_SHORT).show()
                }
            },
            onCancelled = {}
        )
    }

    /**
     * "Delete User" dialog — dedicated destructive-action overlay.
     * Requires typing the username to confirm. If profile has a PIN, also requires PIN entry.
     * On success, deletes the profile and switches to Guest via listener callback.
     */
    private fun showDeleteUserDialog(profile: UserProfile) {
        dismissDeleteUserDialog()

        val resources = service.resources
        val sectionSpacing = resources.getDimensionPixelSize(R.dimen.dialog_section_spacing)
        val itemSpacing = resources.getDimensionPixelSize(R.dimen.dialog_item_spacing)
        val inputHeight = resources.getDimensionPixelSize(R.dimen.pin_dialog_input_height)
        val itemTextSize = resources.getDimension(R.dimen.dialog_item_text_size)
        val buttonTextSize = resources.getDimension(R.dimen.dialog_button_text_size)
        val buttonPadding = resources.getDimensionPixelSize(R.dimen.dialog_button_padding)
        val textColor = ContextCompat.getColor(service, R.color.text_primary)
        val warningColor = ContextCompat.getColor(service, R.color.delete_button_bg)
        val inputBgColor = ContextCompat.getColor(service, R.color.editor_input_background)
        val buttonSecondaryColor = ContextCompat.getColor(service, R.color.button_secondary)
        val buttonTextColor = ContextCompat.getColor(service, R.color.popup_button_text)
        val deleteBgColor = ContextCompat.getColor(service, R.color.delete_button_bg)
        val deleteTextColor = ContextCompat.getColor(service, R.color.delete_button_text)
        val screenWidth = windowManager.currentWindowMetrics.bounds.width()
        val hasPin = ProfileManager.hasPin(service, profile.id)

        val container = OverlayHelper.createDialogContainer(service)

        // Title
        container.addView(OverlayHelper.createDialogTitle(service, service.getString(R.string.delete_user_title)))

        // Warning text
        val warning = TextView(service).apply {
            text = service.getString(R.string.delete_user_warning)
            setTextColor(warningColor)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, itemTextSize)
            setPadding(0, 0, 0, sectionSpacing)
        }
        container.addView(warning)

        // Username confirmation label
        val usernameLabel = TextView(service).apply {
            text = service.getString(R.string.delete_user_username_label)
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, itemTextSize)
            setPadding(0, 0, 0, itemSpacing)
        }
        container.addView(usernameLabel)

        // Username input
        val usernameInput = EditText(service).apply {
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, itemTextSize)
            setBackgroundColor(inputBgColor)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, inputHeight
            ).apply { bottomMargin = sectionSpacing }
            val inputPadding = resources.getDimensionPixelSize(R.dimen.dialog_input_padding)
            setPadding(inputPadding, inputPadding, inputPadding, inputPadding)
        }
        container.addView(usernameInput)

        // PIN fields (only if profile has PIN)
        var pinInput: EditText? = null
        if (hasPin) {
            val pinLabel = TextView(service).apply {
                text = service.getString(R.string.delete_user_pin_label)
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, itemTextSize)
                setPadding(0, 0, 0, itemSpacing)
            }
            container.addView(pinLabel)

            pinInput = EditText(service).apply {
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, itemTextSize)
                setBackgroundColor(inputBgColor)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, inputHeight
                ).apply { bottomMargin = sectionSpacing }
                val inputPadding = resources.getDimensionPixelSize(R.dimen.dialog_input_padding)
                setPadding(inputPadding, inputPadding, inputPadding, inputPadding)
            }
            container.addView(pinInput)
        }

        // Button row
        val buttonRow = OverlayHelper.createDialogButtonRow(service)

        // Cancel button
        val cancelButton = TextView(service).apply {
            text = service.getString(R.string.btn_cancel)
            setTextColor(buttonTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, buttonTextSize)
            setBackgroundColor(buttonSecondaryColor)
            setPadding(buttonPadding, buttonPadding, buttonPadding, buttonPadding)
            setOnClickListener { dismissDeleteUserDialog() }
        }
        buttonRow.addView(cancelButton)

        val spacer = View(service).apply {
            layoutParams = LinearLayout.LayoutParams(itemSpacing, 1)
        }
        buttonRow.addView(spacer)

        // Delete User button (RED)
        val pinRef = pinInput  // Capture for lambda
        val deleteButton = TextView(service).apply {
            text = service.getString(R.string.delete_user_confirm_button)
            setTextColor(deleteTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, buttonTextSize)
            setBackgroundColor(deleteBgColor)
            setPadding(buttonPadding, buttonPadding, buttonPadding, buttonPadding)
            setOnClickListener {
                // Validate username match (case-sensitive)
                val typedName = usernameInput.text.toString()
                if (typedName != profile.name) {
                    Toast.makeText(service, R.string.toast_username_doesnt_match, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                // Validate PIN if required
                if (hasPin) {
                    val enteredPin = pinRef?.text?.toString() ?: ""
                    if (!ProfileManager.verifyPin(service, profile.id, enteredPin)) {
                        Toast.makeText(service, R.string.toast_incorrect_pin, Toast.LENGTH_SHORT).show()
                        pinRef?.text?.clear()
                        return@setOnClickListener
                    }
                }
                // All checks passed — delete
                dismissDeleteUserDialog()
                removeDialog()
                ProfileManager.deleteProfile(service, profile.id)
                listener?.onProfileDeleteRequested(ProfileManager.GUEST_PROFILE_ID)
                Log.d(TAG, "User deleted: ${profile.name}, switching to Guest")
            }
        }
        buttonRow.addView(deleteButton)
        container.addView(buttonRow)

        // Show overlay
        val dialogWidth = OverlayHelper.calculateWidth(
            screenWidth,
            resources.getFloat(R.dimen.pin_dialog_width_fraction)
        )
        val params = OverlayHelper.createOverlayParams(
            width = dialogWidth,
            focusable = true,
            touchModal = true
        )

        try {
            windowManager.addView(container, params)
            deleteUserDialogView = container
            usernameInput.requestFocus()
            Log.d(TAG, "Delete user dialog shown for: ${profile.name}")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to show delete user dialog: ${e.message}", e)
        }
    }

    /**
     * Dismiss the delete user dialog if showing.
     */
    private fun dismissDeleteUserDialog() {
        deleteUserDialogView?.let {
            try {
                windowManager.removeView(it)
            } catch (e: Exception) {
                Log.e(TAG, "Error removing delete user dialog: ${e.message}")
            }
            deleteUserDialogView = null
        }
    }

    /**
     * Create the Zones tab content.
     * Contains LTHR spinner + HR zones slider, FTP spinner + Power zones slider,
     * and a 4-zone minute ventilation slider.
     */
    private fun createZonesContent(): View {
        val textColor = ContextCompat.getColor(service, R.color.text_primary)
        val rowSpacing = service.resources.getDimensionPixelSize(R.dimen.settings_row_spacing)
        val labelWidth = service.resources.getDimensionPixelSize(R.dimen.settings_label_width)

        // Helper to create a row with label and control
        fun createRow(labelText: String, control: View): LinearLayout {
            return LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing
                }

                val label = TextView(service).apply {
                    text = labelText
                    setTextColor(textColor)
                    layoutParams = LinearLayout.LayoutParams(labelWidth, LinearLayout.LayoutParams.WRAP_CONTENT)
                }
                addView(label)
                addView(control)
            }
        }

        val column = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL

            // ===== HR Zones Section =====
            val hrTitle = TextView(service).apply {
                text = service.getString(R.string.settings_hr_zones_title)
                setTextColor(textColor)
            }
            addView(hrTitle)

            fieldLthr = createIntField(
                tabIndex = 2,
                value = state.userLthrBpm,
                min = SettingsNumberInput.LTHR_MIN,
                max = SettingsNumberInput.LTHR_MAX,
                suffix = service.getString(R.string.unit_bpm),
                compact = false,
                onAccepted = { settingsHrZoneSlider?.thresholdValue = it.toInt() }
            )
            addView(createRow(service.getString(R.string.settings_lthr_label), fieldLthr!!.container))

            // HR Zone Slider (percentage-based)
            settingsHrZoneSlider = ZoneSlider(service).apply {
                mode = ZoneSlider.Mode.HR
                thresholdValue = state.userLthrBpm
                setZonesPercent(
                    state.hrZone2StartPercent,
                    state.hrZone3StartPercent,
                    state.hrZone4StartPercent,
                    state.hrZone5StartPercent
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing / 2
                }
            }
            addView(settingsHrZoneSlider)

            // ===== Power Zones Section =====
            val powerTitle = TextView(service).apply {
                text = service.getString(R.string.settings_power_zones_title)
                setTextColor(textColor)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing * 2
                }
            }
            addView(powerTitle)

            fieldFtp = createIntField(
                tabIndex = 2,
                value = state.userFtpWatts,
                min = SettingsNumberInput.FTP_MIN,
                max = SettingsNumberInput.FTP_MAX,
                suffix = service.getString(R.string.unit_watts),
                compact = false,
                onAccepted = { settingsPowerZoneSlider?.thresholdValue = it.toInt() }
            )
            addView(createRow(service.getString(R.string.settings_ftp_label), fieldFtp!!.container))

            // Power Zone Slider (percentage-based)
            settingsPowerZoneSlider = ZoneSlider(service).apply {
                mode = ZoneSlider.Mode.POWER
                thresholdValue = state.userFtpWatts
                setZonesPercent(
                    state.powerZone2StartPercent,
                    state.powerZone3StartPercent,
                    state.powerZone4StartPercent,
                    state.powerZone5StartPercent
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing / 2
                }
            }
            addView(settingsPowerZoneSlider)

            // ===== Minute Ventilation Zones (4 zones, 3 dividers, absolute vol/min) =====
            val veTitle = TextView(service).apply {
                text = service.getString(R.string.settings_ve_zones_title)
                setTextColor(textColor)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing * 2
                }
            }
            addView(veTitle)

            settingsVeZoneSlider = ZoneSlider(service).apply {
                mode = ZoneSlider.Mode.VE
                setVeThresholds(state.veZoneVt1, state.veZoneVt2, state.veZoneVo2Max)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing / 2
                    bottomMargin = rowSpacing
                }
            }
            addView(settingsVeZoneSlider)
        }

        return ScrollView(service).apply {
            visibility = View.GONE
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
            addView(column)
        }
    }

    /**
     * Create the Auto-Adjust tab content.
     * Two-column layout: HR parameters on left, Power parameters on right.
     */
    private fun createAutoAdjustContent(): View {
        val rowSpacing = service.resources.getDimensionPixelSize(R.dimen.settings_row_spacing)
        val textColor = ContextCompat.getColor(service, R.color.text_primary)

        val scrollView = ScrollView(service).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
            visibility = View.GONE
        }

        val content = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
        }

        fun createCompactRow(labelText: String, control: View): LinearLayout {
            return LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = rowSpacing / 2
                }

                val label = TextView(service).apply {
                    text = labelText
                    setTextColor(textColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, service.resources.getDimension(R.dimen.settings_spinner_label_size))
                }
                addView(label)
                addView(control)
            }
        }

        fun createDualRow(
            hrLabel: String, hrControl: View,
            powerLabel: String, powerControl: View?
        ): LinearLayout {
            return LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )

                val hrColumn = LinearLayout(service).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setPadding(0, 0, rowSpacing / 2, 0)
                }
                hrColumn.addView(createCompactRow(hrLabel, hrControl))
                addView(hrColumn)

                val powerColumn = LinearLayout(service).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setPadding(rowSpacing / 2, 0, 0, 0)
                }
                if (powerControl != null) {
                    powerColumn.addView(createCompactRow(powerLabel, powerControl))
                }
                addView(powerColumn)
            }
        }

        // Column headers
        val headerRow = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = rowSpacing
            }

            val hrHeader = TextView(service).apply {
                text = service.getString(R.string.settings_hr_adjust_header)
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, service.resources.getDimension(R.dimen.dialog_section_title_size))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            addView(hrHeader)

            val powerHeader = TextView(service).apply {
                text = service.getString(R.string.settings_power_adjust_header)
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, service.resources.getDimension(R.dimen.dialog_section_title_size))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            addView(powerHeader)
        }
        content.addView(headerRow)

        val seconds = service.getString(R.string.unit_seconds)
        val tab = 3

        fieldHrTrendWindow = createIntField(
            tab, state.hrTrendWindowSeconds,
            SettingsNumberInput.TREND_WINDOW_MIN, SettingsNumberInput.TREND_WINDOW_MAX,
            seconds, compact = true
        )
        fieldPowerTrendWindow = createIntField(
            tab, state.powerTrendWindowSeconds,
            SettingsNumberInput.TREND_WINDOW_MIN, SettingsNumberInput.TREND_WINDOW_MAX,
            seconds, compact = true
        )
        content.addView(createDualRow(
            service.getString(R.string.settings_trend_window), fieldHrTrendWindow!!.container,
            service.getString(R.string.settings_trend_window), fieldPowerTrendWindow!!.container
        ))

        hrTrendThresholdOptions = optionsIncluding(
            SettingsNumberInput.hrTrendThresholdOptions(),
            state.hrTrendThreshold
        )
        dropdownHrTrendThreshold = createBoundDropdown(
            labels = hrTrendThresholdOptions.map { SettingsNumberInput.formatInt(it.toInt()) },
            initialIndex = indexOfValue(hrTrendThresholdOptions, state.hrTrendThreshold),
            compact = true
        ) { }
        fieldPowerTrendThreshold = createDecimalField(
            tab, state.powerTrendThreshold,
            SettingsNumberInput.POWER_TREND_THRESHOLD_MIN, SettingsNumberInput.POWER_TREND_THRESHOLD_MAX,
            1, null, compact = true
        )
        content.addView(createDualRow(
            service.getString(R.string.settings_trend_threshold), dropdownHrTrendThreshold!!.view,
            service.getString(R.string.settings_trend_threshold), fieldPowerTrendThreshold!!.container
        ))

        fieldHrSettlingTime = createIntField(
            tab, state.hrSettlingTimeSeconds,
            SettingsNumberInput.HR_SETTLING_MIN, SettingsNumberInput.HR_SETTLING_MAX,
            seconds, compact = true
        )
        fieldPowerSettlingTime = createIntField(
            tab, state.powerSettlingTimeSeconds,
            SettingsNumberInput.POWER_SETTLING_MIN, SettingsNumberInput.POWER_SETTLING_MAX,
            seconds, compact = true
        )
        content.addView(createDualRow(
            service.getString(R.string.settings_settling_time), fieldHrSettlingTime!!.container,
            service.getString(R.string.settings_settling_time), fieldPowerSettlingTime!!.container
        ))

        fieldHrOutOfRangeHold = createIntField(
            tab, state.hrOutOfRangeHoldSeconds,
            SettingsNumberInput.OUT_OF_RANGE_HOLD_MIN, SettingsNumberInput.OUT_OF_RANGE_HOLD_MAX,
            seconds, compact = true
        )
        content.addView(createDualRow(
            service.getString(R.string.settings_out_of_range_hold), fieldHrOutOfRangeHold!!.container,
            "", null
        ))

        fieldHrAdjCooldown = createIntField(
            tab, state.hrMinTimeBetweenAdjSeconds,
            SettingsNumberInput.ADJ_COOLDOWN_MIN, SettingsNumberInput.ADJ_COOLDOWN_MAX,
            seconds, compact = true
        )
        fieldPowerAdjCooldown = createIntField(
            tab, state.powerMinTimeBetweenAdjSeconds,
            SettingsNumberInput.ADJ_COOLDOWN_MIN, SettingsNumberInput.ADJ_COOLDOWN_MAX,
            seconds, compact = true
        )
        content.addView(createDualRow(
            service.getString(R.string.settings_adj_cooldown), fieldHrAdjCooldown!!.container,
            service.getString(R.string.settings_adj_cooldown), fieldPowerAdjCooldown!!.container
        ))

        fieldHrSpeedAdj = createSpeedField(
            tab, state.hrSpeedAdjustmentKph,
            SettingsNumberInput.SPEED_ADJ_MIN_KPH, SettingsNumberInput.SPEED_ADJ_MAX_KPH,
            compact = true
        )
        fieldPowerSpeedAdj = createSpeedField(
            tab, state.powerSpeedAdjustmentKph,
            SettingsNumberInput.SPEED_ADJ_MIN_KPH, SettingsNumberInput.SPEED_ADJ_MAX_KPH,
            compact = true
        )
        content.addView(createDualRow(
            service.getString(R.string.settings_speed_adj), fieldHrSpeedAdj!!.container,
            service.getString(R.string.settings_speed_adj), fieldPowerSpeedAdj!!.container
        ))

        fieldHrSpeedUrgentAdj = createSpeedField(
            tab, state.hrSpeedUrgentAdjustmentKph,
            SettingsNumberInput.SPEED_URGENT_MIN_KPH, SettingsNumberInput.SPEED_URGENT_MAX_KPH,
            compact = true
        )
        fieldPowerSpeedUrgentAdj = createSpeedField(
            tab, state.powerSpeedUrgentAdjustmentKph,
            SettingsNumberInput.SPEED_URGENT_MIN_KPH, SettingsNumberInput.SPEED_URGENT_MAX_KPH,
            compact = true
        )
        content.addView(createDualRow(
            service.getString(R.string.settings_speed_urgent), fieldHrSpeedUrgentAdj!!.container,
            service.getString(R.string.settings_speed_urgent), fieldPowerSpeedUrgentAdj!!.container
        ))

        hrInclineAdjOptions = optionsIncluding(
            SettingsNumberInput.autoInclineAdjOptions(),
            state.hrInclineAdjustmentPercent
        )
        dropdownHrInclineAdj = createBoundDropdown(
            labels = hrInclineAdjOptions.map { SettingsNumberInput.formatIncline(it) },
            initialIndex = indexOfValue(hrInclineAdjOptions, state.hrInclineAdjustmentPercent),
            compact = true
        ) { }
        powerInclineAdjOptions = optionsIncluding(
            SettingsNumberInput.autoInclineAdjOptions(),
            state.powerInclineAdjustmentPercent
        )
        dropdownPowerInclineAdj = createBoundDropdown(
            labels = powerInclineAdjOptions.map { SettingsNumberInput.formatIncline(it) },
            initialIndex = indexOfValue(powerInclineAdjOptions, state.powerInclineAdjustmentPercent),
            compact = true
        ) { }
        content.addView(createDualRow(
            service.getString(R.string.settings_incline_adj), dropdownHrInclineAdj!!.view,
            service.getString(R.string.settings_incline_adj), dropdownPowerInclineAdj!!.view
        ))

        fieldHrInclineUrgentAdj = createDecimalField(
            tab, state.hrInclineUrgentAdjustmentPercent,
            SettingsNumberInput.INCLINE_URGENT_MIN, SettingsNumberInput.INCLINE_URGENT_MAX,
            1, null, compact = true
        )
        fieldPowerInclineUrgentAdj = createDecimalField(
            tab, state.powerInclineUrgentAdjustmentPercent,
            SettingsNumberInput.INCLINE_URGENT_MIN, SettingsNumberInput.INCLINE_URGENT_MAX,
            1, null, compact = true
        )
        content.addView(createDualRow(
            service.getString(R.string.settings_incline_urgent), fieldHrInclineUrgentAdj!!.container,
            service.getString(R.string.settings_incline_urgent), fieldPowerInclineUrgentAdj!!.container
        ))

        fieldHrUrgentThreshold = createIntField(
            tab, state.hrUrgentAboveThresholdBpm,
            SettingsNumberInput.HR_URGENT_MIN, SettingsNumberInput.HR_URGENT_MAX,
            service.getString(R.string.unit_bpm), compact = true
        )
        fieldPowerUrgentThreshold = createIntField(
            tab, state.powerUrgentAboveThresholdWatts,
            SettingsNumberInput.POWER_URGENT_MIN, SettingsNumberInput.POWER_URGENT_MAX,
            service.getString(R.string.unit_watts), compact = true
        )
        content.addView(createDualRow(
            service.getString(R.string.settings_urgent_threshold), fieldHrUrgentThreshold!!.container,
            service.getString(R.string.settings_urgent_threshold), fieldPowerUrgentThreshold!!.container
        ))

        fieldHrMaxSpeedAdj = createSpeedField(
            tab, state.hrMaxSpeedAdjustmentKph,
            SettingsNumberInput.MAX_SPEED_ADJ_MIN_KPH, SettingsNumberInput.MAX_SPEED_ADJ_MAX_KPH,
            compact = true
        )
        fieldPowerMaxSpeedAdj = createSpeedField(
            tab, state.powerMaxSpeedAdjustmentKph,
            SettingsNumberInput.MAX_SPEED_ADJ_MIN_KPH, SettingsNumberInput.MAX_SPEED_ADJ_MAX_KPH,
            compact = true
        )
        content.addView(createDualRow(
            service.getString(R.string.settings_max_speed_adj), fieldHrMaxSpeedAdj!!.container,
            service.getString(R.string.settings_max_speed_adj), fieldPowerMaxSpeedAdj!!.container
        ))

        fieldHrMaxInclineAdj = createDecimalField(
            tab, state.hrMaxInclineAdjustmentPercent,
            SettingsNumberInput.MAX_INCLINE_ADJ_MIN, SettingsNumberInput.MAX_INCLINE_ADJ_MAX,
            1, null, compact = true
        )
        fieldPowerMaxInclineAdj = createDecimalField(
            tab, state.powerMaxInclineAdjustmentPercent,
            SettingsNumberInput.MAX_INCLINE_ADJ_MIN, SettingsNumberInput.MAX_INCLINE_ADJ_MAX,
            1, null, compact = true
        )
        content.addView(createDualRow(
            service.getString(R.string.settings_max_incline_adj), fieldHrMaxInclineAdj!!.container,
            service.getString(R.string.settings_max_incline_adj), fieldPowerMaxInclineAdj!!.container
        ))

        scrollView.addView(content)
        return scrollView
    }

    /**
     * Create the FIT Export tab content.
     * Contains text fields for device identification to match user's primary training device.
     */
    private fun createFitExportContent(): View {
        val textColor = ContextCompat.getColor(service, R.color.text_primary)
        val rowSpacing = service.resources.getDimensionPixelSize(R.dimen.settings_row_spacing)
        val labelWidth = service.resources.getDimensionPixelSize(R.dimen.settings_label_width)
        val inputPadding = service.resources.getDimensionPixelSize(R.dimen.dialog_input_padding)

        // Helper to create a row with label and EditText
        fun createInputRow(labelText: String, editText: EditText): LinearLayout {
            return LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing
                }

                val label = TextView(service).apply {
                    text = labelText
                    setTextColor(textColor)
                    layoutParams = LinearLayout.LayoutParams(labelWidth, LinearLayout.LayoutParams.WRAP_CONTENT)
                }
                addView(label)
                addView(editText)
            }
        }

        // Helper to create a numeric EditText
        fun createNumericEditText(initialValue: String): EditText {
            return EditText(service).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(initialValue)
                setTextColor(textColor)
                setBackgroundColor(ContextCompat.getColor(service, R.color.spinner_value_background))
                setPadding(inputPadding, inputPadding / 2, inputPadding, inputPadding / 2)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    minWidth = service.resources.getDimensionPixelSize(R.dimen.settings_spinner_width)
                }
            }
        }

        return LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE

            // Description text
            val description = TextView(service).apply {
                text = service.getString(R.string.fit_export_description)
                setTextColor(textColor)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = rowSpacing
                }
            }
            addView(description)

            // Manufacturer ID: 1=Garmin (Strava shows Run), 89=Tacx (Stryd PowerCenter). Do NOT use 95.
            editFitManufacturer = createNumericEditText(state.fitManufacturer.toString())
            addView(createInputRow(service.getString(R.string.fit_manufacturer), editFitManufacturer!!))

            // Product ID (device-specific, e.g., 3990 = FR255, 4315 = FR965)
            editFitProductId = createNumericEditText(state.fitProductId.toString())
            addView(createInputRow(service.getString(R.string.fit_product_id), editFitProductId!!))

            // Device Serial (Unit ID) - can be very large numbers
            editFitDeviceSerial = createNumericEditText(state.fitDeviceSerial.toString())
            addView(createInputRow(service.getString(R.string.fit_device_serial), editFitDeviceSerial!!))

            // Software Version (e.g., 1552 = version 15.52)
            editFitSoftwareVersion = createNumericEditText(state.fitSoftwareVersion.toString())
            addView(createInputRow(service.getString(R.string.fit_software_version), editFitSoftwareVersion!!))

            // Stryd speed checkbox
            checkFitUseStrydSpeed = CheckBox(service).apply {
                text = service.getString(R.string.fit_use_stryd_speed)
                setTextColor(textColor)
                isChecked = state.fitUseStrydSpeed
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing * 2
                }
            }
            addView(checkFitUseStrydSpeed)

            val gpsDefaultLabel = TextView(service).apply {
                text = service.getString(R.string.fit_include_course_gps)
                setTextColor(textColor)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing * 2
                }
            }
            addView(gpsDefaultLabel)
            val gpsDefaultLabels = listOf(
                service.getString(R.string.fit_include_course_gps_yes),
                service.getString(R.string.fit_include_course_gps_no)
            )
            dropdownFitIncludeCourseGps = createBoundDropdown(
                labels = gpsDefaultLabels,
                initialIndex = if (state.fitIncludeCourseGpsDefault) 0 else 1,
                compact = false
            ) { index ->
                state.fitIncludeCourseGpsDefault = index == 0
            }
            addView(dropdownFitIncludeCourseGps!!.view)

            // ===== Garmin Connect Section =====
            val garminHeader = TextView(service).apply {
                text = service.getString(R.string.garmin_upload_section)
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, service.resources.getDimension(R.dimen.dialog_section_title_size))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing * 2
                }
            }
            addView(garminHeader)

            // Auto-upload checkbox
            checkGarminAutoUpload = CheckBox(service).apply {
                text = service.getString(R.string.garmin_auto_upload)
                setTextColor(textColor)
                isChecked = state.garminAutoUploadEnabled
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing
                }
            }
            addView(checkGarminAutoUpload)

            // Sign in button
            val isLoggedIn = listener?.isGarminAuthenticated() ?: false
            btnGarminLogin = OverlayHelper.createStyledButton(service, service.getString(
                if (isLoggedIn) R.string.garmin_logged_in else R.string.garmin_login
            )) {
                listener?.onGarminLoginRequested()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing
                }
            }
            addView(btnGarminLogin)
        }
    }

    /**
     * Create the DFA Alpha1 tab content.
     * Contains spinners for algorithm tuning parameters.
     */
    private fun createDfaAlpha1Content(): View {
        val textColor = ContextCompat.getColor(service, R.color.text_primary)
        val rowSpacing = service.resources.getDimensionPixelSize(R.dimen.settings_row_spacing)
        val labelWidth = service.resources.getDimensionPixelSize(R.dimen.settings_label_width)
        val spinnerWidth = service.resources.getDimensionPixelSize(R.dimen.settings_spinner_width)

        fun createSettingsRow(labelText: String, control: View): LinearLayout {
            return LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing
                }

                val label = TextView(service).apply {
                    text = labelText
                    setTextColor(textColor)
                    layoutParams = LinearLayout.LayoutParams(labelWidth, LinearLayout.LayoutParams.WRAP_CONTENT)
                }
                addView(label)
                addView(control)
            }
        }

        val column = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL

            // ===== HR-sensors Section =====
            val hrSensorsHeader = TextView(service).apply {
                text = service.getString(R.string.settings_hr_sensors_subtitle)
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, service.resources.getDimension(R.dimen.dialog_section_title_size))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing
                }
            }
            addView(hrSensorsHeader)

            val idleTimeoutOptions = SensorConnectionPolicy.IDLE_TIMEOUT_OPTIONS_MINUTES
            dropdownSensorIdleTimeout = createBoundDropdown(
                labels = idleTimeoutOptions.map {
                    service.getString(R.string.settings_sensor_idle_timeout_minutes, it)
                },
                initialIndex = idleTimeoutOptions.indexOf(state.sensorIdleTimeoutMinutes).coerceAtLeast(0),
                compact = false,
                widthPx = spinnerWidth
            ) { }
            addView(createSettingsRow(
                service.getString(R.string.settings_sensor_idle_timeout),
                dropdownSensorIdleTimeout!!.view
            ))
            addView(TextView(service).apply {
                text = service.getString(R.string.settings_sensor_idle_timeout_hint)
                setTextColor(ContextCompat.getColor(service, R.color.text_label))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing / 2
                }
            })

            // Calc HR enabled checkbox
            checkCalcHrEnabled = CheckBox(service).apply {
                text = service.getString(R.string.settings_calc_hr_enabled)
                setTextColor(textColor)
                isChecked = state.calcHrEnabled
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing / 2
                }
            }
            addView(checkCalcHrEnabled)

            fieldCalcHrEmaAlpha = createDecimalField(
                tabIndex = 6,
                value = state.calcHrEmaAlpha,
                min = SettingsNumberInput.CALC_HR_EMA_MIN,
                max = SettingsNumberInput.CALC_HR_EMA_MAX,
                decimals = 2,
                suffix = null,
                compact = false
            )
            addView(createSettingsRow(
                service.getString(R.string.settings_calc_hr_ema_alpha),
                fieldCalcHrEmaAlpha!!.container
            ))

            fieldCalcHrArtifactThreshold = createIntField(
                tabIndex = 6,
                value = state.calcHrArtifactThreshold.toInt(),
                min = SettingsNumberInput.CALC_HR_ARTIFACT_MIN.toInt(),
                max = SettingsNumberInput.CALC_HR_ARTIFACT_MAX.toInt(),
                suffix = "%",
                compact = false
            )
            addView(createSettingsRow(
                service.getString(R.string.settings_calc_hr_artifact_threshold),
                fieldCalcHrArtifactThreshold!!.container
            ))

            calcHrMedianOptions = intOptionsIncluding(
                SettingsNumberInput.oddMedianOptions(),
                state.calcHrMedianWindow
            )
            dropdownCalcHrMedianWindow = createBoundDropdown(
                labels = calcHrMedianOptions.map { it.toString() },
                initialIndex = calcHrMedianOptions.indexOf(state.calcHrMedianWindow).coerceAtLeast(0),
                compact = false,
                widthPx = spinnerWidth
            ) { }
            addView(createSettingsRow(
                service.getString(R.string.settings_calc_hr_median_window),
                dropdownCalcHrMedianWindow!!.view
            ))

            setBoundFieldEnabled(fieldCalcHrEmaAlpha, state.calcHrEnabled)
            setBoundFieldEnabled(fieldCalcHrArtifactThreshold, state.calcHrEnabled)
            dropdownCalcHrMedianWindow?.setEnabled(state.calcHrEnabled)
            checkCalcHrEnabled!!.setOnCheckedChangeListener { _, isChecked ->
                setBoundFieldEnabled(fieldCalcHrEmaAlpha, isChecked)
                setBoundFieldEnabled(fieldCalcHrArtifactThreshold, isChecked)
                dropdownCalcHrMedianWindow?.setEnabled(isChecked)
            }

            // ===== Divider =====
            val divider = View(service).apply {
                setBackgroundColor(ContextCompat.getColor(service, R.color.editor_divider))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    1
                ).apply {
                    topMargin = rowSpacing
                    bottomMargin = rowSpacing / 2
                }
            }
            addView(divider)

            // ===== DFA-alpha1 Section =====
            val dfaHeader = TextView(service).apply {
                text = service.getString(R.string.settings_dfa_alpha1_subtitle)
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, service.resources.getDimension(R.dimen.dialog_section_title_size))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            addView(dfaHeader)

            fieldDfaWindowDuration = createIntField(
                tabIndex = 6,
                value = state.dfaWindowDurationSec,
                min = SettingsNumberInput.DFA_WINDOW_MIN,
                max = SettingsNumberInput.DFA_WINDOW_MAX,
                suffix = service.getString(R.string.unit_seconds),
                compact = false
            )
            addView(createSettingsRow(
                service.getString(R.string.settings_dfa_window_duration),
                fieldDfaWindowDuration!!.container
            ))

            fieldDfaArtifactThreshold = createIntField(
                tabIndex = 6,
                value = state.dfaArtifactThreshold.toInt(),
                min = SettingsNumberInput.DFA_ARTIFACT_MIN.toInt(),
                max = SettingsNumberInput.DFA_ARTIFACT_MAX.toInt(),
                suffix = "%",
                compact = false
            )
            addView(createSettingsRow(
                service.getString(R.string.settings_dfa_artifact_threshold),
                fieldDfaArtifactThreshold!!.container
            ))

            dfaMedianOptions = intOptionsIncluding(
                SettingsNumberInput.oddMedianOptions(),
                state.dfaMedianWindow
            )
            dropdownDfaMedianWindow = createBoundDropdown(
                labels = dfaMedianOptions.map { it.toString() },
                initialIndex = dfaMedianOptions.indexOf(state.dfaMedianWindow).coerceAtLeast(0),
                compact = false,
                widthPx = spinnerWidth
            ) { }
            addView(createSettingsRow(
                service.getString(R.string.settings_dfa_median_window),
                dropdownDfaMedianWindow!!.view
            ))

            fieldDfaEmaAlpha = createDecimalField(
                tabIndex = 6,
                value = state.dfaEmaAlpha,
                min = SettingsNumberInput.DFA_EMA_MIN,
                max = SettingsNumberInput.DFA_EMA_MAX,
                decimals = 2,
                suffix = null,
                compact = false
            )
            addView(createSettingsRow(
                service.getString(R.string.settings_dfa_ema_alpha),
                fieldDfaEmaAlpha!!.container
            ))
        }

        return ScrollView(service).apply {
            visibility = View.GONE
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
            addView(column)
        }
    }

    /**
     * Create the Chart tab content.
     * Contains zoom timeframe spinner.
     */
    private fun createChartContent(): View {
        val textColor = ContextCompat.getColor(service, R.color.text_primary)
        val rowSpacing = service.resources.getDimensionPixelSize(R.dimen.settings_row_spacing)
        val labelWidth = service.resources.getDimensionPixelSize(R.dimen.settings_label_width)

        fun createSettingsRow(labelText: String, control: View): LinearLayout {
            return LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing
                }

                val label = TextView(service).apply {
                    text = labelText
                    setTextColor(textColor)
                    layoutParams = LinearLayout.LayoutParams(labelWidth, LinearLayout.LayoutParams.WRAP_CONTENT)
                }
                addView(label)
                addView(control)
            }
        }

        return LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE

            fieldZoomTimeframe = createIntField(
                tabIndex = 7,
                value = state.chartZoomTimeframeMinutes,
                min = SettingsNumberInput.CHART_ZOOM_MIN,
                max = SettingsNumberInput.CHART_ZOOM_MAX,
                suffix = service.getString(R.string.settings_chart_zoom_timeframe_suffix),
                compact = false
            )
            addView(createSettingsRow(
                service.getString(R.string.settings_chart_zoom_timeframe),
                fieldZoomTimeframe!!.container
            ))

            val timeoutInput = createProfileInput(
                inputType = InputType.TYPE_CLASS_NUMBER,
                imeAction = EditorInfo.IME_ACTION_DONE,
                suffixText = service.getString(R.string.settings_hud_minimize_timeout_suffix)
            ) { field -> commitHudMinimizeTimeout(field) }
            editHudMinimizeTimeout = timeoutInput.edit
            timeoutInput.edit.setText(state.hudMinimizeTimeoutSeconds.toString())
            addView(createSettingsRow(
                service.getString(R.string.settings_hud_minimize_timeout),
                timeoutInput.view
            ))
            addView(TextView(service).apply {
                text = service.getString(R.string.settings_hud_minimize_timeout_hint)
                setTextColor(ContextCompat.getColor(service, R.color.text_label))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing / 2
                }
            })

            val hudButtonsHeader = TextView(service).apply {
                text = service.getString(R.string.settings_hud_buttons_subtitle)
                setTextColor(textColor)
                setTextSize(
                    TypedValue.COMPLEX_UNIT_PX,
                    service.resources.getDimension(R.dimen.dialog_section_title_size)
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing * 2
                }
            }
            addView(hudButtonsHeader)

            checkHudShowControllerButton = CheckBox(service).apply {
                text = service.getString(R.string.settings_hud_show_controller_button)
                setTextColor(textColor)
                isChecked = state.hudShowControllerButton
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing / 2
                }
                setOnCheckedChangeListener { _, _ -> previewHudOptionalButtons() }
            }
            addView(checkHudShowControllerButton)

            checkHudShowScreenshotButton = CheckBox(service).apply {
                text = service.getString(R.string.settings_hud_show_screenshot_button)
                setTextColor(textColor)
                isChecked = state.hudShowScreenshotButton
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing / 2
                }
                setOnCheckedChangeListener { _, _ -> previewHudOptionalButtons() }
            }
            addView(checkHudShowScreenshotButton)
        }
    }

    private fun commitHudMinimizeTimeout(field: EditText) {
        val parsed = HudMinimizeTimeout.parse(field.text.toString())
        if (parsed == null) {
            field.setText(state.hudMinimizeTimeoutSeconds.toString())
            Toast.makeText(
                service,
                R.string.toast_hud_minimize_timeout_invalid,
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        field.setText(parsed.toString())
    }

    private fun previewHudOptionalButtons() {
        listener?.onHudOptionalButtonsPreview(
            showScreenshot = checkHudShowScreenshotButton?.isChecked ?: state.hudShowScreenshotButton,
            showController = checkHudShowControllerButton?.isChecked ?: state.hudShowControllerButton
        )
    }

    /**
     * Create the FTMS tab content.
     * Contains checkboxes for BLE/DirCon read/control and device name fields.
     */
    private fun createFtmsContent(): View {
        val textColor = ContextCompat.getColor(service, R.color.text_primary)
        val rowSpacing = service.resources.getDimensionPixelSize(R.dimen.settings_row_spacing)
        val inputPadding = service.resources.getDimensionPixelSize(R.dimen.dialog_input_padding)

        // Helper to get default device name with suffix
        fun getDefaultDeviceName(suffix: String): String {
            val baseName = state.treadmillName.ifEmpty { service.getString(R.string.ftms_default_device_name) }
            return "$baseName $suffix"
        }

        return LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE

            // Description text
            val description = TextView(service).apply {
                text = service.getString(R.string.ftms_settings_description)
                setTextColor(textColor)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = rowSpacing
                }
            }
            addView(description)

            // ===== BLE Section =====
            val bleHeader = TextView(service).apply {
                text = service.getString(R.string.ftms_ble_section)
                setTextColor(textColor)
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, service.resources.getDimension(R.dimen.dialog_section_title_size))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing
                }
            }
            addView(bleHeader)

            // BLE Checkboxes row
            val bleCheckboxRow = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing / 2
                }
            }

            checkFtmsBleRead = CheckBox(service).apply {
                text = service.getString(R.string.ftms_broadcast)
                setTextColor(textColor)
                isChecked = state.ftmsBleReadEnabled
                setOnCheckedChangeListener { _, isChecked ->
                    // Enable control checkbox only if broadcast is enabled
                    checkFtmsBleControl?.isEnabled = isChecked
                    if (!isChecked) checkFtmsBleControl?.isChecked = false
                }
            }
            bleCheckboxRow.addView(checkFtmsBleRead)

            checkFtmsBleControl = CheckBox(service).apply {
                text = service.getString(R.string.ftms_control)
                setTextColor(textColor)
                isChecked = state.ftmsBleControlEnabled
                isEnabled = state.ftmsBleReadEnabled  // Only enabled if broadcast is on
            }
            bleCheckboxRow.addView(checkFtmsBleControl)

            addView(bleCheckboxRow)

            // BLE Device Name
            val bleNameLabel = TextView(service).apply {
                text = service.getString(R.string.ftms_device_name)
                setTextColor(textColor)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing / 2
                }
            }
            addView(bleNameLabel)

            editFtmsBleDeviceName = EditText(service).apply {
                inputType = InputType.TYPE_CLASS_TEXT
                setText(state.ftmsBleDeviceName)
                hint = service.getString(R.string.ftms_device_name_placeholder, getDefaultDeviceName("BLE"))
                setTextColor(textColor)
                setHintTextColor(ContextCompat.getColor(service, R.color.text_secondary))
                setBackgroundColor(ContextCompat.getColor(service, R.color.spinner_value_background))
                setPadding(inputPadding, inputPadding / 2, inputPadding, inputPadding / 2)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            addView(editFtmsBleDeviceName)

            // ===== DirCon Section =====
            val dirConHeader = TextView(service).apply {
                text = service.getString(R.string.ftms_dircon_section)
                setTextColor(textColor)
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, service.resources.getDimension(R.dimen.dialog_section_title_size))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing * 2
                }
            }
            addView(dirConHeader)

            // DirCon Checkboxes row
            val dirConCheckboxRow = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing / 2
                }
            }

            checkFtmsDirConRead = CheckBox(service).apply {
                text = service.getString(R.string.ftms_broadcast)
                setTextColor(textColor)
                isChecked = state.ftmsDirConReadEnabled
                setOnCheckedChangeListener { _, isChecked ->
                    // Enable control checkbox only if broadcast is enabled
                    checkFtmsDirConControl?.isEnabled = isChecked
                    if (!isChecked) checkFtmsDirConControl?.isChecked = false
                }
            }
            dirConCheckboxRow.addView(checkFtmsDirConRead)

            checkFtmsDirConControl = CheckBox(service).apply {
                text = service.getString(R.string.ftms_control)
                setTextColor(textColor)
                isChecked = state.ftmsDirConControlEnabled
                isEnabled = state.ftmsDirConReadEnabled  // Only enabled if broadcast is on
            }
            dirConCheckboxRow.addView(checkFtmsDirConControl)

            addView(dirConCheckboxRow)

            // DirCon Device Name
            val dirConNameLabel = TextView(service).apply {
                text = service.getString(R.string.ftms_device_name)
                setTextColor(textColor)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = rowSpacing / 2
                }
            }
            addView(dirConNameLabel)

            editFtmsDirConDeviceName = EditText(service).apply {
                inputType = InputType.TYPE_CLASS_TEXT
                setText(state.ftmsDirConDeviceName)
                hint = service.getString(R.string.ftms_device_name_placeholder, getDefaultDeviceName("DirCon"))
                setTextColor(textColor)
                setHintTextColor(ContextCompat.getColor(service, R.color.text_secondary))
                setBackgroundColor(ContextCompat.getColor(service, R.color.spinner_value_background))
                setPadding(inputPadding, inputPadding / 2, inputPadding, inputPadding / 2)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            addView(editFtmsDirConDeviceName)
        }
    }

    /**
     * Save current slider values to SharedPreferences and state.
     */
    private fun saveSettings(): Boolean {
        settingsDialogView?.let { OverlayHelper.hideSoftKeyboard(it) }
        dismissOverlayDropdowns()
        if (!validateBoundFields()) return false

        // Save username if changed (non-Guest only)
        editUsername?.let { field ->
            val activeProfile = ProfileManager.getActiveProfile(service)
            if (activeProfile.id != ProfileManager.GUEST_PROFILE_ID) {
                val newName = field.text.toString().trim().replace(Regex("[/\\\\:*?\"<>|]"), "_")
                if (newName.isNotBlank() && newName != activeProfile.name) {
                    val existing = ProfileManager.getAllProfiles(service)
                    val nameConflict = existing.any { it.id != activeProfile.id && it.name.equals(newName, ignoreCase = true) }
                    if (!nameConflict) {
                        ProfileManager.renameProfile(service, activeProfile.id, newName)
                        io.github.avikulin.thud.util.FileExportHelper.activeProfileSubfolder =
                            ProfileManager.downloadsSubfolder(newName)
                        Log.d(TAG, "Username saved: ${activeProfile.name} → $newName")
                    } else {
                        Log.w(TAG, "Username conflict: $newName already exists")
                        android.widget.Toast.makeText(service, R.string.toast_username_taken, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        // Save speed calibration from the slope/offset fields (kept in sync with the sliders)
        fieldSlope?.let { state.paceCoefficient = it.canonical }
            ?: sliderSlopeA?.getValue()?.let { a -> state.paceCoefficient = a }
        fieldOffset?.let { state.speedCalibrationB = it.canonical }
            ?: sliderOffsetB?.let { state.speedCalibrationB = canonicalInterceptKph() }
        state.speedCalibrationAuto = checkAutoCalibrate?.isChecked ?: state.speedCalibrationAuto
        fieldRunWindow?.let { state.speedCalibrationRunWindow = it.canonical.toInt() }
        dropdownDegree?.let { state.speedCalibrationDegree = currentDegree() }
        Log.d(TAG, "Speed calibration saved: a=${state.paceCoefficient}, b=${state.speedCalibrationB}, auto=${state.speedCalibrationAuto}, degree=${state.speedCalibrationDegree}, window=${state.speedCalibrationRunWindow}")

        dropdownInclineAdjustment?.let {
            state.inclineAdjustment = selectedDropdownValue(
                it, inclineAdjustmentOptions, state.inclineAdjustment
            )
            Log.d(TAG, "Incline adjustment saved: ${state.inclineAdjustment}%")
        }

        settingsInclinePowerSlider?.getValue()?.let { value ->
            state.inclinePowerCoefficient = value
            Log.d(TAG, "Incline power coefficient saved: ${state.inclinePowerCoefficient}")
        }

        // Save user profile from the text fields. Unreadable text keeps the
        // previous value; out-of-range text is clamped to the old spinner bounds.
        editWeight?.let { field ->
            draftWeightKg = UserProfileInput.parseWeightKg(
                field.text.toString(), draftUnitSystem, draftWeightKg
            )
            state.userWeightKg = draftWeightKg
        }
        editAge?.let { field ->
            state.userAge = UserProfileInput.parseAge(field.text.toString(), state.userAge)
        }
        state.userIsMale = selectedIsMale
        editHrRest?.let { field ->
            state.userHrRest = UserProfileInput.parseHeartRate(field.text.toString(), state.userHrRest)
        }
        editThresholdPace?.let { field ->
            val previous = state.thresholdPaceKph
            draftPaceKph = UserProfileInput.parsePaceKph(
                field.text.toString(), draftUnitSystem, draftPaceKph
            )
            if (draftPaceKph != previous) {
                Log.d(TAG, "Saving thresholdPace: text=${field.text} → kph=$draftPaceKph")
            }
            state.thresholdPaceKph = draftPaceKph
        }

        // Save LTHR and FTP from Zones tab
        fieldLthr?.let { state.userLthrBpm = it.canonical.toInt() }
        fieldFtp?.let { state.userFtpWatts = it.canonical.toInt() }

        // Save HR zones from slider (zone start percentages)
        settingsHrZoneSlider?.getZonesPercent()?.let { zones ->
            state.hrZone2StartPercent = zones[0]
            state.hrZone3StartPercent = zones[1]
            state.hrZone4StartPercent = zones[2]
            state.hrZone5StartPercent = zones[3]
        }

        // Save Power zones from slider (zone start percentages)
        settingsPowerZoneSlider?.getZonesPercent()?.let { zones ->
            state.powerZone2StartPercent = zones[0]
            state.powerZone3StartPercent = zones[1]
            state.powerZone4StartPercent = zones[2]
            state.powerZone5StartPercent = zones[3]
        }

        // Save VE thresholds from the 4-zone slider. Cancel never reaches here.
        settingsVeZoneSlider?.getVeThresholds()?.let { zones ->
            val ve = VentilationZones.coerceThresholds(zones[0], zones[1], zones[2])
            state.veZoneVt1 = ve.vt1
            state.veZoneVt2 = ve.vt2
            state.veZoneVo2Max = ve.vo2Max
        }

        // Recompute cached absolute zone boundaries from updated percentages/thresholds
        state.invalidateHrZoneCaches()
        state.invalidatePowerZoneCaches()

        fieldHrTrendWindow?.let { state.hrTrendWindowSeconds = it.canonical.toInt() }
        dropdownHrTrendThreshold?.let {
            state.hrTrendThreshold = selectedDropdownValue(
                it, hrTrendThresholdOptions, state.hrTrendThreshold
            )
        }
        fieldHrSettlingTime?.let { state.hrSettlingTimeSeconds = it.canonical.toInt() }
        fieldHrOutOfRangeHold?.let { state.hrOutOfRangeHoldSeconds = it.canonical.toInt() }
        fieldHrAdjCooldown?.let { state.hrMinTimeBetweenAdjSeconds = it.canonical.toInt() }
        fieldHrSpeedAdj?.let { state.hrSpeedAdjustmentKph = it.canonical }
        fieldHrSpeedUrgentAdj?.let { state.hrSpeedUrgentAdjustmentKph = it.canonical }
        dropdownHrInclineAdj?.let {
            state.hrInclineAdjustmentPercent = selectedDropdownValue(
                it, hrInclineAdjOptions, state.hrInclineAdjustmentPercent
            )
        }
        fieldHrInclineUrgentAdj?.let { state.hrInclineUrgentAdjustmentPercent = it.canonical }
        fieldHrUrgentThreshold?.let { state.hrUrgentAboveThresholdBpm = it.canonical.toInt() }
        fieldHrMaxSpeedAdj?.let { state.hrMaxSpeedAdjustmentKph = it.canonical }
        fieldHrMaxInclineAdj?.let { state.hrMaxInclineAdjustmentPercent = it.canonical }

        fieldPowerTrendWindow?.let { state.powerTrendWindowSeconds = it.canonical.toInt() }
        fieldPowerTrendThreshold?.let { state.powerTrendThreshold = it.canonical }
        fieldPowerSettlingTime?.let { state.powerSettlingTimeSeconds = it.canonical.toInt() }
        fieldPowerAdjCooldown?.let { state.powerMinTimeBetweenAdjSeconds = it.canonical.toInt() }
        fieldPowerSpeedAdj?.let { state.powerSpeedAdjustmentKph = it.canonical }
        fieldPowerSpeedUrgentAdj?.let { state.powerSpeedUrgentAdjustmentKph = it.canonical }
        dropdownPowerInclineAdj?.let {
            state.powerInclineAdjustmentPercent = selectedDropdownValue(
                it, powerInclineAdjOptions, state.powerInclineAdjustmentPercent
            )
        }
        fieldPowerInclineUrgentAdj?.let { state.powerInclineUrgentAdjustmentPercent = it.canonical }
        fieldPowerUrgentThreshold?.let { state.powerUrgentAboveThresholdWatts = it.canonical.toInt() }
        fieldPowerMaxSpeedAdj?.let { state.powerMaxSpeedAdjustmentKph = it.canonical }
        fieldPowerMaxInclineAdj?.let { state.powerMaxInclineAdjustmentPercent = it.canonical }

        // Save FIT Stryd speed setting
        state.fitUseStrydSpeed = checkFitUseStrydSpeed?.isChecked ?: state.fitUseStrydSpeed
        dropdownFitIncludeCourseGps?.let { dropdown ->
            state.fitIncludeCourseGpsDefault = dropdown.selectedIndex == 0
        }

        // Save Garmin Connect upload setting
        state.garminAutoUploadEnabled = checkGarminAutoUpload?.isChecked ?: state.garminAutoUploadEnabled

        // Save FIT Export device identification from text fields
        editFitManufacturer?.text?.toString()?.toIntOrNull()?.let { state.fitManufacturer = it }
        editFitProductId?.text?.toString()?.toIntOrNull()?.let { state.fitProductId = it }
        editFitDeviceSerial?.text?.toString()?.toLongOrNull()?.let { state.fitDeviceSerial = it }
        editFitSoftwareVersion?.text?.toString()?.toIntOrNull()?.let { state.fitSoftwareVersion = it }

        // Save calculated HR settings
        state.calcHrEnabled = checkCalcHrEnabled?.isChecked ?: state.calcHrEnabled
        fieldCalcHrEmaAlpha?.let { state.calcHrEmaAlpha = it.canonical }
        fieldCalcHrArtifactThreshold?.let { state.calcHrArtifactThreshold = it.canonical }
        dropdownCalcHrMedianWindow?.let {
            state.calcHrMedianWindow = calcHrMedianOptions.getOrElse(it.selectedIndex) {
                state.calcHrMedianWindow
            }
        }
        dropdownSensorIdleTimeout?.let {
            val options = SensorConnectionPolicy.IDLE_TIMEOUT_OPTIONS_MINUTES
            state.sensorIdleTimeoutMinutes = options.getOrElse(it.selectedIndex) {
                state.sensorIdleTimeoutMinutes
            }
        }

        fieldDfaWindowDuration?.let { state.dfaWindowDurationSec = it.canonical.toInt() }
        fieldDfaArtifactThreshold?.let { state.dfaArtifactThreshold = it.canonical }
        dropdownDfaMedianWindow?.let {
            state.dfaMedianWindow = dfaMedianOptions.getOrElse(it.selectedIndex) {
                state.dfaMedianWindow
            }
        }
        fieldDfaEmaAlpha?.let { state.dfaEmaAlpha = it.canonical }

        fieldZoomTimeframe?.let { state.chartZoomTimeframeMinutes = it.canonical.toInt() }

        // Save optional HUD button visibility
        state.hudShowControllerButton =
            checkHudShowControllerButton?.isChecked ?: state.hudShowControllerButton
        state.hudShowScreenshotButton =
            checkHudShowScreenshotButton?.isChecked ?: state.hudShowScreenshotButton
        editHudMinimizeTimeout?.let { field ->
            val parsed = HudMinimizeTimeout.parse(field.text.toString())
            if (parsed != null) {
                state.hudMinimizeTimeoutSeconds = parsed
            } else {
                field.setText(state.hudMinimizeTimeoutSeconds.toString())
                Toast.makeText(
                    service,
                    R.string.toast_hud_minimize_timeout_invalid,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        // Save FTMS settings from checkboxes and text fields
        state.ftmsBleReadEnabled = checkFtmsBleRead?.isChecked ?: false
        state.ftmsBleControlEnabled = checkFtmsBleControl?.isChecked ?: false
        state.ftmsDirConReadEnabled = checkFtmsDirConRead?.isChecked ?: false
        state.ftmsDirConControlEnabled = checkFtmsDirConControl?.isChecked ?: false
        state.ftmsBleDeviceName = editFtmsBleDeviceName?.text?.toString() ?: ""
        state.ftmsDirConDeviceName = editFtmsDirConDeviceName?.text?.toString() ?: ""

        // Apply the draft unit system only when saving. This does not command the belt.
        Units.current = draftUnitSystem

        prefs.edit {
            putString(PREF_UNIT_SYSTEM, draftUnitSystem.toPref())
            putFloat(PREF_PACE_COEFFICIENT, state.paceCoefficient.toFloat())
            putFloat(PREF_SPEED_CALIBRATION_B, state.speedCalibrationB.toFloat())
            putBoolean(PREF_SPEED_CALIBRATION_AUTO, state.speedCalibrationAuto)
            putInt(PREF_SPEED_CALIBRATION_RUN_WINDOW, state.speedCalibrationRunWindow)
            putInt(PREF_SPEED_CALIBRATION_DEGREE, state.speedCalibrationDegree)
            putFloat(PREF_SPEED_CALIBRATION_C0, state.speedCalibrationC0.toFloat())
            putFloat(PREF_SPEED_CALIBRATION_C1, state.speedCalibrationC1.toFloat())
            putFloat(PREF_SPEED_CALIBRATION_C2, state.speedCalibrationC2.toFloat())
            putFloat(PREF_SPEED_CALIBRATION_C3, state.speedCalibrationC3.toFloat())
            putFloat(PREF_SPEED_CALIBRATION_C4, state.speedCalibrationC4.toFloat())
            putFloat(PREF_SPEED_CALIBRATION_C5, state.speedCalibrationC5.toFloat())
            putFloat(PREF_CALIBRATION_INCLINE_MIN, state.calibrationInclineMinPercent.toFloat())
            putFloat(PREF_CALIBRATION_INCLINE_MAX, state.calibrationInclineMaxPercent.toFloat())
            putBoolean(PREF_FIT_USE_STRYD_SPEED, state.fitUseStrydSpeed)
            putBoolean(PREF_FIT_INCLUDE_COURSE_GPS, state.fitIncludeCourseGpsDefault)
            putFloat(PREF_INCLINE_ADJUSTMENT, state.inclineAdjustment.toFloat())
            putFloat(PREF_INCLINE_POWER_COEFFICIENT, state.inclinePowerCoefficient.toFloat())
            putFloat(PREF_USER_WEIGHT_KG, state.userWeightKg.toFloat())
            putInt(PREF_USER_AGE, state.userAge)
            putBoolean(PREF_USER_IS_MALE, state.userIsMale)
            putInt(PREF_USER_HR_REST, state.userHrRest)
            putFloat(PREF_THRESHOLD_PACE_KPH, state.thresholdPaceKph.toFloat())
            Log.d(TAG, "Persisted thresholdPaceKph=${state.thresholdPaceKph} to SharedPreferences")

            // LTHR, FTP, and zone percentages
            putInt(PREF_USER_LTHR_BPM, state.userLthrBpm)
            putInt(PREF_USER_FTP_WATTS, state.userFtpWatts)
            putFloat(PREF_HR_ZONE2_START_PERCENT, state.hrZone2StartPercent.toFloat())
            putFloat(PREF_HR_ZONE3_START_PERCENT, state.hrZone3StartPercent.toFloat())
            putFloat(PREF_HR_ZONE4_START_PERCENT, state.hrZone4StartPercent.toFloat())
            putFloat(PREF_HR_ZONE5_START_PERCENT, state.hrZone5StartPercent.toFloat())
            putFloat(PREF_POWER_ZONE2_START_PERCENT, state.powerZone2StartPercent.toFloat())
            putFloat(PREF_POWER_ZONE3_START_PERCENT, state.powerZone3StartPercent.toFloat())
            putFloat(PREF_POWER_ZONE4_START_PERCENT, state.powerZone4StartPercent.toFloat())
            putFloat(PREF_POWER_ZONE5_START_PERCENT, state.powerZone5StartPercent.toFloat())
            putFloat(PREF_VE_ZONE_VT1, state.veZoneVt1.toFloat())
            putFloat(PREF_VE_ZONE_VT2, state.veZoneVt2.toFloat())
            putFloat(PREF_VE_ZONE_VO2_MAX, state.veZoneVo2Max.toFloat())

            // HR auto-adjust parameters
            putInt(PREF_HR_TREND_WINDOW_SECONDS, state.hrTrendWindowSeconds)
            putFloat(PREF_HR_TREND_THRESHOLD, state.hrTrendThreshold.toFloat())
            putInt(PREF_HR_SETTLING_TIME_SECONDS, state.hrSettlingTimeSeconds)
            putInt(PREF_HR_OUT_OF_RANGE_HOLD_SECONDS, state.hrOutOfRangeHoldSeconds)
            putInt(PREF_HR_MIN_TIME_BETWEEN_ADJ_SECONDS, state.hrMinTimeBetweenAdjSeconds)
            putFloat(PREF_HR_SPEED_ADJUSTMENT_KPH, state.hrSpeedAdjustmentKph.toFloat())
            putFloat(PREF_HR_SPEED_URGENT_ADJUSTMENT_KPH, state.hrSpeedUrgentAdjustmentKph.toFloat())
            putFloat(PREF_HR_INCLINE_ADJUSTMENT_PERCENT, state.hrInclineAdjustmentPercent.toFloat())
            putFloat(PREF_HR_INCLINE_URGENT_ADJUSTMENT_PERCENT, state.hrInclineUrgentAdjustmentPercent.toFloat())
            putInt(PREF_HR_URGENT_ABOVE_THRESHOLD_BPM, state.hrUrgentAboveThresholdBpm)
            putFloat(PREF_HR_MAX_SPEED_ADJUSTMENT_KPH, state.hrMaxSpeedAdjustmentKph.toFloat())
            putFloat(PREF_HR_MAX_INCLINE_ADJUSTMENT_PERCENT, state.hrMaxInclineAdjustmentPercent.toFloat())

            // Power auto-adjust parameters
            putInt(PREF_POWER_TREND_WINDOW_SECONDS, state.powerTrendWindowSeconds)
            putFloat(PREF_POWER_TREND_THRESHOLD, state.powerTrendThreshold.toFloat())
            putInt(PREF_POWER_SETTLING_TIME_SECONDS, state.powerSettlingTimeSeconds)
            putInt(PREF_POWER_MIN_TIME_BETWEEN_ADJ_SECONDS, state.powerMinTimeBetweenAdjSeconds)
            putFloat(PREF_POWER_SPEED_ADJUSTMENT_KPH, state.powerSpeedAdjustmentKph.toFloat())
            putFloat(PREF_POWER_SPEED_URGENT_ADJUSTMENT_KPH, state.powerSpeedUrgentAdjustmentKph.toFloat())
            putFloat(PREF_POWER_INCLINE_ADJUSTMENT_PERCENT, state.powerInclineAdjustmentPercent.toFloat())
            putFloat(PREF_POWER_INCLINE_URGENT_ADJUSTMENT_PERCENT, state.powerInclineUrgentAdjustmentPercent.toFloat())
            putInt(PREF_POWER_URGENT_ABOVE_THRESHOLD_WATTS, state.powerUrgentAboveThresholdWatts)
            putFloat(PREF_POWER_MAX_SPEED_ADJUSTMENT_KPH, state.powerMaxSpeedAdjustmentKph.toFloat())
            putFloat(PREF_POWER_MAX_INCLINE_ADJUSTMENT_PERCENT, state.powerMaxInclineAdjustmentPercent.toFloat())

            // FIT Export device identification
            putInt(PREF_FIT_MANUFACTURER, state.fitManufacturer)
            putInt(PREF_FIT_PRODUCT_ID, state.fitProductId)
            putLong(PREF_FIT_DEVICE_SERIAL, state.fitDeviceSerial)
            putInt(PREF_FIT_SOFTWARE_VERSION, state.fitSoftwareVersion)

            // Garmin Connect upload
            putBoolean(PREF_GARMIN_AUTO_UPLOAD, state.garminAutoUploadEnabled)

            // Calculated HR settings
            putBoolean(PREF_CALC_HR_ENABLED, state.calcHrEnabled)
            putFloat(PREF_CALC_HR_EMA_ALPHA, state.calcHrEmaAlpha.toFloat())
            putFloat(PREF_CALC_HR_ARTIFACT_THRESHOLD, state.calcHrArtifactThreshold.toFloat())
            putInt(PREF_CALC_HR_MEDIAN_WINDOW, state.calcHrMedianWindow)

            // DFA alpha1 settings
            putInt(PREF_DFA_WINDOW_DURATION_SEC, state.dfaWindowDurationSec)
            putFloat(PREF_DFA_ARTIFACT_THRESHOLD, state.dfaArtifactThreshold.toFloat())
            putInt(PREF_DFA_MEDIAN_WINDOW, state.dfaMedianWindow)
            putFloat(PREF_DFA_EMA_ALPHA, state.dfaEmaAlpha.toFloat())

            // Chart settings
            putInt(PREF_CHART_ZOOM_TIMEFRAME_MINUTES, state.chartZoomTimeframeMinutes)
            putBoolean(PREF_HUD_SHOW_CONTROLLER_BUTTON, state.hudShowControllerButton)
            putBoolean(PREF_HUD_SHOW_SCREENSHOT_BUTTON, state.hudShowScreenshotButton)
            putInt(PREF_HUD_MINIMIZE_TIMEOUT_SECONDS, state.hudMinimizeTimeoutSeconds)
            putInt(PREF_SENSOR_IDLE_TIMEOUT_MINUTES, state.sensorIdleTimeoutMinutes)

            // FTMS Server settings
            putBoolean(PREF_FTMS_BLE_READ_ENABLED, state.ftmsBleReadEnabled)
            putBoolean(PREF_FTMS_BLE_CONTROL_ENABLED, state.ftmsBleControlEnabled)
            putBoolean(PREF_FTMS_DIRCON_READ_ENABLED, state.ftmsDirConReadEnabled)
            putBoolean(PREF_FTMS_DIRCON_CONTROL_ENABLED, state.ftmsDirConControlEnabled)
            putString(PREF_FTMS_BLE_DEVICE_NAME, state.ftmsBleDeviceName)
            putString(PREF_FTMS_DIRCON_DEVICE_NAME, state.ftmsDirConDeviceName)
        }
        Log.d(TAG, "HR zones saved: Z2>=${state.hrZone2StartPercent}%, Z3>=${state.hrZone3StartPercent}%, Z4>=${state.hrZone4StartPercent}%, Z5>=${state.hrZone5StartPercent}%")
        Log.d(TAG, "Power zones saved: Z2>=${state.powerZone2StartPercent}%, Z3>=${state.powerZone3StartPercent}%, Z4>=${state.powerZone4StartPercent}%, Z5>=${state.powerZone5StartPercent}%")
        Log.d(TAG, "VE zones saved: VT1=${state.veZoneVt1}, VT2=${state.veZoneVt2}, VO2 Max=${state.veZoneVo2Max}")

        listener?.onSettingsSaved()
        return true
    }

    /**
     * Update the Garmin login button text (e.g., after successful authentication).
     */
    fun updateGarminLoginButton(isLoggedIn: Boolean) {
        btnGarminLogin?.text = service.getString(
            if (isLoggedIn) R.string.garmin_logged_in else R.string.garmin_login
        )
    }

    /**
     * Remove the settings dialog from the window.
     */
    fun removeDialog() {
        dismissDeleteUserDialog()
        dismissOverlayDropdowns()
        settingsDialogView?.let {
            OverlayHelper.hideSoftKeyboard(it)
            try {
                windowManager.removeView(it)
            } catch (e: Exception) {
                Log.e(TAG, "Error removing settings dialog: ${e.message}")
            }
        }
        settingsDialogView = null
        // Cancel / close without save restores the last persisted HUD button visibility.
        listener?.onHudOptionalButtonsPreview(
            state.hudShowScreenshotButton,
            state.hudShowControllerButton
        )
        settingsInclinePowerSlider = null
        calibrationScope?.cancel()
        calibrationScope = null
        checkAutoCalibrate = null
        dropdownDegree = null
        fieldRunWindow = null
        calibrationChart = null
        sliderSlopeA = null
        sliderOffsetB = null
        fieldSlope = null
        fieldOffset = null
        tvCalibrationEquation = null
        tvCalibrationOffsetLabel = null
        cachedCalibrationPoints = emptyList()
        dropdownInclineAdjustment = null
        checkFitUseStrydSpeed = null
        dropdownFitIncludeCourseGps = null
        settingsHrZoneSlider = null
        settingsPowerZoneSlider = null
        settingsVeZoneSlider = null

        // Clean up tab-related references
        dynamicsContent = null
        treadmillContent = null
        zonesContent = null
        autoAdjustContent = null
        fitExportContent = null
        ftmsContent = null
        dfaAlpha1Content = null
        chartContent = null
        tabButtons.clear()

        // Clean up dynamics/user tab controls
        editUsername = null
        editWeight = null
        editAge = null
        editHrRest = null
        editThresholdPace = null
        weightSuffixView = null
        paceSuffixView = null
        buttonMale = null
        buttonFemale = null
        buttonMetric = null
        buttonImperial = null

        fieldLthr = null
        fieldFtp = null

        fieldHrTrendWindow = null
        dropdownHrTrendThreshold = null
        fieldHrSettlingTime = null
        fieldHrOutOfRangeHold = null
        fieldHrAdjCooldown = null
        fieldHrSpeedAdj = null
        fieldHrSpeedUrgentAdj = null
        dropdownHrInclineAdj = null
        fieldHrInclineUrgentAdj = null
        fieldHrUrgentThreshold = null
        fieldHrMaxSpeedAdj = null
        fieldHrMaxInclineAdj = null

        fieldPowerTrendWindow = null
        fieldPowerTrendThreshold = null
        fieldPowerSettlingTime = null
        fieldPowerAdjCooldown = null
        fieldPowerSpeedAdj = null
        fieldPowerSpeedUrgentAdj = null
        dropdownPowerInclineAdj = null
        fieldPowerInclineUrgentAdj = null
        fieldPowerUrgentThreshold = null
        fieldPowerMaxSpeedAdj = null
        fieldPowerMaxInclineAdj = null

        // Clean up FIT Export tab controls
        editFitManufacturer = null
        editFitProductId = null
        editFitDeviceSerial = null
        editFitSoftwareVersion = null
        checkGarminAutoUpload = null
        btnGarminLogin = null

        checkCalcHrEnabled = null
        fieldCalcHrEmaAlpha = null
        fieldCalcHrArtifactThreshold = null
        dropdownCalcHrMedianWindow = null
        dropdownSensorIdleTimeout = null

        fieldDfaWindowDuration = null
        fieldDfaArtifactThreshold = null
        dropdownDfaMedianWindow = null
        fieldDfaEmaAlpha = null

        fieldZoomTimeframe = null
        checkHudShowControllerButton = null
        checkHudShowScreenshotButton = null
        boundFields.clear()
        overlayDropdowns.clear()
        editHudMinimizeTimeout = null

        // Clean up FTMS tab controls
        checkFtmsBleRead = null
        checkFtmsBleControl = null
        checkFtmsDirConRead = null
        checkFtmsDirConControl = null
        editFtmsBleDeviceName = null
        editFtmsDirConDeviceName = null
    }

    /**
     * Save panel visibility state to preferences.
     */
    fun savePanelVisibility(chartVisible: Boolean, workoutPanelVisible: Boolean) {
        prefs.edit {
            putBoolean(PREF_CHART_VISIBLE, chartVisible)
            putBoolean(PREF_WORKOUT_PANEL_VISIBLE, workoutPanelVisible)
        }
    }

    /**
     * Get saved chart visibility preference.
     */
    fun getSavedChartVisible(): Boolean = prefs.getBoolean(PREF_CHART_VISIBLE, false)

    /**
     * Get saved workout panel visibility preference.
     */
    fun getSavedWorkoutPanelVisible(): Boolean = prefs.getBoolean(PREF_WORKOUT_PANEL_VISIBLE, false)
}
