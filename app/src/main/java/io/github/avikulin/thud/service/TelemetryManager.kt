package io.github.avikulin.thud.service

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import androidx.core.content.edit
import android.os.Looper
import android.util.Log
import com.ifit.glassos.workout.WorkoutState
import io.github.avikulin.thud.util.FanLevel
import io.github.avikulin.thud.util.InclineMapping
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Manages GlassOS connection lifecycle and telemetry callbacks.
 * Acts as a wrapper around GlassOsClient and implements TelemetryListener.
 */
class TelemetryManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val state: ServiceStateHolder
) : GlassOsClient.TelemetryListener {

    companion object {
        private const val TAG = "TelemetryManager"
    }

    /**
     * Callback interface for telemetry events.
     * Note: HR, distance, elevation, and calories are NOT provided by GlassOS.
     * - HR: handled by HrSensorManager (direct BLE to HR sensor)
     * - Distance/Elevation: calculated from adjusted speed in WorkoutRecorder
     */
    interface Listener {
        fun onConnectionEstablished(isReconnection: Boolean)
        fun onConnectionLost()
        fun onCertificatesNotFound(missingFiles: List<String>, certsDirectory: String)
        fun onTelemetryUpdated()
        fun onWorkoutStateChanged(workoutState: WorkoutState, previousState: WorkoutState)
        fun onSpeedUpdate(kph: Double)
        fun onInclineUpdate(percent: Double)
        fun onElapsedTimeUpdate(seconds: Int)
        fun onFanStateChanged(level: Int) {}

        /** Physical Start pressed. Do not start the belt here. */
        fun onManualStartRequested(workoutState: WorkoutState)

        /**
         * Connection is up and the free-run preload has finished.
         * A profile-gated start that was waiting on the restart can run now.
         */
        fun onTreadmillReady()

        /** HUD warning when GlassOS numbers are stale or the link is reconnecting. */
        fun onTelemetryLinkState(linkState: TelemetryFreshness.LinkState) {}
    }

    var listener: Listener? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var glassOsClient: GlassOsClient? = null
    private var currentWorkoutState = WorkoutState.WORKOUT_STATE_UNKNOWN
    private val prefs: SharedPreferences = context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
    private var hasEverConnected = false  // Tracks if this is initial connection vs reconnection
    private val freshness = TelemetryFreshness()
    @Volatile private var lastPublishedLinkState = TelemetryFreshness.LinkState.RECONNECTING

    /**
     * Get the GlassOS client instance.
     */
    fun getClient(): GlassOsClient? = glassOsClient

    /**
     * Check if connected to GlassOS.
     */
    fun isConnected(): Boolean = glassOsClient?.isConnected() == true

    /**
     * Start the connection to GlassOS (runs in background).
     */
    fun startConnection() {
        scope.launch(Dispatchers.IO) {
            connectAndSubscribe()
        }
    }

    /**
     * Main connection loop with auto-reconnect.
     */
    private suspend fun connectAndSubscribe() {
        while (state.isRunning) {
            try {
                Log.d(TAG, "Connecting to iFit GlassOS...")
                freshness.onDisconnected()
                publishLinkState(TelemetryFreshness.LinkState.RECONNECTING)
                listener?.onConnectionLost() // Show "connecting" status

                glassOsClient = GlassOsClient(context)
                glassOsClient?.setListener(this)

                if (glassOsClient?.connect() == true) {
                    val isReconnection = hasEverConnected
                    hasEverConnected = true
                    state.reconnectAttempts = 0
                    freshness.onConnected(System.currentTimeMillis())
                    Log.d(TAG, "Connection established (isReconnection=$isReconnection)")
                    listener?.onConnectionEstablished(isReconnection)

                    // Generate dynamic menu values from treadmill ranges
                    state.speedValues = ServiceStateHolder.generateSpeedValues(
                        glassOsClient?.minSpeedKph ?: 1.6,
                        glassOsClient?.maxSpeedKph ?: 20.0
                    )

                    // Effective incline = console incline - adjustment. Adjustment 0 is 1:1.
                    val treadmillMinIncline = glassOsClient?.minInclinePercent ?: -6.0
                    val treadmillMaxIncline = glassOsClient?.maxInclinePercent ?: 40.0
                    val effectiveMinIncline = InclineMapping.toEffective(treadmillMinIncline, state.inclineAdjustment)
                    val effectiveMaxIncline = InclineMapping.toEffective(treadmillMaxIncline, state.inclineAdjustment)

                    state.inclineValues = ServiceStateHolder.generateInclineValues(effectiveMinIncline, effectiveMaxIncline)
                    state.minSpeedKph = glassOsClient?.minSpeedKph ?: 1.6
                    state.maxSpeedKph = glassOsClient?.maxSpeedKph ?: 20.0
                    state.minInclinePercent = effectiveMinIncline
                    state.maxInclinePercent = effectiveMaxIncline
                    state.treadmillName = glassOsClient?.treadmillName ?: ""

                    // Save treadmill capabilities to SharedPreferences for workout editor
                    // Note: incline values are stored as EFFECTIVE incline (outdoor equivalent)
                    saveTreadmillCapabilities(
                        state.minSpeedKph, state.maxSpeedKph,
                        state.minInclinePercent, state.maxInclinePercent
                    )

                    Log.d(TAG, "Speed values: ${state.speedValues}")
                    Log.d(TAG, "Incline values: ${state.inclineValues}")

                    // Subscribe to all telemetry streams
                    glassOsClient?.subscribeToAll()

                    // Subscribe to console management (sleep/lockout auto-handling)
                    glassOsClient?.subscribeToConsoleManagement()

                    // One-shot fan read; ongoing updates come from FanStateChanged.
                    // QZ found repeated GetFanState polling slow, so we do not poll.
                    refreshFanLevel()

                    // Pre-load a free run workout so physical Start button works
                    preloadFreeRunWorkout()
                    mainHandler.post { listener?.onTreadmillReady() }

                    // HR auto-connect is now handled by HrSensorManager (direct BLE)

                    // Keep coroutine alive while connected. Stream death or stale
                    // running telemetry drops isConnected() so this loop can reconnect.
                    while (state.isRunning && glassOsClient?.isConnected() == true) {
                        delay(1000)
                        if (!monitorTelemetryHealth()) {
                            break
                        }
                    }
                } else {
                    throw Exception("Connection failed")
                }
            } catch (e: CertificatesNotFoundError) {
                // Certificate error - notify listener and stop trying to connect
                Log.e(TAG, "Certificates not found: ${e.missingFiles} in ${e.certsDirectory}")
                mainHandler.post {
                    listener?.onCertificatesNotFound(e.missingFiles, e.certsDirectory)
                }
                break  // Don't retry - user needs to install certificates
            } catch (e: Exception) {
                Log.e(TAG, "Connection error: ${e.message}")
                state.reconnectAttempts++

                if (state.maxReconnectAttempts != -1 && state.reconnectAttempts >= state.maxReconnectAttempts) {
                    listener?.onConnectionLost()
                    break
                }

                val delaySeconds = minOf(state.reconnectAttempts * 2, 30)
                delay(delaySeconds * 1000L)
            } finally {
                freshness.onDisconnected()
                glassOsClient?.disconnect()
            }
        }
    }

    /**
     * Disconnect from GlassOS.
     */
    fun disconnect() {
        glassOsClient?.disconnectFromConsole()
        glassOsClient?.disconnect()
    }

    /**
     * Save treadmill capabilities to SharedPreferences for use by workout editor.
     */
    private fun saveTreadmillCapabilities(minSpeedKph: Double, maxSpeedKph: Double,
                                          minIncline: Double, maxIncline: Double) {
        prefs.edit {
            putFloat(SettingsManager.PREF_TREADMILL_MIN_SPEED_KPH, minSpeedKph.toFloat())
            putFloat(SettingsManager.PREF_TREADMILL_MAX_SPEED_KPH, maxSpeedKph.toFloat())
            putFloat(SettingsManager.PREF_TREADMILL_MIN_INCLINE, minIncline.toFloat())
            putFloat(SettingsManager.PREF_TREADMILL_MAX_INCLINE, maxIncline.toFloat())
        }
        Log.d(TAG, "Saved treadmill capabilities: speed=$minSpeedKph-$maxSpeedKph kph, incline=$minIncline-$maxIncline%")
    }

    // ==================== Treadmill Control ====================

    // Tracks the last raw speed we commanded (via setSpeed or compensation)
    // to distinguish our own commands from physical button speed changes in onSpeedUpdate.
    @Volatile private var lastCommandedRawSpeed = 0.0
    private val fanCommandLock = Any()
    // Serializes speed/incline RPCs so a slow command cannot overlap a newer one.
    private val beltCommandLock = Any()

    /**
     * Set treadmill speed (adjusted speed, will be converted to treadmill speed).
     * Updates [ServiceStateHolder.targetAdjustedSpeedKph] for stable display/recording.
     */
    fun setTreadmillSpeed(adjustedKph: Double): Boolean {
        synchronized(beltCommandLock) {
            val rawIncline = state.currentRawInclinePercent
            val raw = state.adjustedToRawSpeed(adjustedKph, rawIncline)
            val lo = minOf(state.minSpeedKph, state.maxSpeedKph)
            val hi = maxOf(state.minSpeedKph, state.maxSpeedKph)
            // In-range commands are unchanged. Out-of-range commands stay inside the console min/max.
            val (adjusted, treadmillKph) = when {
                raw < lo -> Pair(state.rawToAdjustedSpeed(lo, rawIncline), lo)
                raw > hi -> Pair(state.rawToAdjustedSpeed(hi, rawIncline), hi)
                else -> Pair(adjustedKph, raw)
            }
            state.targetAdjustedSpeedKph = adjusted
            lastCommandedRawSpeed = treadmillKph
            val success = glassOsClient?.setSpeed(treadmillKph) ?: false
            Log.d(TAG, "Set speed: $adjusted kph (adjusted) -> $treadmillKph kph (treadmill): $success")
            return success
        }
    }

    /**
     * Set treadmill incline, compensating raw speed to maintain the same adjusted speed.
     *
     * When auto-calibration includes incline terms (C4, C5), changing incline shifts the
     * speed calibration curve. Without compensation, the same raw speed would produce a
     * different adjusted speed at the new incline — a phantom speed change.
     *
     * Sends incline FIRST, then compensated speed. The display uses [targetAdjustedSpeedKph]
     * (which doesn't change here), so transient telemetry mismatches are invisible to the user.
     *
     * @param effectivePercent Incline to show and target. With adjustment 0 this is the console percent.
     */
    fun setTreadmillIncline(effectivePercent: Double): Boolean {
        synchronized(beltCommandLock) {
            val rawMin = state.minInclinePercent + state.inclineAdjustment
            val rawMax = state.maxInclinePercent + state.inclineAdjustment
            val requested = InclineMapping.toConsole(effectivePercent, state.inclineAdjustment)
            val newTreadmillPercent = InclineMapping.clampToConsole(requested, rawMin, rawMax)
            val success = glassOsClient?.setIncline(newTreadmillPercent) ?: false
            if (success) {
                freshness.onInclineCommand(
                    commandedPercent = newTreadmillPercent,
                    currentPercent = state.currentRawInclinePercent,
                    nowMs = System.currentTimeMillis()
                )
            }
            compensateSpeedForInclineChange(newTreadmillPercent)
            Log.d(TAG, "Set incline: effective=$effectivePercent%, treadmill=$newTreadmillPercent%: $success")
            return success
        }
    }

    /**
     * Step the console fan. [up] true is FAN +, false is FAN -.
     * Commands go through GlassOS FanStateService; this is the only fan path.
     */
    fun adjustTreadmillFan(up: Boolean) {
        scope.launch(Dispatchers.IO) {
            synchronized(fanCommandLock) {
                val current = state.currentFanLevel
                val next = if (up) FanLevel.stepUp(current) else FanLevel.stepDown(current)
                setTreadmillFan(next)
            }
        }
    }

    fun setTreadmillFan(level: Int): Boolean {
        val success = glassOsClient?.setFanLevel(level) ?: false
        if (success) {
            applyFanLevel(level)
        }
        Log.d(TAG, "Set fan: $level: $success")
        return success
    }

    private fun refreshFanLevel() {
        val level = glassOsClient?.getFanLevel() ?: FanLevel.UNKNOWN
        applyFanLevel(level)
    }

    private fun applyFanLevel(level: Int) {
        if (state.currentFanLevel == level) return
        state.currentFanLevel = level
        mainHandler.post {
            listener?.onFanStateChanged(level)
        }
    }

    /**
     * If auto-calibration is active and the belt is running, re-send the raw speed
     * needed to maintain [targetAdjustedSpeedKph] at [newRawInclinePercent].
     *
     * Does NOT modify [targetAdjustedSpeedKph] — the target stays the same,
     * only the raw speed to achieve it changes with incline.
     *
     * Only called from [setTreadmillIncline] (software-initiated incline changes).
     * NOT called from onInclineUpdate — reacting to every telemetry tick during incline
     * transitions creates oscillation (incline bounces between old/new while motor adjusts).
     */
    private fun compensateSpeedForInclineChange(newRawInclinePercent: Double) {
        if (!state.speedCalibrationAuto) {
            Log.d(TAG, "Incline compensation SKIPPED: auto calibration disabled")
            return
        }
        if (state.targetAdjustedSpeedKph <= 0) {
            Log.d(TAG, "Incline compensation SKIPPED: targetAdjustedSpeed=${state.targetAdjustedSpeedKph}")
            return
        }

        val oldRawIncline = state.currentRawInclinePercent
        val newRawSpeedKph = state.adjustedToRawSpeed(state.targetAdjustedSpeedKph, newRawInclinePercent)
        val delta = kotlin.math.abs(newRawSpeedKph - state.currentSpeedKph)

        Log.d(TAG, "Incline compensation: target=${state.targetAdjustedSpeedKph} kph, " +
            "oldIncline=$oldRawIncline%, newIncline=$newRawInclinePercent%, " +
            "currentRaw=${state.currentSpeedKph}, newRaw=$newRawSpeedKph, delta=$delta")

        if (delta > 0.01) {
            val lo = minOf(state.minSpeedKph, state.maxSpeedKph)
            val hi = maxOf(state.minSpeedKph, state.maxSpeedKph)
            val clampedRaw = when {
                newRawSpeedKph < lo -> lo
                newRawSpeedKph > hi -> hi
                else -> newRawSpeedKph
            }
            lastCommandedRawSpeed = clampedRaw
            glassOsClient?.setSpeed(clampedRaw)
            Log.d(TAG, "Incline compensation APPLIED: raw speed ${state.currentSpeedKph} -> $clampedRaw kph " +
                "to maintain adjusted ${state.targetAdjustedSpeedKph} kph (incline -> $newRawInclinePercent%)")
        } else {
            Log.d(TAG, "Incline compensation NOT NEEDED: delta=$delta <= 0.01")
        }
    }

    /**
     * Pre-load a free run workout without starting it.
     * This enables the physical Start button to work.
     */
    fun preloadFreeRunWorkout(): Boolean {
        val success = glassOsClient?.preloadFreeRunWorkout() ?: false
        Log.d(TAG, "Preload free run workout: $success")
        return success
    }

    /**
     * Start the already-preloaded workout. Used for resume-adjacent physical
     * presses that are not a fresh start (the belt may already be running).
     */
    fun startPreloadedWorkout(): Boolean {
        val success = glassOsClient?.startPreloadedWorkout() ?: false
        Log.d(TAG, "Start preloaded workout: $success")
        return success
    }

    /**
     * Fresh start after a profile was confirmed. Tries the preloaded workout,
     * then a quick start if that preload is gone.
     */
    fun startFreshWorkout(): Boolean {
        val client = glassOsClient
        if (client == null) {
            Log.e(TAG, "startFreshWorkout: client is null")
            return false
        }
        if (client.startPreloadedWorkout()) {
            Log.d(TAG, "Fresh start used the preloaded workout")
            return true
        }
        Log.w(TAG, "Preloaded start failed — quick starting")
        val success = client.quickStartWorkout()
        Log.d(TAG, "Quick start fallback: $success")
        return success
    }

    /**
     * Resume a paused treadmill workout.
     */
    fun resumeTreadmill(): Boolean {
        val success = glassOsClient?.resumeWorkout() ?: false
        Log.d(TAG, "Resume treadmill: $success")
        return success
    }

    /**
     * Pause the treadmill workout (belt stops but workout continues).
     */
    fun pauseTreadmill(): Boolean {
        val success = glassOsClient?.pauseWorkout() ?: false
        Log.d(TAG, "Pause treadmill: $success")
        return success
    }

    /**
     * Stop the treadmill workout entirely (ends the session).
     */
    fun stopTreadmill(): Boolean {
        val success = glassOsClient?.stopWorkout() ?: false
        Log.d(TAG, "Stop treadmill: $success")
        return success
    }

    /**
     * Wait for the treadmill belt to be ready (state=RUNNING, speed > 0).
     */
    suspend fun waitForBeltReady(timeoutMs: Long = 5000): Boolean {
        val startTime = System.currentTimeMillis()
        val pollIntervalMs = 100L

        while (System.currentTimeMillis() - startTime < timeoutMs) {
            val workoutState = glassOsClient?.getWorkoutState()
            val speed = state.currentSpeedKph

            if (workoutState == WorkoutState.WORKOUT_STATE_RUNNING && speed > 0) {
                val elapsed = System.currentTimeMillis() - startTime
                Log.d(TAG, "Belt ready after ${elapsed}ms (state=$workoutState, speed=$speed kph)")
                return true
            }

            delay(pollIntervalMs)
        }

        Log.w(TAG, "Timeout waiting for belt to be ready after ${timeoutMs}ms")
        return false
    }

    /**
     * Ensure the treadmill is running (start/resume if needed).
     */
    suspend fun ensureTreadmillRunning(): Boolean {
        val workoutState = glassOsClient?.getWorkoutState()
        Log.d(TAG, "Ensuring treadmill running, current state: $workoutState")

        return when (workoutState) {
            WorkoutState.WORKOUT_STATE_PAUSED -> {
                Log.d(TAG, "Treadmill paused, resuming...")
                glassOsClient?.resumeWorkout()
                waitForBeltReady()
            }
            WorkoutState.WORKOUT_STATE_RUNNING -> {
                if (state.currentSpeedKph <= 0) {
                    Log.d(TAG, "Treadmill running but belt stopped, waiting...")
                    waitForBeltReady()
                } else {
                    Log.d(TAG, "Treadmill already running at ${state.currentSpeedKph} kph")
                    true
                }
            }
            else -> {
                Log.d(TAG, "Quick starting treadmill...")
                val success = glassOsClient?.quickStartWorkout() ?: false
                if (success) {
                    Log.d(TAG, "Quick start successful, waiting for belt...")
                    waitForBeltReady()
                } else {
                    Log.e(TAG, "Failed to quick start treadmill")
                    false
                }
            }
        }
    }

    // ==================== TelemetryListener Implementation ====================

    override fun onSpeedUpdate(kph: Double) {
        val rawChanged = kotlin.math.abs(kph - state.currentSpeedKph) > 0.001
        state.currentSpeedKph = kph

        if (kph <= 0) {
            // Belt stopped — clear target
            state.targetAdjustedSpeedKph = 0.0
        } else if (rawChanged && kotlin.math.abs(kph - lastCommandedRawSpeed) > 0.05) {
            // Raw speed changed to something we didn't command — physical button or external source.
            // Update target from telemetry so display reflects the new speed.
            state.targetAdjustedSpeedKph = state.rawToAdjustedSpeed(kph, state.currentRawInclinePercent)
            Log.d(TAG, "External speed change detected: raw=$kph, target=${state.targetAdjustedSpeedKph}")
        }

        listener?.onSpeedUpdate(kph)
        listener?.onTelemetryUpdated()
    }

    override fun onInclineUpdate(percent: Double) {
        freshness.onInclineReading(System.currentTimeMillis())
        // adjustment 0: the console percent is stored unchanged.
        val effectivePercent = InclineMapping.toEffective(percent, state.inclineAdjustment)
        state.currentInclinePercent = effectivePercent
        listener?.onInclineUpdate(effectivePercent)
        listener?.onTelemetryUpdated()
    }

    override fun onElapsedTimeUpdate(seconds: Int) {
        state.currentElapsedSeconds = seconds
        listener?.onElapsedTimeUpdate(seconds)
    }

    override fun onConnectionStateChanged(connected: Boolean, message: String) {
        Log.d(TAG, "Connection state: $connected - $message")
        // Note: onConnectionEstablished is called from connectAndSubscribe() with reconnection tracking
        // Only handle disconnection here
        if (!connected) {
            mainHandler.post {
                listener?.onConnectionLost()
            }
        }
    }

    override fun onError(error: String) {
        Log.e(TAG, "Error: $error")
    }

    override fun onTelemetryHeartbeat() {
        freshness.onHeartbeat(System.currentTimeMillis())
        val status = freshness.evaluate(System.currentTimeMillis(), beltActivity())
        if (status == TelemetryFreshness.LinkState.LIVE) {
            publishLinkState(status)
        }
    }

    override fun onCriticalStreamEnded(stream: String, error: String?) {
        Log.e(TAG, "Critical GlassOS stream ended: $stream ${error ?: ""}")
        freshness.onCriticalStreamEnded()
        publishLinkState(TelemetryFreshness.LinkState.STALE)
    }

    override fun onWorkoutStateChanged(workoutState: WorkoutState) {
        Log.d(TAG, "Workout state changed: $workoutState")
        val previousState = currentWorkoutState
        currentWorkoutState = workoutState
        listener?.onWorkoutStateChanged(workoutState, previousState)
    }

    override fun onManualStartRequested(workoutState: WorkoutState) {
        Log.d(TAG, "Manual start requested (physical Start button), state=$workoutState")
        mainHandler.post {
            listener?.onManualStartRequested(workoutState)
        }
    }

    override fun onFanStateUpdate(level: Int) {
        applyFanLevel(level)
    }

    /**
     * One-second health tick. Returns false when the wait loop should drop the
     * channel and reconnect. Read-only GetSpeed/GetIncline/GetElapsedTime polls
     * never command the belt.
     */
    private fun monitorTelemetryHealth(): Boolean {
        val now = System.currentTimeMillis()
        val belt = beltActivity()
        if (freshness.needsHealthPoll(now, belt) || freshness.inclineNeedsReadback(now)) {
            if (refreshTelemetryFromReads()) {
                freshness.onHeartbeat(System.currentTimeMillis())
            } else {
                Log.w(TAG, "GlassOS health poll failed; treating telemetry as stale")
                freshness.onCriticalStreamEnded()
            }
        }

        val status = freshness.evaluate(System.currentTimeMillis(), belt)
        publishLinkState(status)
        if (freshness.shouldReconnect(status)) {
            Log.w(TAG, "Telemetry stale; leaving wait loop to reconnect")
            return false
        }
        return glassOsClient?.isConnected() == true
    }

    private fun refreshTelemetryFromReads(): Boolean {
        val client = glassOsClient ?: return false
        val speed = client.getSpeedKph()
        val incline = client.getInclinePercent()
        val elapsed = client.getElapsedSeconds()
        if (speed == null || incline == null) {
            return false
        }
        client.applySpeedSample(speed)
        client.applyInclineSample(incline)
        if (elapsed != null) client.applyElapsedSample(elapsed)
        Log.d(TAG, "Health poll: speed=$speed incline=$incline elapsed=$elapsed")
        return true
    }

    private fun beltActivity(): TelemetryFreshness.BeltActivity {
        return when (state.treadmillWorkoutState) {
            WorkoutState.WORKOUT_STATE_RUNNING -> TelemetryFreshness.BeltActivity.RUNNING
            WorkoutState.WORKOUT_STATE_PAUSED -> TelemetryFreshness.BeltActivity.PAUSED
            else -> TelemetryFreshness.BeltActivity.IDLE
        }
    }

    private fun publishLinkState(status: TelemetryFreshness.LinkState) {
        if (status == lastPublishedLinkState) return
        lastPublishedLinkState = status
        mainHandler.post {
            listener?.onTelemetryLinkState(status)
        }
    }
}
