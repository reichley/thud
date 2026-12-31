package io.github.avikulin.thud.service

import android.content.Context
import android.util.Log
import com.ifit.glassos.activitylog.ActivityLogMetadata
import com.ifit.glassos.activitylog.ActivityLogOrigin
import com.ifit.glassos.activitylog.ActivityLogType
import com.ifit.glassos.console.*
import com.ifit.glassos.console.idlelockout.*
import com.ifit.glassos.console.sleep.*
import com.ifit.glassos.settings.FanState
import com.ifit.glassos.settings.FanStateMessage
import com.ifit.glassos.settings.FanStateServiceGrpc
import com.ifit.glassos.util.BooleanResponse
import com.ifit.glassos.util.Empty
import com.ifit.glassos.workout.*
import com.ifit.glassos.workout.data.ItemType
import com.ifit.glassos.workout.data.WorkoutSegmentDescriptor
import io.github.avikulin.thud.util.FanLevel
import io.grpc.CallOptions
import io.grpc.Channel
import io.grpc.ClientCall
import io.grpc.ClientInterceptor
import io.grpc.ForwardingClientCall
import io.grpc.ManagedChannel
import io.grpc.Metadata
import io.grpc.MethodDescriptor
import io.grpc.okhttp.OkHttpChannelBuilder
import io.grpc.stub.StreamObserver
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.security.KeyFactory
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory

/**
 * Exception thrown when mTLS certificates are not found on the device.
 */
class CertificatesNotFoundError(
    val missingFiles: List<String>,
    val certsDirectory: String
) : Exception("mTLS certificates not found in $certsDirectory")

/**
 * gRPC client for iFit GlassOS Platform Service.
 * Connects to the local gRPC server running on port 54321.
 * Uses mTLS (mutual TLS) authentication with certificates from device storage.
 */
class GlassOsClient(
    private val context: Context,
    private val host: String = "127.0.0.1",
    private val port: Int = 54321
) {
    companion object {
        private const val TAG = "GlassOsClient"
        private const val CERTS_SUBDIR = "certs"
        private const val CA_CERT_FILE = "ca.crt"
        private const val CLIENT_CERT_FILE = "client.crt"
        private const val CLIENT_KEY_FILE = "client.key"

        // Client ID for gRPC authorization - must match the iFit app package name
        private const val CLIENT_ID = "com.ifit.rivendell"

        // Metadata key for client_id header
        private val CLIENT_ID_KEY: Metadata.Key<String> =
            Metadata.Key.of("client_id", Metadata.ASCII_STRING_MARSHALLER)

        fun getCertsDirectory(context: Context): File {
            val externalFilesDir = context.getExternalFilesDir(null)
                ?: throw IllegalStateException("External files directory not available")
            val certsDir = File(externalFilesDir, CERTS_SUBDIR)
            // Create directory if it doesn't exist (simplifies setup - users can just push certs)
            if (!certsDir.exists()) {
                certsDir.mkdirs()
            }
            return certsDir
        }

        fun getMissingCertificates(context: Context): List<String> {
            val certsDir = getCertsDirectory(context)
            val requiredFiles = listOf(CA_CERT_FILE, CLIENT_CERT_FILE, CLIENT_KEY_FILE)
            return requiredFiles.filter { !File(certsDir, it).exists() }
        }

        fun areCertificatesInstalled(context: Context): Boolean = getMissingCertificates(context).isEmpty()
    }

    /**
     * Interceptor that adds client_id metadata header to all gRPC calls.
     * Required for authorization with GlassOS service.
     */
    private inner class ClientIdInterceptor : ClientInterceptor {
        override fun <ReqT, RespT> interceptCall(
            method: MethodDescriptor<ReqT, RespT>,
            callOptions: CallOptions,
            next: Channel
        ): ClientCall<ReqT, RespT> {
            return object : ForwardingClientCall.SimpleForwardingClientCall<ReqT, RespT>(
                next.newCall(method, callOptions)
            ) {
                override fun start(responseListener: Listener<RespT>, headers: Metadata) {
                    headers.put(CLIENT_ID_KEY, CLIENT_ID)
                    Log.d(TAG, "Adding client_id header: $CLIENT_ID for ${method.fullMethodName}")
                    super.start(responseListener, headers)
                }
            }
        }
    }

    private var channel: ManagedChannel? = null

    /**
     * Creates an SSLContext configured for mTLS authentication.
     * Loads CA certificate, client certificate, and private key from device storage.
     * @throws CertificatesNotFoundError if certificates are not installed
     */
    private fun createMtlsContext(): SSLContext {
        // Check for missing certificates
        val missingCerts = getMissingCertificates(context)
        if (missingCerts.isNotEmpty()) {
            val certsDir = getCertsDirectory(context)
            Log.e(TAG, "Missing certificates in ${certsDir.absolutePath}: $missingCerts")
            throw CertificatesNotFoundError(missingCerts, certsDir.absolutePath)
        }

        val certsDir = getCertsDirectory(context)
        val certificateFactory = CertificateFactory.getInstance("X.509")

        // Load CA certificate for trust
        val caCert = FileInputStream(File(certsDir, CA_CERT_FILE)).use { inputStream ->
            certificateFactory.generateCertificate(BufferedInputStream(inputStream)) as X509Certificate
        }
        Log.d(TAG, "Loaded CA cert: ${caCert.subjectDN}")

        // Create TrustManagerFactory with CA cert
        val trustStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("ca", caCert)
        }
        val trustManagerFactory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(trustStore)
        }

        // Load client certificate
        val clientCert = FileInputStream(File(certsDir, CLIENT_CERT_FILE)).use { inputStream ->
            certificateFactory.generateCertificate(BufferedInputStream(inputStream)) as X509Certificate
        }
        Log.d(TAG, "Loaded client cert: ${clientCert.subjectDN}")

        // Load private key
        val privateKey = FileInputStream(File(certsDir, CLIENT_KEY_FILE)).use { inputStream ->
            val keyPem = inputStream.bufferedReader().readText()
            val keyBase64 = keyPem
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replace("\\s".toRegex(), "")
            val keyBytes = Base64.getDecoder().decode(keyBase64)
            val keySpec = PKCS8EncodedKeySpec(keyBytes)
            KeyFactory.getInstance("RSA").generatePrivate(keySpec)
        }
        Log.d(TAG, "Loaded private key")

        // Create KeyManagerFactory with client cert and key
        val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry("client", privateKey, charArrayOf(), arrayOf(clientCert))
        }
        val keyManagerFactory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(keyStore, charArrayOf())
        }

        // Create SSLContext with both trust and key managers
        return SSLContext.getInstance("TLS").apply {
            init(keyManagerFactory.keyManagers, trustManagerFactory.trustManagers, null)
        }
    }

    private var speedStub: SpeedServiceGrpc.SpeedServiceStub? = null
    private var inclineStub: InclineServiceGrpc.InclineServiceStub? = null
    private var elapsedTimeStub: ElapsedTimeServiceGrpc.ElapsedTimeServiceStub? = null
    private var workoutStub: WorkoutServiceGrpc.WorkoutServiceStub? = null

    // Blocking stubs for one-off calls
    private var speedBlockingStub: SpeedServiceGrpc.SpeedServiceBlockingStub? = null
    private var inclineBlockingStub: InclineServiceGrpc.InclineServiceBlockingStub? = null
    private var elapsedTimeBlockingStub: ElapsedTimeServiceGrpc.ElapsedTimeServiceBlockingStub? = null
    private var workoutBlockingStub: WorkoutServiceGrpc.WorkoutServiceBlockingStub? = null
    private var consoleBlockingStub: ConsoleServiceGrpc.ConsoleServiceBlockingStub? = null
    private var programmedWorkoutStub: ProgrammedWorkoutSessionServiceGrpc.ProgrammedWorkoutSessionServiceBlockingStub? = null
    private var sleepStateBlockingStub: SleepStateServiceGrpc.SleepStateServiceBlockingStub? = null
    private var idleLockoutBlockingStub: IdleModeLockoutServiceGrpc.IdleModeLockoutServiceBlockingStub? = null
    private var fanBlockingStub: FanStateServiceGrpc.FanStateServiceBlockingStub? = null

    // Async stubs for console state monitoring
    private var consoleStub: ConsoleServiceGrpc.ConsoleServiceStub? = null
    private var sleepStateStub: SleepStateServiceGrpc.SleepStateServiceStub? = null
    private var idleLockoutStub: IdleModeLockoutServiceGrpc.IdleModeLockoutServiceStub? = null
    private var fanStub: FanStateServiceGrpc.FanStateServiceStub? = null

    // Async stub for ProgrammedWorkoutSessionService (manual start subscription)
    private var programmedWorkoutAsyncStub: ProgrammedWorkoutSessionServiceGrpc.ProgrammedWorkoutSessionServiceStub? = null

    // Console state tracking
    private var currentConsoleState: ConsoleState = ConsoleState.CONSOLE_STATE_UNKNOWN
    private var currentSleepState: SleepState = SleepState.SLEEP_STATE_UNKNOWN
    private var currentLockoutState: IdleModeLockoutState = IdleModeLockoutState.LOCK_STATE_UNKNOWN

    // Cached console info (min/max ranges)
    var minSpeedKph: Double = 1.6  // Default ~1 mph
        private set
    var maxSpeedKph: Double = 20.0
        private set
    var minInclinePercent: Double = -6.0
        private set
    var maxInclinePercent: Double = 40.0
        private set
    var treadmillName: String = ""  // From ConsoleInfo.name
        private set

    interface TelemetryListener {
        fun onSpeedUpdate(kph: Double)
        fun onInclineUpdate(percent: Double)
        fun onElapsedTimeUpdate(seconds: Int)
        fun onWorkoutStateChanged(state: WorkoutState)
        fun onConnectionStateChanged(connected: Boolean, message: String)
        fun onError(error: String)
        /**
         * Physical Start was pressed. [workoutState] is the treadmill state at
         * that moment. The listener decides resume vs fresh start. This method
         * must not start the belt itself — a fresh start waits for a profile.
         */
        fun onManualStartRequested(workoutState: WorkoutState) {}
        fun onFanStateUpdate(level: Int) {}
        /** Any telemetry sample, including unchanged values used as a heartbeat. */
        fun onTelemetryHeartbeat() {}
        /** Speed, incline, elapsed time, workout state, or manual-start stream ended. */
        fun onCriticalStreamEnded(stream: String, error: String?) {}
    }

    private var listener: TelemetryListener? = null

    // Cached last values to avoid flooding with unchanged updates
    private var lastSpeedKph: Double = Double.NaN
    private var lastInclinePercent: Double = Double.NaN
    private var lastElapsedSeconds: Int = -1
    private var lastWorkoutState: WorkoutState = WorkoutState.WORKOUT_STATE_UNKNOWN
    private val closing = AtomicBoolean(false)
    private val criticalStreamsHealthy = AtomicBoolean(true)

    fun setListener(listener: TelemetryListener) {
        this.listener = listener
    }

    /**
     * Connect to GlassOS service.
     * @throws CertificatesNotFoundError if mTLS certificates are not installed
     */
    fun connect(): Boolean {
        return try {
            Log.d(TAG, "Connecting to GlassOS at $host:$port with mTLS")

            // Create SSLContext with mTLS certificates
            val sslContext = createMtlsContext()

            // Use OkHttp channel with mTLS and client_id interceptor
            channel = OkHttpChannelBuilder
                .forAddress(host, port)
                .sslSocketFactory(sslContext.socketFactory)
                .hostnameVerifier { _, _ -> true } // Allow localhost
                .intercept(ClientIdInterceptor())
                .build()

            // Create async stubs for streaming
            closing.set(false)
            criticalStreamsHealthy.set(true)
            resetTelemetryCaches()

            speedStub = SpeedServiceGrpc.newStub(channel)
            inclineStub = InclineServiceGrpc.newStub(channel)
            elapsedTimeStub = ElapsedTimeServiceGrpc.newStub(channel)
            workoutStub = WorkoutServiceGrpc.newStub(channel)

            // Create blocking stubs for control commands
            speedBlockingStub = SpeedServiceGrpc.newBlockingStub(channel)
            inclineBlockingStub = InclineServiceGrpc.newBlockingStub(channel)
            elapsedTimeBlockingStub = ElapsedTimeServiceGrpc.newBlockingStub(channel)
            workoutBlockingStub = WorkoutServiceGrpc.newBlockingStub(channel)
            consoleBlockingStub = ConsoleServiceGrpc.newBlockingStub(channel)
            programmedWorkoutStub = ProgrammedWorkoutSessionServiceGrpc.newBlockingStub(channel)
            sleepStateBlockingStub = SleepStateServiceGrpc.newBlockingStub(channel)
            idleLockoutBlockingStub = IdleModeLockoutServiceGrpc.newBlockingStub(channel)
            fanBlockingStub = FanStateServiceGrpc.newBlockingStub(channel)

            // Create async stubs for console state monitoring
            consoleStub = ConsoleServiceGrpc.newStub(channel)
            sleepStateStub = SleepStateServiceGrpc.newStub(channel)
            idleLockoutStub = IdleModeLockoutServiceGrpc.newStub(channel)
            fanStub = FanStateServiceGrpc.newStub(channel)

            // Create async stub for ProgrammedWorkoutSessionService (manual start subscription)
            programmedWorkoutAsyncStub = ProgrammedWorkoutSessionServiceGrpc.newStub(channel)

            // Connect to the console (critical for proper operation)
            connectToConsole()

            // Query console info for min/max ranges
            queryConsoleInfo()

            // Ensure console is awake and unlocked
            ensureConsoleReady()

            listener?.onConnectionStateChanged(true, "Connected to GlassOS")
            Log.d(TAG, "Connected successfully")
            true
        } catch (e: CertificatesNotFoundError) {
            // Re-throw certificate errors so TelemetryManager can handle them
            Log.e(TAG, "Certificates not found: ${e.missingFiles}")
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Connection failed: ${e.message}")
            listener?.onConnectionStateChanged(false, "Connection failed: ${e.message}")
            false
        }
    }

    fun disconnect() {
        closing.set(true)
        criticalStreamsHealthy.set(false)
        try {
            channel?.shutdown()?.awaitTermination(5, TimeUnit.SECONDS)
            channel = null
            listener?.onConnectionStateChanged(false, "Disconnected")
            Log.d(TAG, "Disconnected")
        } catch (e: Exception) {
            Log.e(TAG, "Error disconnecting: ${e.message}")
        }
    }

    fun isConnected(): Boolean {
        val current = channel ?: return false
        return !current.isShutdown && !current.isTerminated && criticalStreamsHealthy.get()
    }

    // ==================== Telemetry Subscriptions ====================

    fun subscribeToSpeed() {
        val empty = Empty.getDefaultInstance()
        speedStub?.speedSubscription(empty, criticalObserver("Speed") { value: SpeedMetric ->
            if (value.lastKph != lastSpeedKph) {
                lastSpeedKph = value.lastKph
                Log.d(TAG, "Speed update: ${value.lastKph} KPH")
                listener?.onSpeedUpdate(value.lastKph)
            }
        })
    }

    fun subscribeToIncline() {
        val empty = Empty.getDefaultInstance()
        inclineStub?.inclineSubscription(empty, criticalObserver("Incline") { value: InclineMetric ->
            if (value.lastInclinePercent != lastInclinePercent) {
                lastInclinePercent = value.lastInclinePercent
                Log.d(TAG, "Incline update: ${value.lastInclinePercent}%")
                listener?.onInclineUpdate(value.lastInclinePercent)
            }
        })
    }

    fun subscribeToElapsedTime() {
        val empty = Empty.getDefaultInstance()
        elapsedTimeStub?.elapsedTimeSubscription(empty, criticalObserver("ElapsedTime") { value: ElapsedTimeMetric ->
            if (value.elapsedSeconds != lastElapsedSeconds) {
                lastElapsedSeconds = value.elapsedSeconds
                Log.d(TAG, "Elapsed time update: ${value.elapsedSeconds}s")
                listener?.onElapsedTimeUpdate(value.elapsedSeconds)
            }
        })
    }

    fun subscribeToWorkoutState() {
        val empty = Empty.getDefaultInstance()
        workoutStub?.workoutStateChanged(empty, criticalObserver("WorkoutState") { value: WorkoutStateMessage ->
            val newState = value.workoutState
            // Allow IDLE state through even if duplicate (handles Stop pressed while stopped)
            val isStopWhileStopped = newState == WorkoutState.WORKOUT_STATE_IDLE &&
                    lastWorkoutState == WorkoutState.WORKOUT_STATE_IDLE
            if (newState != lastWorkoutState || isStopWhileStopped) {
                lastWorkoutState = newState
                Log.d(TAG, "Workout state changed: $newState${if (isStopWhileStopped) " (stop while stopped)" else ""}")
                listener?.onWorkoutStateChanged(newState)
            }
        })
    }

    /**
     * Subscribe to manual start requests (physical Start button presses).
     * GlassOS only notifies us. Resume vs start is decided by the listener so a
     * fresh start can wait for a profile before the belt moves.
     */
    fun subscribeToManualStart() {
        val empty = Empty.getDefaultInstance()
        programmedWorkoutAsyncStub?.manualStartRequestedSubscription(empty, criticalObserver("ManualStart") { value: BooleanResponse ->
            if (value.value) {
                Log.d(TAG, "Manual start requested (physical Start button pressed)")
                val currentState = try {
                    workoutBlockingStub?.getWorkoutState(empty)?.workoutState
                        ?: WorkoutState.WORKOUT_STATE_UNKNOWN
                } catch (e: Exception) {
                    Log.e(TAG, "Manual start: state read failed: ${e.message}")
                    WorkoutState.WORKOUT_STATE_UNKNOWN
                }
                listener?.onManualStartRequested(currentState)
            }
        })
    }

    fun subscribeToAll() {
        resetTelemetryCaches()
        subscribeToSpeed()
        subscribeToIncline()
        subscribeToElapsedTime()
        subscribeToWorkoutState()
        subscribeToManualStart()
        subscribeToFanState()
    }

    /**
     * Read-only speed snapshot. Used when the speed stream goes quiet.
     * Does not command the belt.
     */
    fun getSpeedKph(): Double? {
        return try {
            val empty = Empty.getDefaultInstance()
            speedBlockingStub?.getSpeed(empty)?.lastKph
        } catch (e: Exception) {
            Log.e(TAG, "GetSpeed failed: ${e.message}")
            null
        }
    }

    /**
     * Read-only incline snapshot. Used after SetIncline if the stream stays quiet.
     * Does not command the belt.
     */
    fun getInclinePercent(): Double? {
        return try {
            val empty = Empty.getDefaultInstance()
            inclineBlockingStub?.getIncline(empty)?.lastInclinePercent
        } catch (e: Exception) {
            Log.e(TAG, "GetIncline failed: ${e.message}")
            null
        }
    }

    /**
     * Read-only elapsed-time snapshot. Used when a running belt stops ticking.
     * Does not command the belt.
     */
    fun getElapsedSeconds(): Int? {
        return try {
            val empty = Empty.getDefaultInstance()
            elapsedTimeBlockingStub?.getElapsedTime(empty)?.elapsedSeconds
        } catch (e: Exception) {
            Log.e(TAG, "GetElapsedTime failed: ${e.message}")
            null
        }
    }

    /**
     * Apply a polled speed sample through the same path as the stream.
     */
    fun applySpeedSample(kph: Double) {
        lastSpeedKph = kph
        listener?.onTelemetryHeartbeat()
        listener?.onSpeedUpdate(kph)
    }

    fun applyInclineSample(percent: Double) {
        lastInclinePercent = percent
        listener?.onTelemetryHeartbeat()
        listener?.onInclineUpdate(percent)
    }

    fun applyElapsedSample(seconds: Int) {
        lastElapsedSeconds = seconds
        listener?.onTelemetryHeartbeat()
        listener?.onElapsedTimeUpdate(seconds)
    }

    // ==================== Control Commands ====================

    fun setSpeed(kph: Double): Boolean {
        return try {
            val request = SpeedRequest.newBuilder().setKph(kph).build()
            val result = speedBlockingStub?.let { GlassOsCommandDeadlines.apply(it) }?.setSpeed(request)
            val success = result?.hasSuccess() == true && result.success
            Log.d(TAG, "SetSpeed($kph): $success")
            success
        } catch (e: Exception) {
            logCommandFailure("SetSpeed", e)
            false
        }
    }

    fun setIncline(percent: Double): Boolean {
        return try {
            val request = InclineRequest.newBuilder().setPercent(percent).build()
            val result = inclineBlockingStub?.let { GlassOsCommandDeadlines.apply(it) }?.setIncline(request)
            val success = result?.hasSuccess() == true && result.success
            Log.d(TAG, "SetIncline($percent): $success")
            success
        } catch (e: Exception) {
            logCommandFailure("SetIncline", e)
            false
        }
    }

    private fun logCommandFailure(command: String, error: Exception) {
        if (GlassOsCommandDeadlines.isTimeout(error)) {
            Log.e(TAG, "$command timed out after ${GlassOsCommandDeadlines.COMMAND_DEADLINE_SECONDS}s")
        } else {
            Log.e(TAG, "$command failed: ${error.message}")
        }
        listener?.onError("$command: ${error.message}")
    }

    fun getFanLevel(): Int {
        return try {
            val empty = Empty.getDefaultInstance()
            val response = fanBlockingStub?.getFanState(empty)
            val level = fanStateToLevel(response?.state)
            Log.d(TAG, "GetFanState: $level")
            level
        } catch (e: Exception) {
            Log.e(TAG, "GetFanState failed: ${e.message}")
            FanLevel.UNKNOWN
        }
    }

    fun setFanLevel(level: Int): Boolean {
        if (!FanLevel.isCommandable(level)) {
            Log.w(TAG, "SetFanState ignored unsupported level $level")
            return false
        }
        return try {
            val request = FanStateMessage.newBuilder()
                .setState(levelToFanState(level))
                .build()
            fanBlockingStub?.setFanState(request)
            Log.d(TAG, "SetFanState($level): true")
            true
        } catch (e: Exception) {
            Log.e(TAG, "SetFanState failed: ${e.message}")
            listener?.onError("SetFanState: ${e.message}")
            false
        }
    }

    fun subscribeToFanState() {
        val empty = Empty.getDefaultInstance()
        fanStub?.fanStateChanged(empty, object : StreamObserver<FanStateMessage> {
            override fun onNext(value: FanStateMessage) {
                val level = fanStateToLevel(value.state)
                Log.d(TAG, "Fan state update: $level")
                listener?.onFanStateUpdate(level)
            }

            override fun onError(t: Throwable) {
                Log.e(TAG, "Fan state subscription error: ${t.message}")
            }

            override fun onCompleted() {
                Log.d(TAG, "Fan state subscription completed")
            }
        })
    }

    private fun fanStateToLevel(state: FanState?): Int = when (state) {
        FanState.FAN_STATE_OFF -> FanLevel.OFF
        FanState.FAN_STATE_LOW -> FanLevel.LOW
        FanState.FAN_STATE_MEDIUM -> FanLevel.MEDIUM
        FanState.FAN_STATE_HIGH -> FanLevel.HIGH
        FanState.FAN_STATE_AUTO -> FanLevel.AUTO
        else -> FanLevel.UNKNOWN
    }

    private fun levelToFanState(level: Int): FanState = when (level) {
        FanLevel.OFF -> FanState.FAN_STATE_OFF
        FanLevel.LOW -> FanState.FAN_STATE_LOW
        FanLevel.MEDIUM -> FanState.FAN_STATE_MEDIUM
        FanLevel.HIGH -> FanState.FAN_STATE_HIGH
        FanLevel.AUTO -> FanState.FAN_STATE_AUTO
        else -> FanState.FAN_STATE_OFF
    }

    // ==================== Workout Control ====================

    /**
     * Quick start workout - bypasses the 3-minute warmup countdown.
     * Uses ProgrammedWorkoutSessionService to add only a MAIN segment (no WARM_UP).
     * This mimics the behavior of pressing the physical Start button.
     */
    fun quickStartWorkout(): Boolean {
        return try {
            if (!preloadFreeRunWorkout()) {
                return false
            }

            return startPreloadedWorkout()
        } catch (e: Exception) {
            Log.e(TAG, "QuickStartWorkout failed: ${e.message}")
            listener?.onError("QuickStartWorkout: ${e.message}")
            false
        }
    }

    /**
     * Start the workout that [preloadFreeRunWorkout] already loaded.
     * Does not clear or replace segments.
     */
    fun startPreloadedWorkout(): Boolean {
        return try {
            val empty = Empty.getDefaultInstance()
            val startResponse = programmedWorkoutStub?.start(empty)
            val success = startResponse?.hasSuccess() == true && startResponse.success
            if (success) {
                Log.d(TAG, "StartPreloadedWorkout: started")
            } else {
                Log.e(TAG, "StartPreloadedWorkout: start failed")
            }
            success
        } catch (e: Exception) {
            Log.e(TAG, "StartPreloadedWorkout failed: ${e.message}")
            listener?.onError("StartPreloadedWorkout: ${e.message}")
            false
        }
    }

    /**
     * Pre-load a free run workout without starting it.
     * This enables the physical Start button to work.
     */
    fun preloadFreeRunWorkout(): Boolean {
        return try {
            val empty = Empty.getDefaultInstance()

            // First clear any existing workout segments
            programmedWorkoutStub?.clearRemainingWorkoutSegments(empty)

            // Create workout metadata with a random ID
            val workoutId = java.util.UUID.randomUUID().toString()
            val metadata = ActivityLogMetadata.newBuilder()
                .setWorkoutId(workoutId)
                .setShouldUploadLog(false)
                .setOrigin(ActivityLogOrigin.ACT_LOG_ORIGIN_TREADMILL)
                .setType(ActivityLogType.ACT_LOG_TYPE_RUN)
                .build()

            // Create a MAIN segment only (no WARM_UP or COOL_DOWN)
            // Duration of 43200 seconds = 12 hours (effectively unlimited manual workout)
            val mainSegment = WorkoutSegmentDescriptor.newBuilder()
                .setWorkoutMetadata(metadata)
                .setItemType(ItemType.ITEM_TYPE_MAIN)
                .setManualWorkoutLengthSeconds(43200.0)
                .build()

            // Add the segment(s)
            val request = AddAllWorkoutSegmentsRequest.newBuilder()
                .addWorkoutSegments(mainSegment)
                .build()

            val addResponse = programmedWorkoutStub?.addAllWorkoutSegments(request)
            if (addResponse?.hasSuccess() == true && addResponse.success) {
                Log.d(TAG, "PreloadFreeRunWorkout: segments added successfully")
                return true
            } else {
                Log.e(TAG, "PreloadFreeRunWorkout: addAllWorkoutSegments failed")
                return false
            }
        } catch (e: Exception) {
            Log.e(TAG, "PreloadFreeRunWorkout failed: ${e.message}")
            false
        }
    }

    fun stopWorkout(): Boolean {
        return try {
            val empty = Empty.getDefaultInstance()
            val result = workoutBlockingStub?.stop(empty)
            val success = result?.hasSuccess() == true && result.success
            Log.d(TAG, "StopWorkout: $success")
            success
        } catch (e: Exception) {
            Log.e(TAG, "StopWorkout failed: ${e.message}")
            listener?.onError("StopWorkout: ${e.message}")
            false
        }
    }

    fun pauseWorkout(): Boolean {
        return try {
            val empty = Empty.getDefaultInstance()
            val result = workoutBlockingStub?.pause(empty)
            val success = result?.hasSuccess() == true && result.success
            Log.d(TAG, "PauseWorkout: $success")
            success
        } catch (e: Exception) {
            Log.e(TAG, "PauseWorkout failed: ${e.message}")
            listener?.onError("PauseWorkout: ${e.message}")
            false
        }
    }

    fun resumeWorkout(): Boolean {
        return try {
            val empty = Empty.getDefaultInstance()
            val result = workoutBlockingStub?.resume(empty)
            val success = result?.hasSuccess() == true && result.success
            Log.d(TAG, "ResumeWorkout: $success")
            success
        } catch (e: Exception) {
            Log.e(TAG, "ResumeWorkout failed: ${e.message}")
            listener?.onError("ResumeWorkout: ${e.message}")
            false
        }
    }

    fun getWorkoutState(): WorkoutState {
        return try {
            val empty = Empty.getDefaultInstance()
            val response = workoutBlockingStub?.getWorkoutState(empty)
            val state = response?.workoutState ?: WorkoutState.WORKOUT_STATE_UNKNOWN
            Log.d(TAG, "GetWorkoutState: $state")
            state
        } catch (e: Exception) {
            Log.e(TAG, "GetWorkoutState failed: ${e.message}")
            WorkoutState.WORKOUT_STATE_UNKNOWN
        }
    }

    fun isWorkoutRunning(): Boolean {
        val state = getWorkoutState()
        return state == WorkoutState.WORKOUT_STATE_RUNNING || state == WorkoutState.WORKOUT_STATE_PAUSED
    }

    // ==================== Console Info ====================

    private fun queryConsoleInfo() {
        try {
            val empty = Empty.getDefaultInstance()
            val consoleInfo = consoleBlockingStub?.getConsole(empty)
            if (consoleInfo != null) {
                minSpeedKph = consoleInfo.minKph
                maxSpeedKph = consoleInfo.maxKph
                minInclinePercent = consoleInfo.minInclinePercent
                maxInclinePercent = consoleInfo.maxInclinePercent
                treadmillName = consoleInfo.name ?: ""

                Log.d(TAG, "Console info: name='$treadmillName', speed=${minSpeedKph}-${maxSpeedKph} kph, " +
                        "incline=${minInclinePercent}-${maxInclinePercent}%")
            }
        } catch (e: Exception) {
            Log.e(TAG, "QueryConsoleInfo failed: ${e.message}")
            // Keep default values
        }
    }

    // ==================== Console Connection Management ====================

    /**
     * Connect to the console via ConsoleService.
     * This is critical - without this call, the console may not respond properly.
     */
    private fun connectToConsole(): Boolean {
        return try {
            val empty = Empty.getDefaultInstance()
            val result = consoleBlockingStub?.connect(empty)

            when {
                result?.hasConsoleState() == true -> {
                    currentConsoleState = result.consoleState
                    Log.d(TAG, "Console connected, state: $currentConsoleState")
                    true
                }
                result?.hasError() == true -> {
                    Log.e(TAG, "Console connect error: ${result.error}")
                    false
                }
                else -> {
                    Log.w(TAG, "Console connect returned unknown result")
                    false
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "ConnectToConsole failed: ${e.message}")
            false
        }
    }

    /**
     * Disconnect from the console (call on cleanup).
     */
    fun disconnectFromConsole() {
        try {
            val empty = Empty.getDefaultInstance()
            consoleBlockingStub?.disconnect(empty)
            Log.d(TAG, "Console disconnected")
        } catch (e: Exception) {
            Log.e(TAG, "DisconnectFromConsole failed: ${e.message}")
        }
    }

    /**
     * Ensure the console is ready for operation (awake and unlocked).
     */
    private fun ensureConsoleReady() {
        // Check and fix sleep state
        checkAndWakeConsole()

        // Check and fix lockout state
        checkAndUnlockConsole()

        // Get current console state
        refreshConsoleState()
    }

    /**
     * Get the current console state.
     */
    fun getConsoleState(): ConsoleState {
        return try {
            val empty = Empty.getDefaultInstance()
            val response = consoleBlockingStub?.getConsoleState(empty)
            val state = response?.consoleState ?: ConsoleState.CONSOLE_STATE_UNKNOWN
            currentConsoleState = state
            Log.d(TAG, "Console state: $state")
            state
        } catch (e: Exception) {
            Log.e(TAG, "GetConsoleState failed: ${e.message}")
            ConsoleState.CONSOLE_STATE_UNKNOWN
        }
    }

    /**
     * Refresh the console state.
     */
    private fun refreshConsoleState() {
        currentConsoleState = getConsoleState()
    }

    /**
     * Subscribe to console state changes.
     */
    fun subscribeToConsoleState() {
        val empty = Empty.getDefaultInstance()
        consoleStub?.consoleStateChanged(empty, object : StreamObserver<ConsoleStateMessage> {
            override fun onNext(value: ConsoleStateMessage) {
                val newState = value.consoleState
                if (newState != currentConsoleState) {
                    Log.d(TAG, "Console state changed: $currentConsoleState -> $newState")
                    currentConsoleState = newState

                    // Auto-handle problematic states
                    when (newState) {
                        ConsoleState.SLEEP -> {
                            Log.w(TAG, "Console went to sleep, waking...")
                            wakeConsole()
                        }
                        ConsoleState.LOCKED -> {
                            Log.w(TAG, "Console locked, unlocking...")
                            unlockConsole()
                        }
                        ConsoleState.ERROR -> {
                            Log.e(TAG, "Console in ERROR state!")
                            listener?.onError("Console error state")
                        }
                        else -> {}
                    }
                }
            }

            override fun onError(t: Throwable) {
                Log.e(TAG, "Console state subscription error: ${t.message}")
            }

            override fun onCompleted() {
                Log.d(TAG, "Console state subscription completed")
            }
        })
    }

    // ==================== Sleep State Management ====================

    /**
     * Get the current sleep state.
     */
    fun getSleepState(): SleepState {
        return try {
            val empty = Empty.getDefaultInstance()
            val result = sleepStateBlockingStub?.getSleepState(empty)
            when {
                result?.hasSleepState() == true -> {
                    currentSleepState = result.sleepState
                    Log.d(TAG, "Sleep state: $currentSleepState")
                    currentSleepState
                }
                result?.hasError() == true -> {
                    Log.e(TAG, "GetSleepState error: ${result.error}")
                    SleepState.SLEEP_STATE_UNKNOWN
                }
                else -> SleepState.SLEEP_STATE_UNKNOWN
            }
        } catch (e: Exception) {
            Log.e(TAG, "GetSleepState failed: ${e.message}")
            SleepState.SLEEP_STATE_UNKNOWN
        }
    }

    /**
     * Wake the console from sleep.
     */
    fun wakeConsole(): Boolean {
        return try {
            val request = SleepStateMessage.newBuilder()
                .setState(SleepState.SLEEP_STATE_AWAKE)
                .build()
            val result = sleepStateBlockingStub?.setSleepState(request)
            when {
                result?.hasSleepState() == true -> {
                    currentSleepState = result.sleepState
                    val success = result.sleepState == SleepState.SLEEP_STATE_AWAKE
                    Log.d(TAG, "WakeConsole: state=$currentSleepState, success=$success")
                    success
                }
                result?.hasError() == true -> {
                    Log.e(TAG, "WakeConsole error: ${result.error}")
                    false
                }
                else -> false
            }
        } catch (e: Exception) {
            Log.e(TAG, "WakeConsole failed: ${e.message}")
            false
        }
    }

    /**
     * Check sleep state and wake if sleeping.
     */
    private fun checkAndWakeConsole() {
        val sleepState = getSleepState()
        if (sleepState == SleepState.SLEEP_STATE_SLEEPING ||
            sleepState == SleepState.SLEEP_STATE_INITIATE_SLEEP) {
            Log.w(TAG, "Console is sleeping, waking up...")
            wakeConsole()
        }
    }

    /**
     * Subscribe to sleep state changes.
     */
    fun subscribeToSleepState() {
        val empty = Empty.getDefaultInstance()
        sleepStateStub?.sleepStateSubscription(empty, object : StreamObserver<SleepStateMessage> {
            override fun onNext(value: SleepStateMessage) {
                val newState = value.state
                if (newState != currentSleepState) {
                    Log.d(TAG, "Sleep state changed: $currentSleepState -> $newState")
                    currentSleepState = newState

                    // Auto-wake if console falls asleep
                    if (newState == SleepState.SLEEP_STATE_SLEEPING ||
                        newState == SleepState.SLEEP_STATE_INITIATE_SLEEP) {
                        Log.w(TAG, "Console falling asleep, waking...")
                        wakeConsole()
                    }
                }
            }

            override fun onError(t: Throwable) {
                Log.e(TAG, "Sleep state subscription error: ${t.message}")
            }

            override fun onCompleted() {
                Log.d(TAG, "Sleep state subscription completed")
            }
        })
    }

    // ==================== Idle Lockout Management ====================

    /**
     * Get the current lockout state.
     */
    fun getLockoutState(): IdleModeLockoutState {
        return try {
            val empty = Empty.getDefaultInstance()
            val result = idleLockoutBlockingStub?.getIdleModeLockout(empty)
            when {
                result?.hasIdleModeLockoutState() == true -> {
                    currentLockoutState = result.idleModeLockoutState
                    Log.d(TAG, "Lockout state: $currentLockoutState")
                    currentLockoutState
                }
                result?.hasError() == true -> {
                    Log.e(TAG, "GetLockoutState error: ${result.error}")
                    IdleModeLockoutState.LOCK_STATE_UNKNOWN
                }
                else -> IdleModeLockoutState.LOCK_STATE_UNKNOWN
            }
        } catch (e: Exception) {
            Log.e(TAG, "GetLockoutState failed: ${e.message}")
            IdleModeLockoutState.LOCK_STATE_UNKNOWN
        }
    }

    /**
     * Unlock the console.
     */
    fun unlockConsole(): Boolean {
        return try {
            val request = IdleModeLockoutMessage.newBuilder()
                .setState(IdleModeLockoutState.LOCK_STATE_UNLOCKED)
                .build()
            val result = idleLockoutBlockingStub?.setIdleModeLockout(request)
            when {
                result?.hasIdleModeLockoutState() == true -> {
                    currentLockoutState = result.idleModeLockoutState
                    val success = result.idleModeLockoutState == IdleModeLockoutState.LOCK_STATE_UNLOCKED
                    Log.d(TAG, "UnlockConsole: state=$currentLockoutState, success=$success")
                    success
                }
                result?.hasError() == true -> {
                    Log.e(TAG, "UnlockConsole error: ${result.error}")
                    false
                }
                else -> false
            }
        } catch (e: Exception) {
            Log.e(TAG, "UnlockConsole failed: ${e.message}")
            false
        }
    }

    /**
     * Check lockout state and unlock if locked.
     */
    private fun checkAndUnlockConsole() {
        val lockoutState = getLockoutState()
        if (lockoutState == IdleModeLockoutState.LOCK_STATE_LOCKED) {
            Log.w(TAG, "Console is locked, unlocking...")
            unlockConsole()
        }
    }

    /**
     * Subscribe to lockout state changes.
     */
    fun subscribeToLockoutState() {
        val empty = Empty.getDefaultInstance()
        idleLockoutStub?.idleModeLockoutSubscription(empty, object : StreamObserver<IdleModeLockoutMessage> {
            override fun onNext(value: IdleModeLockoutMessage) {
                val newState = value.state
                if (newState != currentLockoutState) {
                    Log.d(TAG, "Lockout state changed: $currentLockoutState -> $newState")
                    currentLockoutState = newState

                    // Auto-unlock if console gets locked
                    if (newState == IdleModeLockoutState.LOCK_STATE_LOCKED) {
                        Log.w(TAG, "Console locked, unlocking...")
                        unlockConsole()
                    }
                }
            }

            override fun onError(t: Throwable) {
                Log.e(TAG, "Lockout state subscription error: ${t.message}")
            }

            override fun onCompleted() {
                Log.d(TAG, "Lockout state subscription completed")
            }
        })
    }

    /**
     * Subscribe to all console management state changes.
     * Call this after subscribeToAll() to enable auto-management.
     */
    fun subscribeToConsoleManagement() {
        subscribeToConsoleState()
        subscribeToSleepState()
        subscribeToLockoutState()
    }

    private fun resetTelemetryCaches() {
        lastSpeedKph = Double.NaN
        lastInclinePercent = Double.NaN
        lastElapsedSeconds = -1
        lastWorkoutState = WorkoutState.WORKOUT_STATE_UNKNOWN
    }

    private fun markCriticalStreamEnded(stream: String, error: String?) {
        if (closing.get()) return
        if (!criticalStreamsHealthy.compareAndSet(true, false)) return
        Log.e(TAG, "Critical stream ended: $stream${if (error != null) " ($error)" else ""}")
        listener?.onCriticalStreamEnded(stream, error)
        listener?.onConnectionStateChanged(false, "$stream stream ended")
    }

    private fun <T> criticalObserver(
        stream: String,
        onValue: (T) -> Unit
    ): StreamObserver<T> = object : StreamObserver<T> {
        override fun onNext(value: T) {
            listener?.onTelemetryHeartbeat()
            onValue(value)
        }

        override fun onError(t: Throwable) {
            Log.e(TAG, "$stream subscription error: ${t.message}")
            listener?.onError("$stream: ${t.message}")
            markCriticalStreamEnded(stream, t.message)
        }

        override fun onCompleted() {
            Log.w(TAG, "$stream subscription completed")
            markCriticalStreamEnded(stream, null)
        }
    }

}
