package io.github.avikulin.thud.util

import android.content.Context
import android.util.Log
import io.github.avikulin.thud.service.PauseEvent
import io.github.avikulin.thud.data.entity.WorkoutStep
import io.github.avikulin.thud.data.model.WorkoutDataPoint
import io.github.avikulin.thud.domain.engine.ExecutionStep
import io.github.avikulin.thud.domain.model.DurationType
import io.github.avikulin.thud.domain.model.StepType
import io.github.avikulin.thud.service.SettingsManager
import com.garmin.fit.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.roundToInt

/**
 * Exports workout data to Garmin FIT format files.
 * Files are saved to Downloads/tHUD folder using MediaStore for Android 10+ compatibility.
 * Files are accessible to other apps for manual upload to Garmin Connect.
 *
 * [context] is null only when a unit test encodes a FIT file directly. Saving to
 * MediaStore throws if it is missing.
 */
class FitFileExporter(private val context: Context?) {

    /**
     * Result of a successful FIT export, containing both the display path
     * (for user feedback) and the raw bytes (for upload to Garmin Connect).
     * FIT files are typically 50-200KB, so holding bytes in memory is negligible.
     */
    data class FitExportResult(
        val displayPath: String,
        val fitData: ByteArray,
        val filename: String
    )

    /**
     * Holds developer field definitions for a single HR BLE sensor.
     * Each connected sensor gets its own devDataIndex (Stryd occupies 0, HR sensors start at 1).
     */
    private data class HrSensorDevField(
        val devDataIdMesg: DeveloperDataIdMesg,
        val recordFieldDesc: FieldDescriptionMesg,
        val dfaFieldDesc: FieldDescriptionMesg?,  // null if no DFA data for this sensor
        val devDataIndex: Short
    )

    /**
     * Holds Stryd developer field definitions for power.
     * These mimic the Stryd Connect IQ app's field format so Stryd PowerCenter recognizes them.
     * Speed is not included: Garmin Connect labels fields by (app ID, field number), and field 1
     * under this app ID is "Heart Rate IQ".
     */
    private data class StrydDevFields(
        val devDataIdMesg: DeveloperDataIdMesg,
        val recordPowerFieldDesc: FieldDescriptionMesg,
        val lapPowerFieldDesc: FieldDescriptionMesg,
        val sessionCpFieldDesc: FieldDescriptionMesg,
        val userFtpWatts: Int
    )

    /**
     * Holds tHUD developer fields on the "tHUD-SpeedCalibration" developer data ID.
     * Speeds are FLOAT32 m/s with no scale. Raw (0) and calibrated (1) are always defined.
     * Stryd speed (2/3/4) is defined on the same ID when the run has Stryd speed.
     */
    private data class TreadmillSpeedDevFields(
        val devDataIdMesg: DeveloperDataIdMesg,
        val rawSpeedFieldDesc: FieldDescriptionMesg,        // Field 0: raw treadmill speed
        val calibratedSpeedFieldDesc: FieldDescriptionMesg, // Field 1: calibrated speed
        val calibrationA: Double,                           // slope for linear mode
        val calibrationB: Double,                           // intercept for linear mode
        val polynomialCoefficients: DoubleArray? = null,    // polynomial coefficients for auto mode (overrides a/b)
        val calibrationInclineMinPercent: Double = 0.0,     // training data incline range for clamping
        val calibrationInclineMaxPercent: Double = 0.0,
        val recordStrydSpeedFieldDesc: FieldDescriptionMesg? = null,  // Field 2
        val lapStrydSpeedFieldDesc: FieldDescriptionMesg? = null,     // Field 3
        val sessionStrydSpeedFieldDesc: FieldDescriptionMesg? = null  // Field 4
    )

    /**
     * Tymewear developer fields. Application id and field numbers match a real Forerunner 970 file.
     * Descriptions have no FIT scale or offset.
     */
    private data class TymewearDevFields(
        val devDataIdMesg: DeveloperDataIdMesg,
        val timestampFieldDesc: FieldDescriptionMesg,
        val breathRateFieldDesc: FieldDescriptionMesg,
        val tidalVolumeFieldDesc: FieldDescriptionMesg,
        val minuteVolumeFieldDesc: FieldDescriptionMesg,
        val lapMinuteVolumeFieldDesc: FieldDescriptionMesg,
        val sessionIdFieldDesc: FieldDescriptionMesg,
        val deviceId: String
    )

    /**
     * alphaHRV `Alpha1` record field (float32, unscaled). Separate from tHUD's per-sensor
     * DFA developer fields so Intervals.icu and Runalyze can map it.
     */
    private data class AlphaHrvDevFields(
        val devDataIdMesg: DeveloperDataIdMesg,
        val alpha1FieldDesc: FieldDescriptionMesg
    )

    companion object {
        private const val TAG = "FitFileExporter"

        /**
         * FIT total_ascent is whole meters. Round so a gain under 1 m is kept,
         * and never write a negative climb.
         */
        internal fun totalAscentMeters(meters: Double): Int = wholeElevationMeters(meters)

        /**
         * FIT total_descent is whole meters, same rounding as total_ascent.
         */
        internal fun totalDescentMeters(meters: Double): Int = wholeElevationMeters(meters)

        private fun wholeElevationMeters(meters: Double): Int {
            if (!meters.isFinite()) return 0
            return meters.roundToInt().coerceAtLeast(0)
        }
        private const val MIME_TYPE = "application/octet-stream"

        // FIT timestamp epoch: 1989-12-31 00:00:00 UTC
        private const val FIT_EPOCH_OFFSET_MS = 631065600000L

        // Default device info (Forerunner 970)
        // IMPORTANT: Serial MUST differ from user's watch for acute/chronic load sync to work.
        // Manufacturer: 1=Garmin (works with Strava + Stryd via developer fields), 89=Tacx (works with Stryd natively)
        private const val DEFAULT_MANUFACTURER = 1          // Garmin
        private const val DEFAULT_PRODUCT_ID = 4565         // Forerunner 970
        private const val DEFAULT_DEVICE_SERIAL = 1234567890L
        private const val DEFAULT_SOFTWARE_VERSION = 1552   // 15.52

        // Garmin Connect workout files use this product id. training_file.serial_number
        // is the Connect workoutId; FIT stores that field as uint32z.
        private const val GARMIN_CONNECT_WORKOUT_PRODUCT = 65534
        private const val FIT_UINT32Z_MAX = 0xFFFF_FFFFL

        // Stryd Connect IQ app UUID: 18fb2cf0-1a4b-430d-ad66-988c847421f4
        // Used for developer fields so Stryd PowerCenter recognizes power data.
        private val STRYD_APP_UUID_BYTES = byteArrayOf(
            0x18, 0xFB.toByte(), 0x2C, 0xF0.toByte(),
            0x1A, 0x4B, 0x43, 0x0D,
            0xAD.toByte(), 0x66, 0x98.toByte(), 0x8C.toByte(),
            0x84.toByte(), 0x74, 0x21, 0xF4.toByte()
        )
        private const val STRYD_APP_VERSION = 158L
        private const val STRYD_DEV_DATA_INDEX: Short = 0

        // Stryd Connect IQ field numbers. Power, lap power, and critical power stay on this
        // app ID so Stryd PowerCenter recognizes them. Speed is not defined here.
        private const val STRYD_FIELD_POWER: Short = 0          // Record-level power
        private const val STRYD_FIELD_LAP_POWER: Short = 10     // Lap-level avg power
        private const val STRYD_FIELD_CP: Short = 99            // Session-level Critical Power

        // tHUD-SpeedCalibration developer fields. FLOAT32 meters per second, no scale.
        // Stryd speed uses 2–4 so it does not collide with raw (0) and calibrated (1).
        private const val THUD_FIELD_RAW_TREADMILL_SPEED: Short = 0
        private const val THUD_FIELD_CALIBRATED_SPEED: Short = 1
        private const val THUD_FIELD_STRYD_SPEED: Short = 2
        private const val THUD_FIELD_LAP_STRYD_SPEED: Short = 3
        private const val THUD_FIELD_SESSION_STRYD_SPEED: Short = 4

        // Tymewear developer data. Raw bytes of d3a41749-4ab1-42b4-a4a2-fa3508bc8c82.
        // Do not derive these from UUID.mostSignificantBits — that swaps endianness.
        private val TYMEWEAR_APP_UUID_BYTES = byteArrayOf(
            0xD3.toByte(), 0xA4.toByte(), 0x17, 0x49,
            0x4A, 0xB1.toByte(), 0x42, 0xB4.toByte(),
            0xA4.toByte(), 0xA2.toByte(), 0xFA.toByte(), 0x35,
            0x08, 0xBC.toByte(), 0x8C.toByte(), 0x82.toByte()
        )
        private const val TYMEWEAR_APP_VERSION = 101L
        private const val TYME_FIELD_TIMESTAMP: Short = 1
        private const val TYME_FIELD_BREATH_RATE: Short = 2
        private const val TYME_FIELD_TIDAL_VOLUME: Short = 3
        private const val TYME_FIELD_MINUTE_VOLUME: Short = 4
        private const val TYME_FIELD_LAP_MINUTE_VOLUME: Short = 5
        private const val TYME_FIELD_SESSION_ID: Short = 0

        // alphaHRV developer data. Raw bytes of 1a69b10a-1d31-4afe-a32f-6a579ae20d9f.
        private val ALPHAHVR_APP_UUID_BYTES = byteArrayOf(
            0x1A, 0x69, 0xB1.toByte(), 0x0A,
            0x1D, 0x31, 0x4A, 0xFE.toByte(),
            0xA3.toByte(), 0x2F, 0x6A, 0x57,
            0x9A.toByte(), 0xE2.toByte(), 0x0D, 0x9F.toByte()
        )
        private const val ALPHAHVR_APP_VERSION = 173L
        private const val ALPHAHVR_FIELD_ALPHA1: Short = 0

        private val SANITIZE_REGEX = Regex("[^a-zA-Z0-9_-]")
        private val FILENAME_DATE_FORMAT = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)
    }

    /**
     * Export workout data to a FIT file.
     *
     * @param workoutData List of recorded data points
     * @param workoutName Name of the workout (used in filename)
     * @param startTimeMs Workout start time in milliseconds (System.currentTimeMillis())
     * @param userHrRest User's resting heart rate (for training metrics calculation)
     * @param userLthr Lactate threshold HR (for hrTSS calculation, typically zone 4 max)
     * @param userFtpWatts Functional Threshold Power (for power-based TSS)
     * @param thresholdPaceKph Lactate threshold pace in kph (for pace-based TSS fallback)
     * @param pauseEvents List of pause/resume events for timer time calculation
     * @param executionSteps List of flattened execution steps for runtime (null for free runs)
     * @param originalSteps Original hierarchical workout steps for FIT export (preserves REPEAT structure)
     * @return FitExportResult with display path and raw bytes if successful, null otherwise
     */
    fun exportWorkout(
        workoutData: List<WorkoutDataPoint>,
        workoutName: String,
        startTimeMs: Long,
        userHrRest: Int = 45,
        userLthr: Int = 170,
        userFtpWatts: Int = 305,
        thresholdPaceKph: Double = 12.0,
        pauseEvents: List<PauseEvent> = emptyList(),
        executionSteps: List<ExecutionStep>? = null,
        originalSteps: List<WorkoutStep>? = null,
        fitManufacturer: Int = DEFAULT_MANUFACTURER,
        fitProductId: Int = DEFAULT_PRODUCT_ID,
        fitDeviceSerial: Long = DEFAULT_DEVICE_SERIAL,
        fitSoftwareVersion: Int = DEFAULT_SOFTWARE_VERSION,
        hrSensors: List<Pair<String, String>> = emptyList(),
        rrIntervals: List<Pair<Long, Float>>? = null,
        filenameSuffix: String? = null,
        useStrydSpeed: Boolean = false,
        paceCoefficient: Double = 1.0,
        speedCalibrationB: Double = 0.0,
        polynomialCoefficients: DoubleArray? = null,
        calibrationInclineMinPercent: Double = 0.0,
        calibrationInclineMaxPercent: Double = 0.0,
        tymewearId: String = "",
        activeDfaSensorMac: String = "",
        garminWorkoutId: Long? = null,
        includeCourseGps: Boolean = true
    ): FitExportResult? {
        if (workoutData.isEmpty()) {
            Log.w(TAG, "No workout data to export")
            return null
        }

        return try {
            // When useStrydSpeed is enabled, swap Stryd speed into the main speed field
            // and recalculate cumulative distance/elevation for consistency
            val effectiveData = if (useStrydSpeed) recalculateWithStrydSpeed(workoutData) else workoutData

            val filename = createFilename(workoutName, startTimeMs, filenameSuffix)
            val result = writeFitFileToMediaStore(
                filename, effectiveData, workoutName, startTimeMs,
                userHrRest, userLthr, userFtpWatts, thresholdPaceKph, pauseEvents,
                executionSteps, originalSteps,
                fitManufacturer, fitProductId, fitDeviceSerial, fitSoftwareVersion,
                hrSensors, rrIntervals,
                paceCoefficient, speedCalibrationB, polynomialCoefficients,
                calibrationInclineMinPercent, calibrationInclineMaxPercent,
                tymewearId, activeDfaSensorMac, garminWorkoutId, includeCourseGps
            )
            Log.i(TAG, "FIT file exported: ${result.displayPath} (useStrydSpeed=$useStrydSpeed)")
            result
        } catch (e: Exception) {
            Log.e(TAG, "Failed to export FIT file: ${e.message}", e)
            null
        }
    }

    /**
     * Recalculate workout data using Stryd speed when available, falling back to calibrated speed.
     * Recomputes cumulative distance and elevation gain from scratch for consistency.
     */
    internal fun recalculateWithStrydSpeed(data: List<WorkoutDataPoint>): List<WorkoutDataPoint> {
        var cumulativeDistanceKm = 0.0
        var cumulativeElevationM = 0.0
        var cumulativeDescentM = 0.0
        return data.mapIndexed { i, dp ->
            val effectiveSpeed = if (dp.strydSpeedKph > 0) dp.strydSpeedKph else dp.speedKph
            if (i > 0) {
                val timeDeltaMs = dp.timestampMs - data[i - 1].timestampMs
                val distIncrementKm = effectiveSpeed * timeDeltaMs / 3_600_000.0
                cumulativeDistanceKm += distIncrementKm
                val elevation = ElevationChange.fromDistanceAndIncline(
                    distanceM = distIncrementKm * 1000.0,
                    inclinePercent = dp.inclinePercent
                )
                cumulativeElevationM += elevation.gainM
                cumulativeDescentM += elevation.lossM
            }
            dp.copy(
                speedKph = effectiveSpeed,
                distanceKm = cumulativeDistanceKm,
                elevationGainM = cumulativeElevationM,
                elevationLossM = cumulativeDescentM
            )
        }
    }

    /**
     * Create filename for the FIT file.
     */
    private fun createFilename(workoutName: String, startTimeMs: Long, suffix: String? = null): String {
        // Create filename: WorkoutName_2026-01-19_14-30-00.fit (or _Suffix.fit)
        val dateStr = synchronized(FILENAME_DATE_FORMAT) { FILENAME_DATE_FORMAT.format(Date(startTimeMs)) }
        val sanitizedName = workoutName.replace(SANITIZE_REGEX, "_")
        val suffixPart = if (!suffix.isNullOrEmpty()) "_$suffix" else ""
        return "${sanitizedName}_$dateStr${suffixPart}.fit"
    }

    /**
     * Write FIT file to MediaStore Downloads folder.
     * FIT SDK requires a File, so we write to temp first then copy to MediaStore.
     * Returns the display path for user feedback.
     */
    private fun writeFitFileToMediaStore(
        filename: String,
        workoutData: List<WorkoutDataPoint>,
        workoutName: String,
        startTimeMs: Long,
        userHrRest: Int,
        userLthr: Int,
        userFtpWatts: Int,
        thresholdPaceKph: Double,
        pauseEvents: List<PauseEvent>,
        executionSteps: List<ExecutionStep>?,
        originalSteps: List<WorkoutStep>?,
        fitManufacturer: Int,
        fitProductId: Int,
        fitDeviceSerial: Long,
        fitSoftwareVersion: Int,
        hrSensors: List<Pair<String, String>> = emptyList(),
        rrIntervals: List<Pair<Long, Float>>? = null,
        paceCoefficient: Double = 1.0,
        speedCalibrationB: Double = 0.0,
        polynomialCoefficients: DoubleArray? = null,
        calibrationInclineMinPercent: Double = 0.0,
        calibrationInclineMaxPercent: Double = 0.0,
        tymewearId: String = "",
        activeDfaSensorMac: String = "",
        garminWorkoutId: Long? = null,
        includeCourseGps: Boolean = true
    ): FitExportResult {
        // Create temp file for FIT SDK (it requires a File, not OutputStream)
        val appContext = context ?: throw IllegalStateException("FIT export requires a Context")
        val tempFile = FileExportHelper.getTempFile(appContext, filename)
        try {
            // Write FIT file to temp location
            writeFitFile(tempFile, workoutData, workoutName, startTimeMs, userHrRest, userLthr, userFtpWatts, thresholdPaceKph, pauseEvents, executionSteps, originalSteps, fitManufacturer, fitProductId, fitDeviceSerial, fitSoftwareVersion, hrSensors, rrIntervals, paceCoefficient, speedCalibrationB, polynomialCoefficients, calibrationInclineMinPercent, calibrationInclineMaxPercent, tymewearId, activeDfaSensorMac, garminWorkoutId, includeCourseGps)

            // Read bytes before saving to MediaStore (for Garmin Connect upload)
            val fitData = tempFile.readBytes()

            // Copy to MediaStore Downloads using shared helper
            val displayPath = FileExportHelper.saveToDownloads(
                context = appContext,
                sourceFile = tempFile,
                filename = filename,
                mimeType = MIME_TYPE
            ) ?: throw IllegalStateException("Failed to save to MediaStore")

            return FitExportResult(
                displayPath = displayPath,
                fitData = fitData,
                filename = filename
            )
        } finally {
            // Clean up temp file
            tempFile.delete()
        }
    }

    /**
     * Write FIT file with all required messages.
     */
    internal fun writeFitFile(
        file: File,
        workoutData: List<WorkoutDataPoint>,
        workoutName: String,
        startTimeMs: Long,
        userHrRest: Int = 45,
        userLthr: Int = 170,
        userFtpWatts: Int = 305,
        thresholdPaceKph: Double = 12.0,
        pauseEvents: List<PauseEvent> = emptyList(),
        executionSteps: List<ExecutionStep>? = null,
        originalSteps: List<WorkoutStep>? = null,
        fitManufacturer: Int = DEFAULT_MANUFACTURER,
        fitProductId: Int = DEFAULT_PRODUCT_ID,
        fitDeviceSerial: Long = DEFAULT_DEVICE_SERIAL,
        fitSoftwareVersion: Int = DEFAULT_SOFTWARE_VERSION,
        hrSensors: List<Pair<String, String>> = emptyList(),
        rrIntervals: List<Pair<Long, Float>>? = null,
        paceCoefficient: Double = 1.0,
        speedCalibrationB: Double = 0.0,
        polynomialCoefficients: DoubleArray? = null,
        calibrationInclineMinPercent: Double = 0.0,
        calibrationInclineMaxPercent: Double = 0.0,
        tymewearId: String = "",
        activeDfaSensorMac: String = "",
        garminWorkoutId: Long? = null,
        includeCourseGps: Boolean = true
    ) {
        val encoder = FileEncoder(file, Fit.ProtocolVersion.V2_0)

        // Calculate summary data
        val endTimeMs = workoutData.last().timestampMs
        val totalDurationMs = endTimeMs - startTimeMs
        val totalDistanceM = workoutData.last().distanceKm * 1000.0
        val totalAscent = workoutData.last().elevationGainM
        val totalDescent = workoutData.last().elevationLossM
        // Single-pass aggregation over all data points
        val agg = aggregateData(workoutData)
        val avgHeartRate = agg.avgHR
        val maxHeartRate = agg.maxHR
        val avgSpeed = if (totalDurationMs > 0) {
            totalDistanceM / (totalDurationMs / 1000.0) // m/s
        } else 0.0
        val maxSpeed = agg.maxSpeedMs
        val avgPower = agg.avgPower
        val maxPower = agg.maxPower
        val avgCadence = agg.avgCadence
        val maxCadence = agg.maxCadence

        // Calories (cumulative, so take the last value)
        val totalCalories = workoutData.last().caloriesKcal

        // Note: TSS, Load, and TE are NOT written to FIT file
        // Let Garmin calculate them using their Firstbeat algorithms

        val avgInclinePower = agg.avgInclinePower
        val avgRawPower = agg.avgRawPower

        // 1. File ID message (required first)
        writeFileIdMessage(encoder, startTimeMs, fitManufacturer, fitProductId, fitDeviceSerial)

        // 2. File Creator message
        writeFileCreatorMessage(encoder, fitSoftwareVersion)

        // 3. Device Info message
        writeDeviceInfoMessage(encoder, startTimeMs, fitManufacturer, fitProductId, fitDeviceSerial, fitSoftwareVersion)

        // 3b. Stryd developer fields (only if power or Stryd speed data exists)
        val hasPowerData = workoutData.any { it.powerWatts > 0 }
        val hasStrydSpeed = workoutData.any { it.strydSpeedKph > 0 }
        val strydDevFields = if (hasPowerData || hasStrydSpeed) {
            writeStrydDeveloperFieldDefinitions(encoder, userFtpWatts)
        } else null

        // 3c. HR sensor developer fields (one per registered sensor)
        // Detect which sensor indices have DFA alpha1 data
        val dfaSensorIndices = workoutData
            .flatMap { it.dfaAlpha1BySensor.keys }
            .filter { idx -> workoutData.any { (it.dfaAlpha1BySensor[idx] ?: -1.0) > 0 } }
            .toSet()
        val hrDevFields = writeHrDeveloperFieldDefinitions(encoder, hrSensors, dfaSensorIndices)
            .takeIf { it.isNotEmpty() }

        // 3d. tHUD-SpeedCalibration developer data ID is written on every export, including
        // when Stryd speed is present and raw/calibrated samples are absent. Stryd speed
        // field descriptions are added to this same ID.
        val treadmillDevFields = writeTreadmillDeveloperFieldDefinitions(
            encoder,
            hrSensors.size,
            paceCoefficient,
            speedCalibrationB,
            polynomialCoefficients,
            calibrationInclineMinPercent,
            calibrationInclineMaxPercent,
            includeStrydSpeed = hasStrydSpeed
        )

        // Developer data indices: 0 Stryd (when present), 1..N HR, N+1 treadmill, then Tymewear / alphaHRV.
        var nextDevIndex = (STRYD_DEV_DATA_INDEX + 1 + hrSensors.size + 1).toInt()
        val resolvedTymeId = tymewearId.ifBlank {
            workoutData.asReversed().firstOrNull { it.tymeDeviceName.isNotBlank() }?.tymeDeviceName.orEmpty()
        }.ifBlank { "TYME" }
        val tymeDevFields = if (workoutData.any { it.hasTymewearSample() }) {
            writeTymewearDeveloperFieldDefinitions(encoder, nextDevIndex.toShort(), resolvedTymeId)
                .also { nextDevIndex++ }
        } else null

        val alphaSensorIndex = preferredAlpha1SensorIndex(hrSensors, activeDfaSensorMac, workoutData)
        val alphaDevFields = if (workoutData.any { selectAlpha1(it, alphaSensorIndex) != null }) {
            writeAlphaHrvDeveloperFieldDefinitions(encoder, nextDevIndex.toShort())
        } else null

        // 4. Sport message (required for proper workout recognition)
        writeSportMessage(encoder)

        // 4b. Link this activity to a Garmin Connect workout when the run used an import.
        // Connect matches training_file.serial_number to the scheduled workoutId.
        writeTrainingFileMessage(encoder, startTimeMs, garminWorkoutId)

        // 4c. Workout definition (structured workouts only). Lap wkt_step_index
        // values refer to these Workout Step messages.
        val hasStructuredWorkout = workoutData.any { it.stepIndex >= 0 }
        val lapGroups = if (hasStructuredWorkout) StepBoundaryParser.groupByStep(workoutData) else emptyList()

        Log.d(TAG, "Workout steps check: hasStructuredWorkout=$hasStructuredWorkout, " +
            "executionSteps=${executionSteps?.size ?: "null"}, originalSteps=${originalSteps?.size ?: "null"}, lapGroups=${lapGroups.size}")

        if (!originalSteps.isNullOrEmpty()) {
            writeWorkoutDefinition(encoder, workoutName, originalSteps)
        }

        // Build mapping from flattened step index to original step index for lap references
        val flatToOriginalStepIndex = if (originalSteps != null) {
            buildFlatToOriginalStepIndexMap(originalSteps)
        } else {
            emptyMap()
        }

        // 5. Timer START event (required at workout start)
        writeTimerEvent(encoder, startTimeMs, isStart = true)

        // 6. Record messages interleaved with pause/resume events and HRV (in timestamp order)
        writeRecordsWithEvents(encoder, workoutData, pauseEvents, strydDevFields, hrDevFields, hrSensors, rrIntervals, treadmillDevFields, tymeDevFields, alphaDevFields, alphaSensorIndex, includeCourseGps)

        // 7. Timer STOP event at workout end (skip if already paused to avoid duplicate STOP_ALL)
        val endedWhilePaused = pauseEvents.isNotEmpty() &&
            pauseEvents.sortedBy { it.timestampMs }.last().isPause
        if (!endedWhilePaused) {
            writeTimerEvent(encoder, endTimeMs, isStart = false)
        }

        // 8. Lap messages - one per workout step, or single lap for free runs
        val numLaps = writeLapMessages(encoder, workoutData, startTimeMs, pauseEvents, executionSteps, flatToOriginalStepIndex, strydDevFields, tymeDevFields, treadmillDevFields, includeCourseGps)

        // Calculate session timer time (excludes pauses)
        val totalPausedMs = calculatePausedDuration(pauseEvents, startTimeMs, endTimeMs)
        val totalTimerMs = (totalDurationMs - totalPausedMs).coerceAtLeast(0)

        // 9. Session message (required)
        writeSessionMessage(
            encoder,
            workoutName = workoutName,
            startTimeMs = startTimeMs,
            endTimeMs = endTimeMs,
            totalElapsedMs = totalDurationMs,
            totalTimerMs = totalTimerMs,
            totalDistanceM = totalDistanceM,
            totalAscent = totalAscent,
            totalDescent = totalDescent,
            avgHeartRate = avgHeartRate,
            maxHeartRate = maxHeartRate,
            avgSpeed = avgSpeed,
            maxSpeed = maxSpeed,
            avgPower = avgPower,
            maxPower = maxPower,
            avgCadence = avgCadence,
            maxCadence = maxCadence,
            totalCalories = totalCalories,
            numLaps = numLaps,
            avgGrade = agg.avgIncline,
            avgInclinePower = avgInclinePower,
            avgRawPower = avgRawPower,
            avgStrydSpeedKph = agg.avgStrydSpeedKph,
            strydDevFields = strydDevFields,
            tymeDevFields = tymeDevFields,
            treadmillDevFields = treadmillDevFields,
            workoutData = workoutData,
            includeCourseGps = includeCourseGps
        )

        // 10. Time in Zone message (HR zone time distribution)
        writeTimeInZoneMessage(
            encoder,
            endTimeMs = endTimeMs,
            workoutData = workoutData,
            userLthr = userLthr,
            userHrRest = userHrRest,
            userFtpWatts = userFtpWatts
        )

        // 11. Activity message (required last before close)
        writeActivityMessage(encoder, startTimeMs, totalDurationMs, totalTimerMs)

        encoder.close()
    }

    private fun applyLapCoursePositions(
        lap: LapMesg,
        lapData: List<WorkoutDataPoint>,
        includeCourseGps: Boolean
    ) {
        if (!includeCourseGps) return
        val start = CourseGps.firstFix(lapData) ?: return
        val end = CourseGps.lastFix(lapData) ?: start
        lap.setStartPositionLat(CourseGps.degreesToSemicircles(start.courseLatitude!!))
        lap.setStartPositionLong(CourseGps.degreesToSemicircles(start.courseLongitude!!))
        lap.setEndPositionLat(CourseGps.degreesToSemicircles(end.courseLatitude!!))
        lap.setEndPositionLong(CourseGps.degreesToSemicircles(end.courseLongitude!!))
    }

    private fun applySessionCoursePositions(
        session: SessionMesg,
        workoutData: List<WorkoutDataPoint>,
        includeCourseGps: Boolean
    ) {
        if (!includeCourseGps) return
        val start = CourseGps.firstFix(workoutData) ?: return
        val end = CourseGps.lastFix(workoutData) ?: start
        session.setStartPositionLat(CourseGps.degreesToSemicircles(start.courseLatitude!!))
        session.setStartPositionLong(CourseGps.degreesToSemicircles(start.courseLongitude!!))
        session.setEndPositionLat(CourseGps.degreesToSemicircles(end.courseLatitude!!))
        session.setEndPositionLong(CourseGps.degreesToSemicircles(end.courseLongitude!!))
    }

    /**
     * Convert system time to FIT timestamp (seconds since 1989-12-31 00:00 UTC).
     * Clamps to 0 if system clock is set before FIT epoch to prevent negative timestamps.
     */
    private fun toFitTimestamp(systemTimeMs: Long): Long {
        if (systemTimeMs < FIT_EPOCH_OFFSET_MS) {
            Log.w(TAG, "System time before FIT epoch ($systemTimeMs), clamping to 0")
            return 0L
        }
        return (systemTimeMs - FIT_EPOCH_OFFSET_MS) / 1000
    }

    /**
     * Write a timer start or stop event.
     */
    private fun writeTimerEvent(encoder: FileEncoder, timestampMs: Long, isStart: Boolean) {
        val eventMesg = EventMesg()
        eventMesg.setTimestamp(DateTime(toFitTimestamp(timestampMs)))
        eventMesg.setEvent(Event.TIMER)
        eventMesg.setEventType(if (isStart) EventType.START else EventType.STOP_ALL)
        encoder.write(eventMesg)
    }

    /**
     * Write record messages interleaved with pause/resume events in timestamp order.
     * This is required for FIT file compliance - events must be in chronological order.
     */
    private fun writeRecordsWithEvents(
        encoder: FileEncoder,
        workoutData: List<WorkoutDataPoint>,
        pauseEvents: List<PauseEvent>,
        strydDevFields: StrydDevFields? = null,
        hrDevFields: Map<Int, HrSensorDevField>? = null,
        hrSensors: List<Pair<String, String>> = emptyList(),
        rrIntervals: List<Pair<Long, Float>>? = null,
        treadmillDevFields: TreadmillSpeedDevFields? = null,
        tymeDevFields: TymewearDevFields? = null,
        alphaDevFields: AlphaHrvDevFields? = null,
        alphaSensorIndex: Int = -1,
        includeCourseGps: Boolean = true
    ) {
        data class TimestampedItem(
            val timestampMs: Long,
            val isRecord: Boolean,
            val dataPoint: WorkoutDataPoint? = null,
            val pauseEvent: PauseEvent? = null,
            val sensorChangeIndex: Int = -1
        )

        val items = mutableListOf<TimestampedItem>()

        // Add all records
        for (dp in workoutData) {
            items.add(TimestampedItem(dp.timestampMs, isRecord = true, dataPoint = dp))
        }

        // Add all pause events
        for (pe in pauseEvents) {
            items.add(TimestampedItem(pe.timestampMs, isRecord = false, pauseEvent = pe))
        }

        // Add sensor-change DeviceInfo events for primary HR transitions (skip -1 = none/average)
        if (hrDevFields != null) {
            var prevIndex = -1
            for (dp in workoutData) {
                val idx = dp.primaryHrIndex
                if (idx != prevIndex && idx >= 0 && hrDevFields.containsKey(idx)) {
                    items.add(TimestampedItem(
                        timestampMs = dp.timestampMs,
                        isRecord = false,
                        sensorChangeIndex = idx
                    ))
                }
                prevIndex = idx
            }
        }

        // Sort by timestamp
        items.sortBy { it.timestampMs }

        // Write in order, interleaving HRV messages with records
        var rrCursor = 0
        var previousRecord: WorkoutDataPoint? = null
        for (item in items) {
            when {
                item.sensorChangeIndex >= 0 -> {
                    val devField = hrDevFields!![item.sensorChangeIndex]!!
                    val mac = hrSensors[item.sensorChangeIndex].first
                    writeHrSensorDeviceInfoMessage(
                        encoder, item.timestampMs, mac, devField.devDataIndex
                    )
                }
                item.isRecord -> {
                    // Before each record, drain pending RR intervals up to this timestamp.
                    // This places HrvMesg between the previous and current Record (Garmin pattern).
                    if (rrIntervals != null) {
                        rrCursor = writeInterleavedHrv(encoder, rrIntervals, rrCursor, item.timestampMs)
                    }
                    val dataPoint = item.dataPoint!!
                    val omitGps = previousRecord?.let { CourseGps.isTrackBreak(it, dataPoint) } == true
                    writeRecordMessage(
                        encoder, dataPoint, strydDevFields, hrDevFields, treadmillDevFields,
                        tymeDevFields, alphaDevFields, alphaSensorIndex,
                        includeCourseGps = includeCourseGps, omitGps = omitGps
                    )
                    previousRecord = dataPoint
                }
                else -> {
                    val pe = item.pauseEvent!!
                    val eventMesg = EventMesg()
                    eventMesg.setTimestamp(DateTime(toFitTimestamp(pe.timestampMs)))
                    eventMesg.setEvent(Event.TIMER)
                    eventMesg.setEventType(if (pe.isPause) EventType.STOP_ALL else EventType.START)
                    encoder.write(eventMesg)
                }
            }
        }
        // Flush any remaining RR intervals after the last record
        if (rrIntervals != null && rrCursor < rrIntervals.size) {
            rrCursor = writeInterleavedHrv(encoder, rrIntervals, rrCursor, Long.MAX_VALUE)
        }

        val rrCount = rrIntervals?.size ?: 0
        if (pauseEvents.isNotEmpty() || rrCount > 0) {
            Log.d(TAG, "Wrote ${workoutData.size} records interleaved with ${pauseEvents.size} pause/resume events" +
                if (rrCount > 0) " and $rrCount RR intervals" else "")
        }
    }

    /**
     * Calculate total paused duration (in ms) within a time range.
     * Handles partial overlaps where a pause started before or ended after the range.
     */
    private fun calculatePausedDuration(
        pauseEvents: List<PauseEvent>,
        rangeStartMs: Long,
        rangeEndMs: Long
    ): Long {
        if (pauseEvents.isEmpty()) return 0L

        var totalPausedMs = 0L
        var pauseStartMs: Long? = null

        for (event in pauseEvents.sortedBy { it.timestampMs }) {
            if (event.isPause) {
                // Start of a pause
                pauseStartMs = event.timestampMs
            } else if (pauseStartMs != null) {
                // End of a pause - calculate overlap with our range
                val pauseEndMs = event.timestampMs

                // Calculate overlap: max(rangeStart, pauseStart) to min(rangeEnd, pauseEnd)
                val overlapStart = maxOf(rangeStartMs, pauseStartMs)
                val overlapEnd = minOf(rangeEndMs, pauseEndMs)

                if (overlapStart < overlapEnd) {
                    totalPausedMs += overlapEnd - overlapStart
                }

                pauseStartMs = null
            }
        }

        // Handle case where pause is still active at end of range
        if (pauseStartMs != null && pauseStartMs < rangeEndMs) {
            val overlapStart = maxOf(rangeStartMs, pauseStartMs)
            totalPausedMs += rangeEndMs - overlapStart
        }

        return totalPausedMs
    }

    /**
     * Write lap messages - one per workout step, or single lap for free runs.
     * Returns the number of laps written.
     *
     * @param flatToOriginalStepIndex Maps flattened step index to original FIT step index.
     *                                Used so repeated steps reference the same original step.
     */
    private fun writeLapMessages(
        encoder: FileEncoder,
        workoutData: List<WorkoutDataPoint>,
        workoutStartTimeMs: Long,
        pauseEvents: List<PauseEvent>,
        executionSteps: List<ExecutionStep>?,
        flatToOriginalStepIndex: Map<Int, Int> = emptyMap(),
        strydDevFields: StrydDevFields? = null,
        tymeDevFields: TymewearDevFields? = null,
        treadmillDevFields: TreadmillSpeedDevFields? = null,
        includeCourseGps: Boolean = true
    ): Int {
        // Group data points by step index
        // stepIndex == -1 means free run (no structured workout)
        val hasStructuredWorkout = workoutData.any { it.stepIndex >= 0 }

        if (!hasStructuredWorkout) {
            // Free run - write single lap for entire workout
            writeSingleLap(encoder, workoutData, LapTrigger.SESSION_END, pauseEvents, lapIndex = 0, execStep = null, strydDevFields = strydDevFields, tymeDevFields = tymeDevFields, treadmillDevFields = treadmillDevFields, includeCourseGps = includeCourseGps)
            return 1
        }

        // Structured workout - create lap for each step using shared parser
        val lapGroups = StepBoundaryParser.groupByStep(workoutData)

        // Write a lap for each group
        lapGroups.forEachIndexed { index, lapData ->
            val isLastLap = index == lapGroups.size - 1
            // Get step index from data - this links the lap to the workout step
            val flatStepIndex = lapData.firstOrNull()?.stepIndex?.takeIf { it >= 0 }
            val execStep = flatStepIndex?.let { executionSteps?.getOrNull(it) }

            // Map flattened step index to original FIT step index
            // This allows repeated steps to reference the same original step
            val wktStepIndex = if (flatStepIndex != null && flatToOriginalStepIndex.isNotEmpty()) {
                flatToOriginalStepIndex[flatStepIndex]
            } else {
                flatStepIndex
            }

            // Determine lap trigger based on step duration type
            // Use TIME for time-based steps, DISTANCE for distance-based, SESSION_END for last
            val lapTrigger = when {
                isLastLap -> LapTrigger.SESSION_END
                execStep?.durationType == DurationType.TIME -> LapTrigger.TIME
                execStep?.durationType == DurationType.DISTANCE -> LapTrigger.DISTANCE
                else -> LapTrigger.MANUAL
            }

            // Get next lap's first data point for duration/distance calculation
            // Lap duration = next_lap_start - this_lap_start (not last_point - first_point + 1)
            val nextLapFirstPoint = if (!isLastLap) lapGroups[index + 1].firstOrNull() else null

            writeSingleLap(encoder, lapData, lapTrigger, pauseEvents, lapIndex = index, wktStepIndex = wktStepIndex, execStep = execStep, nextLapFirstPoint = nextLapFirstPoint, strydDevFields = strydDevFields, tymeDevFields = tymeDevFields, treadmillDevFields = treadmillDevFields, includeCourseGps = includeCourseGps)
        }

        return lapGroups.size
    }

    /**
     * Write a single lap message for the given data points.
     *
     * @param nextLapFirstPoint First data point of the next lap, used to calculate this lap's
     *                          duration and distance. Lap duration = next_start - this_start.
     */
    private fun writeSingleLap(
        encoder: FileEncoder,
        lapData: List<WorkoutDataPoint>,
        lapTrigger: LapTrigger,
        pauseEvents: List<PauseEvent>,
        lapIndex: Int,
        wktStepIndex: Int? = null,
        execStep: ExecutionStep? = null,
        nextLapFirstPoint: WorkoutDataPoint? = null,
        strydDevFields: StrydDevFields? = null,
        tymeDevFields: TymewearDevFields? = null,
        treadmillDevFields: TreadmillSpeedDevFields? = null,
        includeCourseGps: Boolean = true
    ) {
        if (lapData.isEmpty()) return

        val lapStartTimeMs = lapData.first().timestampMs
        // For duration calculation: use next lap's start if available, otherwise use last point
        val lapEndTimeMs = nextLapFirstPoint?.timestampMs ?: lapData.last().timestampMs

        // Lap duration = next_lap_first_timestamp - this_lap_first_timestamp
        // Single source of truth: actual measured duration from recording timestamps
        val lapElapsedMs = if (nextLapFirstPoint != null) {
            lapEndTimeMs - lapStartTimeMs  // next_start - this_start
        } else {
            lapData.last().timestampMs - lapStartTimeMs  // last lap: use last point
        }

        // Calculate timer time by excluding paused duration
        val pausedDurationMs = calculatePausedDuration(pauseEvents, lapStartTimeMs, lapEndTimeMs)
        val lapTimerMs = (lapElapsedMs - pausedDurationMs).coerceAtLeast(0)

        // Calculate distance for this lap
        // Use next lap's first point if available (same logic as duration)
        val lapStartDistanceM = lapData.first().distanceKm * 1000.0
        val lapEndDistanceM = if (nextLapFirstPoint != null) {
            nextLapFirstPoint.distanceKm * 1000.0
        } else {
            lapData.last().distanceKm * 1000.0
        }
        val lapDistanceM = lapEndDistanceM - lapStartDistanceM

        // Calculate elevation for this lap
        val lapStartElevation = lapData.first().elevationGainM
        val lapEndElevation = lapData.last().elevationGainM
        val lapAscent = (lapEndElevation - lapStartElevation).coerceAtLeast(0.0)
        val lapStartDescent = lapData.first().elevationLossM
        val lapEndDescent = lapData.last().elevationLossM
        val lapDescent = (lapEndDescent - lapStartDescent).coerceAtLeast(0.0)

        // Single-pass aggregation over lap data points
        val agg = aggregateData(lapData)
        val avgHeartRate = agg.avgHR
        val maxHeartRate = agg.maxHR
        val avgIncline = agg.avgIncline
        val avgSpeedKph = agg.avgSpeedKph

        // Use timer time for speed calculation (excludes pauses) - for FIT file
        val avgSpeed = if (lapTimerMs > 0) {
            lapDistanceM / (lapTimerMs / 1000.0)
        } else 0.0
        val maxSpeed = agg.maxSpeedMs
        val avgPower = agg.avgPower
        val maxPower = agg.maxPower
        val avgCadence = agg.avgCadence
        val maxCadence = agg.maxCadence
        val avgInclinePower = agg.avgInclinePower
        val avgRawPower = agg.avgRawPower

        // Calories for this lap (difference between first and last point)
        val lapStartCalories = lapData.first().caloriesKcal
        val lapEndCalories = lapData.last().caloriesKcal
        val lapCalories = lapEndCalories - lapStartCalories

        // Get step name if available
        val stepName = lapData.firstOrNull { it.stepName.isNotEmpty() }?.stepName ?: "Lap"

        // Log comprehensive lap stats with unique prefix for filtering
        // Format: TREADMILL_LAP_STATS | lap=N | step=NAME | duration=Xs | distance=Xm | speed=X.Xkph | incline=X.X% | hr=X | power=X(raw=X+incline=X) | cadence=X
        Log.i("TREADMILL_LAP_STATS", "lap=$lapIndex | step=$stepName | " +
            "duration=${lapTimerMs / 1000}s | distance=${lapDistanceM.toInt()}m | " +
            "speed=%.1fkph | incline=%.1f%% | hr=%.0f | ".format(avgSpeedKph, avgIncline, avgHeartRate) +
            "power=%.0f(raw=%.0f+incline=%.0f) | cadence=%.0f".format(avgPower, avgRawPower, avgInclinePower, avgCadence))

        // Determine intensity from step type
        val intensity = when (execStep?.type) {
            StepType.WARMUP -> Intensity.WARMUP
            StepType.COOLDOWN -> Intensity.COOLDOWN
            StepType.REST -> Intensity.REST
            StepType.RECOVER -> Intensity.RECOVERY
            StepType.RUN -> Intensity.ACTIVE
            else -> Intensity.ACTIVE
        }

        writeLapMessage(
            encoder,
            startTimeMs = lapStartTimeMs,
            endTimeMs = lapEndTimeMs,
            totalElapsedMs = lapElapsedMs,
            totalTimerMs = lapTimerMs,
            totalDistanceM = lapDistanceM,
            totalAscent = lapAscent,
            totalDescent = lapDescent,
            avgHeartRate = avgHeartRate,
            maxHeartRate = maxHeartRate,
            avgSpeed = avgSpeed,
            maxSpeed = maxSpeed,
            avgPower = avgPower,
            maxPower = maxPower,
            avgCadence = avgCadence,
            maxCadence = maxCadence,
            totalCalories = lapCalories,
            lapTrigger = lapTrigger,
            avgGrade = agg.avgIncline,
            avgInclinePower = avgInclinePower,
            avgRawPower = avgRawPower,
            avgStrydSpeedKph = agg.avgStrydSpeedKph,
            wktStepIndex = wktStepIndex,
            intensity = intensity,
            messageIndex = lapIndex,
            strydDevFields = strydDevFields,
            avgTymeMinuteVolume = agg.avgTymeMinuteVolume,
            tymeDevFields = tymeDevFields,
            treadmillDevFields = treadmillDevFields,
            lapData = lapData,
            includeCourseGps = includeCourseGps
        )
    }

    private fun writeFileIdMessage(
        encoder: FileEncoder,
        startTimeMs: Long,
        manufacturer: Int,
        productId: Int,
        serialNumber: Long
    ) {
        val fileId = FileIdMesg()
        fileId.setType(com.garmin.fit.File.ACTIVITY)
        fileId.setManufacturer(manufacturer)
        fileId.setProduct(productId)
        fileId.setSerialNumber(serialNumber)
        fileId.setTimeCreated(DateTime(toFitTimestamp(startTimeMs)))
        encoder.write(fileId)
    }

    private fun writeFileCreatorMessage(encoder: FileEncoder, softwareVersion: Int) {
        val fileCreator = FileCreatorMesg()
        fileCreator.setSoftwareVersion(softwareVersion)
        encoder.write(fileCreator)
    }

    private fun writeDeviceInfoMessage(
        encoder: FileEncoder,
        startTimeMs: Long,
        manufacturer: Int,
        productId: Int,
        serialNumber: Long,
        softwareVersion: Int
    ) {
        val deviceInfo = DeviceInfoMesg()
        deviceInfo.setTimestamp(DateTime(toFitTimestamp(startTimeMs)))
        deviceInfo.setManufacturer(manufacturer)
        deviceInfo.setProduct(productId)
        deviceInfo.setSerialNumber(serialNumber)
        deviceInfo.setSoftwareVersion(softwareVersion / 100f)
        deviceInfo.setDeviceIndex(DeviceIndex.CREATOR)
        deviceInfo.setSourceType(SourceType.LOCAL)
        encoder.write(deviceInfo)
    }

    /**
     * Write Sport message - defines the sport/sub-sport for the activity.
     * Required by some platforms for proper workout recognition.
     */
    private fun writeSportMessage(encoder: FileEncoder) {
        val sport = SportMesg()
        sport.setSport(Sport.RUNNING)
        sport.setSubSport(SubSport.TREADMILL)
        sport.setName("Treadmill")
        encoder.write(sport)
    }

    /**
     * Identify the Garmin Connect workout this activity executed.
     * Connect uses training_file.serial_number (the workoutId) plus the activity
     * date to mark the calendar workout complete. IDs that do not fit in FIT's
     * uint32z serial_number are skipped rather than truncated.
     */
    private fun writeTrainingFileMessage(
        encoder: FileEncoder,
        startTimeMs: Long,
        garminWorkoutId: Long?
    ) {
        val serial = garminWorkoutId ?: return
        if (serial <= 0L || serial > FIT_UINT32Z_MAX) {
            Log.w(TAG, "Skipping training_file; Garmin workoutId $serial does not fit FIT serial_number")
            return
        }
        val trainingFile = TrainingFileMesg()
        trainingFile.setTimestamp(DateTime(toFitTimestamp(startTimeMs)))
        trainingFile.setType(com.garmin.fit.File.WORKOUT)
        trainingFile.setManufacturer(DEFAULT_MANUFACTURER)
        trainingFile.setProduct(GARMIN_CONNECT_WORKOUT_PRODUCT)
        trainingFile.setSerialNumber(serial)
        trainingFile.setTimeCreated(DateTime(toFitTimestamp(startTimeMs)))
        encoder.write(trainingFile)
    }

    /**
     * Write the structured workout definition that lap wkt_step_index values refer to.
     * Repeat children are written before the REPEAT step, matching FIT workout files.
     */
    private fun writeWorkoutDefinition(
        encoder: FileEncoder,
        workoutName: String,
        originalSteps: List<WorkoutStep>
    ) {
        val ordered = fitOrderedWorkoutSteps(originalSteps)
        if (ordered.isEmpty()) return

        val workout = WorkoutMesg()
        workout.setWktName(workoutName)
        workout.setSport(Sport.RUNNING)
        workout.setSubSport(SubSport.TREADMILL)
        workout.setNumValidSteps(ordered.size)
        encoder.write(workout)

        ordered.forEachIndexed { index, step ->
            encoder.write(buildWorkoutStepMesg(index, step, ordered))
        }
    }

    private fun buildWorkoutStepMesg(
        messageIndex: Int,
        step: WorkoutStep,
        ordered: List<WorkoutStep>
    ): WorkoutStepMesg {
        val mesg = WorkoutStepMesg()
        mesg.setMessageIndex(messageIndex)
        mesg.setWktStepName(step.type.name.lowercase().replaceFirstChar { it.uppercase() })

        if (step.type == StepType.REPEAT) {
            val firstChildIndex = ordered.indexOfFirst { it.parentRepeatStepId == step.id }
            mesg.setDurationType(WktStepDuration.REPEAT_UNTIL_STEPS_CMPLT)
            mesg.setDurationStep(firstChildIndex.coerceAtLeast(0).toLong())
            mesg.setRepeatSteps((step.repeatCount ?: 1).coerceAtLeast(1).toLong())
            mesg.setTargetType(WktStepTarget.OPEN)
            return mesg
        }

        mesg.setIntensity(intensityForStep(step.type))
        when (step.durationType) {
            DurationType.TIME -> {
                val seconds = step.durationSeconds
                if (seconds != null && seconds > 0) {
                    mesg.setDurationType(WktStepDuration.TIME)
                    mesg.setDurationTime(seconds.toFloat())
                } else {
                    mesg.setDurationType(WktStepDuration.OPEN)
                }
            }
            DurationType.DISTANCE -> {
                val meters = step.durationMeters
                if (meters != null && meters > 0) {
                    mesg.setDurationType(WktStepDuration.DISTANCE)
                    mesg.setDurationDistance(meters.toFloat())
                } else {
                    mesg.setDurationType(WktStepDuration.OPEN)
                }
            }
        }

        if (step.paceTargetKph > 0.0) {
            val metersPerSecond = (step.paceTargetKph / 3.6).toFloat()
            mesg.setTargetType(WktStepTarget.SPEED)
            mesg.setTargetValue(0)
            mesg.setCustomTargetSpeedLow(metersPerSecond)
            mesg.setCustomTargetSpeedHigh(metersPerSecond)
        } else {
            mesg.setTargetType(WktStepTarget.OPEN)
        }
        return mesg
    }

    private fun intensityForStep(type: StepType): Intensity = when (type) {
        StepType.WARMUP -> Intensity.WARMUP
        StepType.RECOVER -> Intensity.RECOVERY
        StepType.REST -> Intensity.REST
        StepType.COOLDOWN -> Intensity.COOLDOWN
        StepType.RUN, StepType.REPEAT -> Intensity.ACTIVE
    }

    /**
     * FIT workout files list repeat children before the REPEAT step.
     * Database order is REPEAT, then children.
     */
    internal fun fitOrderedWorkoutSteps(originalSteps: List<WorkoutStep>): List<WorkoutStep> {
        val childrenByRepeatId = mutableMapOf<Long, MutableList<WorkoutStep>>()
        for (step in originalSteps) {
            step.parentRepeatStepId?.let { parentId ->
                childrenByRepeatId.getOrPut(parentId) { mutableListOf() }.add(step)
            }
        }

        val ordered = mutableListOf<WorkoutStep>()
        for (step in originalSteps) {
            if (step.parentRepeatStepId != null) continue
            if (step.type == StepType.REPEAT) {
                ordered.addAll(childrenByRepeatId[step.id] ?: emptyList())
                ordered.add(step)
            } else {
                ordered.add(step)
            }
        }
        return ordered
    }

    /**
     * Write Stryd developer data ID and field description messages.
     * These must appear after FileId/FileCreator/DeviceInfo but before any Record messages.
     *
     * Mimics the Stryd Connect IQ app's developer field format:
     * - Record-level Power (field 0, uint16, native override for power field 7)
     * - Lap-level Lap Power (field 10, uint16, native override for power field 7)
     * - Session-level CP/Critical Power (field 99, uint16)
     *
     * Stryd speed is written on the tHUD-SpeedCalibration developer data ID instead.
     * Field 1 under this app ID is Garmin Connect's "Heart Rate IQ" chart.
     */
    private fun writeStrydDeveloperFieldDefinitions(
        encoder: FileEncoder,
        userFtpWatts: Int
    ): StrydDevFields {
        // Developer Data ID — identifies the Stryd Connect IQ app
        val devDataId = DeveloperDataIdMesg()
        // setApplicationId(int, Byte) corrupts bytes > 127 (signed Byte → 0xFF invalid).
        // Use setFieldValue with unsigned Int values to write raw bytes correctly.
        for (i in STRYD_APP_UUID_BYTES.indices) {
            devDataId.setFieldValue(
                DeveloperDataIdMesg.ApplicationIdFieldNum, i,
                STRYD_APP_UUID_BYTES[i].toInt() and 0xFF
            )
        }
        devDataId.setDeveloperDataIndex(STRYD_DEV_DATA_INDEX)
        devDataId.setApplicationVersion(STRYD_APP_VERSION)
        encoder.write(devDataId)

        // Field: Power (record-level, overrides native power field 7)
        val recordPowerDesc = FieldDescriptionMesg()
        recordPowerDesc.setDeveloperDataIndex(STRYD_DEV_DATA_INDEX)
        recordPowerDesc.setFieldDefinitionNumber(STRYD_FIELD_POWER)
        recordPowerDesc.setFitBaseTypeId(FitBaseType.UINT16)
        recordPowerDesc.setFieldName(0, "Power")
        recordPowerDesc.setUnits(0, "Watts")
        recordPowerDesc.setNativeMesgNum(MesgNum.RECORD)
        recordPowerDesc.setNativeFieldNum(RecordMesg.PowerFieldNum.toShort())
        encoder.write(recordPowerDesc)

        // Field: Lap Power (lap-level, overrides native power field 7)
        val lapPowerDesc = FieldDescriptionMesg()
        lapPowerDesc.setDeveloperDataIndex(STRYD_DEV_DATA_INDEX)
        lapPowerDesc.setFieldDefinitionNumber(STRYD_FIELD_LAP_POWER)
        lapPowerDesc.setFitBaseTypeId(FitBaseType.UINT16)
        lapPowerDesc.setFieldName(0, "Lap Power")
        lapPowerDesc.setUnits(0, "Watts")
        lapPowerDesc.setNativeMesgNum(MesgNum.LAP)
        lapPowerDesc.setNativeFieldNum(RecordMesg.PowerFieldNum.toShort())
        encoder.write(lapPowerDesc)

        // Field: CP / Critical Power (session-level, no native override)
        val sessionCpDesc = FieldDescriptionMesg()
        sessionCpDesc.setDeveloperDataIndex(STRYD_DEV_DATA_INDEX)
        sessionCpDesc.setFieldDefinitionNumber(STRYD_FIELD_CP)
        sessionCpDesc.setFitBaseTypeId(FitBaseType.UINT16)
        sessionCpDesc.setFieldName(0, "CP")
        sessionCpDesc.setUnits(0, "Watts")
        sessionCpDesc.setNativeMesgNum(MesgNum.SESSION)
        encoder.write(sessionCpDesc)

        Log.d(TAG, "Wrote Stryd developer field definitions (Power, Lap Power, CP=${userFtpWatts}W)")

        return StrydDevFields(devDataId, recordPowerDesc, lapPowerDesc, sessionCpDesc, userFtpWatts)
    }

    /**
     * Write developer field definitions for every HR BLE sensor that reported at least one
     * non-zero reading. Each sensor gets its own DeveloperDataIdMesg (devDataIndex starting at 1,
     * since Stryd occupies 0) and field descriptors for BPM (fieldDefNum=0) and optionally
     * DFA alpha1 (fieldDefNum=1, UINT16 scale 1000).
     * Returns sensorIndex → HrSensorDevField map; empty if no multi-sensor HR data present.
     */
    private fun writeHrDeveloperFieldDefinitions(
        encoder: FileEncoder,
        hrSensors: List<Pair<String, String>>,
        dfaSensorIndices: Set<Int> = emptySet()
    ): Map<Int, HrSensorDevField> {
        if (hrSensors.isEmpty()) return emptyMap()

        val result = mutableMapOf<Int, HrSensorDevField>()

        for ((index, pair) in hrSensors.withIndex()) {
            val (mac, name) = pair
            // Stryd occupies devDataIndex 0; HR sensors start at 1
            val devDataIndex = (STRYD_DEV_DATA_INDEX + 1 + index).toShort()

            // Generate a deterministic 16-byte UUID from the MAC address.
            // UUID v3 (MD5-based) ensures a valid UUID that's stable across exports.
            val uuid = UUID.nameUUIDFromBytes("tHUD-HR:$mac".toByteArray())
            val uuidBytes = ByteArray(16)
            val msb = uuid.mostSignificantBits
            val lsb = uuid.leastSignificantBits
            for (i in 0..7) { uuidBytes[i] = (msb shr (56 - i * 8)).toByte() }
            for (i in 0..7) { uuidBytes[8 + i] = (lsb shr (56 - i * 8)).toByte() }

            val devDataId = DeveloperDataIdMesg()
            for (i in uuidBytes.indices) {
                devDataId.setFieldValue(
                    DeveloperDataIdMesg.ApplicationIdFieldNum, i, uuidBytes[i].toInt() and 0xFF
                )
            }
            devDataId.setDeveloperDataIndex(devDataIndex)
            devDataId.setApplicationVersion(1L)
            encoder.write(devDataId)

            // Field 0: HR value in bpm
            val fieldDesc = FieldDescriptionMesg()
            fieldDesc.setDeveloperDataIndex(devDataIndex)
            fieldDesc.setFieldDefinitionNumber(0.toShort())
            fieldDesc.setFitBaseTypeId(FitBaseType.UINT8)
            fieldDesc.setFieldName(0, name.ifEmpty { mac })
            fieldDesc.setUnits(0, "bpm")
            encoder.write(fieldDesc)

            // Field 1: DFA alpha1 (UINT16, scale 1000: 0.750 → 750)
            val dfaDesc = if (index in dfaSensorIndices) {
                val desc = FieldDescriptionMesg()
                desc.setDeveloperDataIndex(devDataIndex)
                desc.setFieldDefinitionNumber(1.toShort())
                desc.setFitBaseTypeId(FitBaseType.UINT16)
                desc.setFieldName(0, "DFA_${name.ifEmpty { mac }}")
                desc.setUnits(0, "")
                encoder.write(desc)
                desc
            } else null

            result[index] = HrSensorDevField(devDataId, fieldDesc, dfaDesc, devDataIndex)
        }

        Log.d(TAG, "Wrote HR developer field definitions for ${result.size} sensors (${dfaSensorIndices.size} with DFA)")
        return result
    }

    /**
     * Write the tHUD-SpeedCalibration developer data ID and its speed fields.
     * The ID is written for every export. Raw and calibrated treadmill speed are always
     * defined on it. Stryd speed (record, lap, session) is defined on the same ID when
     * [includeStrydSpeed] is true, including when a sample has no raw treadmill speed.
     * devDataIndex is placed after Stryd (0) and HR sensors (1..N).
     */
    private fun writeTreadmillDeveloperFieldDefinitions(
        encoder: FileEncoder,
        hrSensorCount: Int,
        calibrationA: Double,
        calibrationB: Double,
        polynomialCoefficients: DoubleArray? = null,
        calibrationInclineMinPercent: Double = 0.0,
        calibrationInclineMaxPercent: Double = 0.0,
        includeStrydSpeed: Boolean = false
    ): TreadmillSpeedDevFields {
        val devDataIndex = (STRYD_DEV_DATA_INDEX + 1 + hrSensorCount).toShort()

        // UUID v3 from "tHUD-SpeedCalibration" — stable across exports
        val uuid = UUID.nameUUIDFromBytes("tHUD-SpeedCalibration".toByteArray())
        val uuidBytes = ByteArray(16)
        val msb = uuid.mostSignificantBits
        val lsb = uuid.leastSignificantBits
        for (i in 0..7) { uuidBytes[i] = (msb shr (56 - i * 8)).toByte() }
        for (i in 0..7) { uuidBytes[8 + i] = (lsb shr (56 - i * 8)).toByte() }

        val devDataId = DeveloperDataIdMesg()
        for (i in uuidBytes.indices) {
            devDataId.setFieldValue(
                DeveloperDataIdMesg.ApplicationIdFieldNum, i,
                uuidBytes[i].toInt() and 0xFF
            )
        }
        devDataId.setDeveloperDataIndex(devDataIndex)
        devDataId.setApplicationVersion(1L)
        encoder.write(devDataId)

        val rawSpeedDesc = writeSpeedDescription(
            encoder, devDataIndex, THUD_FIELD_RAW_TREADMILL_SPEED, "Raw Treadmill Speed", MesgNum.RECORD
        )
        val calibratedSpeedDesc = writeSpeedDescription(
            encoder, devDataIndex, THUD_FIELD_CALIBRATED_SPEED, "Calibrated Treadmill Speed", MesgNum.RECORD
        )
        val recordStrydSpeedDesc = if (includeStrydSpeed) {
            writeSpeedDescription(
                encoder, devDataIndex, THUD_FIELD_STRYD_SPEED, "Stryd Speed", MesgNum.RECORD
            )
        } else null
        val lapStrydSpeedDesc = if (includeStrydSpeed) {
            writeSpeedDescription(
                encoder, devDataIndex, THUD_FIELD_LAP_STRYD_SPEED, "Avg Stryd Speed", MesgNum.LAP
            )
        } else null
        val sessionStrydSpeedDesc = if (includeStrydSpeed) {
            writeSpeedDescription(
                encoder, devDataIndex, THUD_FIELD_SESSION_STRYD_SPEED, "Avg Stryd Speed", MesgNum.SESSION
            )
        } else null

        Log.d(TAG, "Wrote tHUD speed developer fields at devDataIndex=$devDataIndex strydSpeed=$includeStrydSpeed")
        return TreadmillSpeedDevFields(
            devDataId,
            rawSpeedDesc,
            calibratedSpeedDesc,
            calibrationA,
            calibrationB,
            polynomialCoefficients,
            calibrationInclineMinPercent,
            calibrationInclineMaxPercent,
            recordStrydSpeedDesc,
            lapStrydSpeedDesc,
            sessionStrydSpeedDesc
        )
    }

    /** FLOAT32 m/s speed field with no scale, on the tHUD speed developer data ID. */
    private fun writeSpeedDescription(
        encoder: FileEncoder,
        devDataIndex: Short,
        fieldNumber: Short,
        name: String,
        nativeMesgNum: Int
    ): FieldDescriptionMesg {
        return writeFieldDescription(
            encoder,
            devDataIndex,
            fieldNumber,
            FitBaseType.FLOAT32,
            name,
            "m/s",
            nativeMesgNum
        )
    }

    /**
     * Sensor index whose DFA alpha1 is written to the alphaHRV `Alpha1` field.
     * Prefers the active DFA strap when it produced a value; otherwise the lowest index that did.
     */
    private fun preferredAlpha1SensorIndex(
        hrSensors: List<Pair<String, String>>,
        activeDfaSensorMac: String,
        workoutData: List<WorkoutDataPoint>
    ): Int {
        val active = hrSensors.indexOfFirst { it.first == activeDfaSensorMac }
        if (active >= 0 && workoutData.any { (it.dfaAlpha1BySensor[active] ?: -1.0) > 0.0 }) {
            return active
        }
        return workoutData
            .flatMap { it.dfaAlpha1BySensor.entries }
            .filter { it.value > 0.0 }
            .minOfOrNull { it.key } ?: -1
    }

    /** Positive alpha1 for [preferredIndex], or the lowest-index positive value on this sample. */
    private fun selectAlpha1(dataPoint: WorkoutDataPoint, preferredIndex: Int): Double? {
        if (preferredIndex >= 0) {
            val preferred = dataPoint.dfaAlpha1BySensor[preferredIndex]
            if (preferred != null && preferred > 0.0) return preferred
        }
        return dataPoint.dfaAlpha1BySensor.entries
            .filter { it.value > 0.0 }
            .minByOrNull { it.key }
            ?.value
    }

    private fun newDeveloperDataId(appId: ByteArray, devDataIndex: Short, version: Long): DeveloperDataIdMesg {
        val devDataId = DeveloperDataIdMesg()
        for (i in appId.indices) {
            // setApplicationId(int, Byte) corrupts bytes above 127. Pass an unsigned int.
            devDataId.setFieldValue(
                DeveloperDataIdMesg.ApplicationIdFieldNum, i, appId[i].toInt() and 0xFF
            )
        }
        devDataId.setDeveloperDataIndex(devDataIndex)
        devDataId.setApplicationVersion(version)
        return devDataId
    }

    private fun writeFieldDescription(
        encoder: FileEncoder,
        devDataIndex: Short,
        fieldNumber: Short,
        baseType: Short,
        name: String,
        units: String?,
        nativeMesgNum: Int
    ): FieldDescriptionMesg {
        val desc = FieldDescriptionMesg()
        desc.setDeveloperDataIndex(devDataIndex)
        desc.setFieldDefinitionNumber(fieldNumber)
        desc.setFitBaseTypeId(baseType)
        desc.setFieldName(0, name)
        if (units != null) desc.setUnits(0, units)
        desc.setNativeMesgNum(nativeMesgNum)
        encoder.write(desc)
        return desc
    }

    /** Attach a FLOAT32 speed developer field. The value is meters per second, with no scale. */
    private fun addSpeedMetersPerSecond(
        message: Mesg,
        description: FieldDescriptionMesg,
        developerDataId: DeveloperDataIdMesg,
        speedKph: Double
    ) {
        val field = DeveloperField(description, developerDataId)
        field.setValue((speedKph / 3.6).toFloat())
        message.addDeveloperField(field)
    }

    private fun writeTymewearDeveloperFieldDefinitions(
        encoder: FileEncoder,
        devDataIndex: Short,
        deviceId: String
    ): TymewearDevFields {
        val devDataId = newDeveloperDataId(TYMEWEAR_APP_UUID_BYTES, devDataIndex, TYMEWEAR_APP_VERSION)
        encoder.write(devDataId)

        val timestamp = writeFieldDescription(
            encoder, devDataIndex, TYME_FIELD_TIMESTAMP, FitBaseType.SINT32,
            "tyme_time_stamp", null, MesgNum.RECORD
        )
        val breathRate = writeFieldDescription(
            encoder, devDataIndex, TYME_FIELD_BREATH_RATE, FitBaseType.FLOAT32,
            "tyme_breath_rate", "brpm", MesgNum.RECORD
        )
        val tidal = writeFieldDescription(
            encoder, devDataIndex, TYME_FIELD_TIDAL_VOLUME, FitBaseType.UINT16,
            "tyme_tidal_volume", "vol/br", MesgNum.RECORD
        )
        val minute = writeFieldDescription(
            encoder, devDataIndex, TYME_FIELD_MINUTE_VOLUME, FitBaseType.UINT16,
            "tyme_minute_volume", "vol/min", MesgNum.RECORD
        )
        val lapMinute = writeFieldDescription(
            encoder, devDataIndex, TYME_FIELD_LAP_MINUTE_VOLUME, FitBaseType.UINT16,
            "tyme_minute_volume_LAP", "vol/min", MesgNum.LAP
        )
        val sessionId = writeFieldDescription(
            encoder, devDataIndex, TYME_FIELD_SESSION_ID, FitBaseType.STRING,
            "tymewear_id", null, MesgNum.SESSION
        )
        Log.d(TAG, "Wrote Tymewear developer fields at devDataIndex=$devDataIndex id=$deviceId")
        return TymewearDevFields(devDataId, timestamp, breathRate, tidal, minute, lapMinute, sessionId, deviceId)
    }

    private fun writeAlphaHrvDeveloperFieldDefinitions(
        encoder: FileEncoder,
        devDataIndex: Short
    ): AlphaHrvDevFields {
        val devDataId = newDeveloperDataId(ALPHAHVR_APP_UUID_BYTES, devDataIndex, ALPHAHVR_APP_VERSION)
        encoder.write(devDataId)
        val alpha1 = writeFieldDescription(
            encoder, devDataIndex, ALPHAHVR_FIELD_ALPHA1, FitBaseType.FLOAT32,
            "Alpha1", null, MesgNum.RECORD
        )
        Log.d(TAG, "Wrote alphaHRV Alpha1 developer field at devDataIndex=$devDataIndex")
        return AlphaHrvDevFields(devDataId, alpha1)
    }

    /**
     * Write a DeviceInfoMesg at the moment when a BLE HR sensor became the active primary.
     * Only written for actual BLE devices (not for AVERAGE mode transitions).
     */
    private fun writeHrSensorDeviceInfoMessage(
        encoder: FileEncoder,
        timestampMs: Long,
        mac: String,
        deviceIndex: Short
    ) {
        val info = DeviceInfoMesg()
        info.setTimestamp(DateTime(toFitTimestamp(timestampMs)))
        info.setDeviceIndex(deviceIndex)
        info.setManufacturer(Manufacturer.INVALID)
        // Derive a serial from the last 4 MAC bytes for stable identification
        val macParts = mac.split(":")
        val serial = if (macParts.size == 6) {
            macParts.takeLast(4).joinToString("").toLongOrNull(16) ?: 0L
        } else 0L
        info.setSerialNumber(serial)
        info.setSourceType(SourceType.BLUETOOTH_LOW_ENERGY)
        encoder.write(info)
    }

    private fun writeRecordMessage(
        encoder: FileEncoder,
        dataPoint: WorkoutDataPoint,
        strydDevFields: StrydDevFields? = null,
        hrDevFields: Map<Int, HrSensorDevField>? = null,
        treadmillDevFields: TreadmillSpeedDevFields? = null,
        tymeDevFields: TymewearDevFields? = null,
        alphaDevFields: AlphaHrvDevFields? = null,
        alphaSensorIndex: Int = -1,
        includeCourseGps: Boolean = true,
        omitGps: Boolean = false
    ) {
        val record = RecordMesg()
        record.setTimestamp(DateTime(toFitTimestamp(dataPoint.timestampMs)))

        // Activity type - running for treadmill
        record.setActivityType(ActivityType.RUNNING)

        // Heart rate (bpm)
        if (dataPoint.heartRateBpm > 0) {
            record.setHeartRate(dataPoint.heartRateBpm.toInt().toShort())
        }

        // Speed (m/s) - FIT uses enhanced_speed field
        val speedMs = dataPoint.speedKph / 3.6
        record.setEnhancedSpeed(speedMs.toFloat())

        // Distance (meters) - cumulative
        record.setDistance(dataPoint.distanceKm.toFloat() * 1000f)

        // Grade (percent) - treadmill incline
        record.setGrade(dataPoint.inclinePercent.toFloat())

        // Course Mode stamps real GPX coordinates and elevation on each sample.
        // Non-course runs keep net treadmill elevation (climb minus descent) as altitude.
        if (includeCourseGps && !omitGps && CourseGps.hasFix(dataPoint)) {
            record.setPositionLat(CourseGps.degreesToSemicircles(dataPoint.courseLatitude!!))
            record.setPositionLong(CourseGps.degreesToSemicircles(dataPoint.courseLongitude!!))
            val courseEle = dataPoint.courseElevationM
            if (courseEle != null && courseEle.isFinite()) {
                setRecordAltitude(record, courseEle)
            } else {
                setRecordAltitude(record, treadmillAltitudeM(dataPoint))
            }
        } else {
            val courseEle = dataPoint.courseElevationM
            if (includeCourseGps && !omitGps && courseEle != null && courseEle.isFinite()) {
                setRecordAltitude(record, courseEle)
            } else {
                setRecordAltitude(record, treadmillAltitudeM(dataPoint))
            }
        }

        // Running power from foot pod (watts)
        if (dataPoint.powerWatts > 0) {
            record.setPower(dataPoint.powerWatts.toInt())
        }

        // Cadence from foot pod (already in strides/min which is what FIT uses)
        if (dataPoint.cadenceSpm > 0) {
            record.setCadence(dataPoint.cadenceSpm.toShort())
        }

        // Stryd power stays on the Stryd Connect IQ developer data ID.
        if (strydDevFields != null) {
            val powerField = DeveloperField(strydDevFields.recordPowerFieldDesc, strydDevFields.devDataIdMesg)
            powerField.setValue(dataPoint.powerWatts.toInt())
            record.addDeveloperField(powerField)
        }

        // Stryd speed is on the tHUD-SpeedCalibration developer data ID (field 2).
        val treadmill = treadmillDevFields
        val recordStrydDesc = treadmill?.recordStrydSpeedFieldDesc
        if (treadmill != null && recordStrydDesc != null && dataPoint.strydSpeedKph > 0) {
            addSpeedMetersPerSecond(record, recordStrydDesc, treadmill.devDataIdMesg, dataPoint.strydSpeedKph)
        }

        // HR sensor developer fields: BPM + DFA alpha1 per sensor
        hrDevFields?.forEach { (sensorIndex, devField) ->
            // BPM field
            val bpm = dataPoint.allHrSensors[sensorIndex] ?: return@forEach
            if (bpm <= 0) return@forEach
            val field = DeveloperField(devField.recordFieldDesc, devField.devDataIdMesg)
            field.setValue(bpm)
            record.addDeveloperField(field)

            // DFA alpha1 field (UINT16, scale 1000)
            val dfaDesc = devField.dfaFieldDesc
            if (dfaDesc != null) {
                val alpha1 = dataPoint.dfaAlpha1BySensor[sensorIndex]
                if (alpha1 != null && alpha1 > 0) {
                    val dfaField = DeveloperField(dfaDesc, devField.devDataIdMesg)
                    dfaField.setValue((alpha1 * 1000).toInt())
                    record.addDeveloperField(dfaField)
                }
            }
        }

        // tHUD treadmill speed developer fields (raw + calibrated), same developer data ID as Stryd speed
        if (treadmill != null && dataPoint.rawTreadmillSpeedKph > 0) {
            addSpeedMetersPerSecond(
                record, treadmill.rawSpeedFieldDesc, treadmill.devDataIdMesg, dataPoint.rawTreadmillSpeedKph
            )

            // Calibrated speed uses the polynomial model when available, otherwise linear a*raw+b
            val calibratedKph = if (treadmill.polynomialCoefficients != null) {
                val clampedIncline = dataPoint.rawTreadmillInclinePercent.coerceIn(
                    treadmill.calibrationInclineMinPercent,
                    treadmill.calibrationInclineMaxPercent
                )
                val sinTheta = PaceConverter.inclinePercentToSin(clampedIncline)
                SpeedCalibrationManager.evaluatePolynomial(
                    treadmill.polynomialCoefficients, dataPoint.rawTreadmillSpeedKph, sinTheta
                )
            } else {
                dataPoint.rawTreadmillSpeedKph * treadmill.calibrationA + treadmill.calibrationB
            }
            addSpeedMetersPerSecond(record, treadmill.calibratedSpeedFieldDesc, treadmill.devDataIdMesg, calibratedKph)
        }

        // Tymewear breath summary (unscaled). Omitted on samples with no strap data.
        if (tymeDevFields != null && dataPoint.hasTymewearSample()) {
            val timestampField = DeveloperField(tymeDevFields.timestampFieldDesc, tymeDevFields.devDataIdMesg)
            timestampField.setValue(TymewearProtocol.timestampSint32(dataPoint.tymeTimestampTicks))
            record.addDeveloperField(timestampField)

            val rateField = DeveloperField(tymeDevFields.breathRateFieldDesc, tymeDevFields.devDataIdMesg)
            rateField.setValue(dataPoint.tymeBreathRateBrpm.toFloat())
            record.addDeveloperField(rateField)

            val tidalField = DeveloperField(tymeDevFields.tidalVolumeFieldDesc, tymeDevFields.devDataIdMesg)
            tidalField.setValue(dataPoint.tymeTidalVolume)
            record.addDeveloperField(tidalField)

            val minuteField = DeveloperField(tymeDevFields.minuteVolumeFieldDesc, tymeDevFields.devDataIdMesg)
            minuteField.setValue(TymewearProtocol.minuteVolumeUint16(dataPoint.tymeMinuteVolume))
            record.addDeveloperField(minuteField)
        }

        // alphaHRV Alpha1 (float32, unscaled). tHUD's per-sensor UINT16×1000 DFA fields stay as well.
        if (alphaDevFields != null) {
            val alpha1 = selectAlpha1(dataPoint, alphaSensorIndex)
            if (alpha1 != null) {
                val alphaField = DeveloperField(alphaDevFields.alpha1FieldDesc, alphaDevFields.devDataIdMesg)
                alphaField.setValue(alpha1.toFloat())
                record.addDeveloperField(alphaField)
            }
        }

        encoder.write(record)
    }

    /**
     * Write interleaved HRV messages for RR intervals up to (exclusive) a timestamp bound.
     * Each HrvMesg holds up to 5 RR interval values (in seconds).
     * Returns the updated cursor position.
     */
    private fun writeInterleavedHrv(
        encoder: FileEncoder,
        rrIntervals: List<Pair<Long, Float>>,
        fromIndex: Int,
        beforeTimestampMs: Long
    ): Int {
        var i = fromIndex
        while (i < rrIntervals.size && rrIntervals[i].first < beforeTimestampMs) {
            val hrv = HrvMesg()
            val batchEnd = minOf(i + 5, rrIntervals.size)
            var slot = 0
            while (i < batchEnd && rrIntervals[i].first < beforeTimestampMs) {
                hrv.setTime(slot, rrIntervals[i].second)
                i++; slot++
            }
            encoder.write(hrv)
        }
        return i
    }

    private fun writeLapMessage(
        encoder: FileEncoder,
        startTimeMs: Long,
        endTimeMs: Long,
        totalElapsedMs: Long,
        totalTimerMs: Long,
        totalDistanceM: Double,
        totalAscent: Double,
        totalDescent: Double = 0.0,
        avgHeartRate: Double,
        maxHeartRate: Double,
        avgSpeed: Double,
        maxSpeed: Double,
        avgPower: Double = 0.0,
        maxPower: Double = 0.0,
        avgCadence: Double = 0.0,
        maxCadence: Int = 0,
        totalCalories: Double = 0.0,
        lapTrigger: LapTrigger = LapTrigger.SESSION_END,
        avgGrade: Double = 0.0,
        avgInclinePower: Double = 0.0,
        avgRawPower: Double = 0.0,
        avgStrydSpeedKph: Double = 0.0,
        wktStepIndex: Int? = null,
        intensity: Intensity = Intensity.ACTIVE,
        messageIndex: Int = 0,
        strydDevFields: StrydDevFields? = null,
        avgTymeMinuteVolume: Double = 0.0,
        tymeDevFields: TymewearDevFields? = null,
        treadmillDevFields: TreadmillSpeedDevFields? = null,
        lapData: List<WorkoutDataPoint> = emptyList(),
        includeCourseGps: Boolean = true
    ) {
        val lap = LapMesg()
        lap.setMessageIndex(messageIndex)
        lap.setTimestamp(DateTime(toFitTimestamp(endTimeMs)))
        lap.setStartTime(DateTime(toFitTimestamp(startTimeMs)))
        lap.setTotalElapsedTime((totalElapsedMs / 1000.0).toFloat())
        lap.setTotalTimerTime((totalTimerMs / 1000.0).toFloat())
        lap.setTotalDistance(totalDistanceM.toFloat())
        lap.setTotalAscent(totalAscentMeters(totalAscent))
        lap.setTotalDescent(totalDescentMeters(totalDescent))
        lap.setAvgGrade(avgGrade.toFloat())

        if (avgHeartRate > 0) {
            lap.setAvgHeartRate(avgHeartRate.toInt().toShort())
        }
        if (maxHeartRate > 0) {
            lap.setMaxHeartRate(maxHeartRate.toInt().toShort())
        }

        lap.setEnhancedAvgSpeed(avgSpeed.toFloat())
        lap.setEnhancedMaxSpeed(maxSpeed.toFloat())

        // Power metrics from foot pod
        if (avgPower > 0) {
            lap.setAvgPower(avgPower.toInt())
        }
        if (maxPower > 0) {
            lap.setMaxPower(maxPower.toInt())
        }

        // Cadence metrics (already in strides/min which is what FIT uses)
        if (avgCadence > 0) {
            lap.setAvgRunningCadence(avgCadence.toInt().toShort())
        }
        if (maxCadence > 0) {
            lap.setMaxRunningCadence(maxCadence.toShort())
        }

        // Calories
        if (totalCalories > 0) {
            lap.setTotalCalories(totalCalories.toInt())
        }

        lap.setEvent(Event.LAP)
        lap.setEventType(EventType.STOP)
        lap.setLapTrigger(lapTrigger)
        lap.setSport(Sport.RUNNING)
        lap.setSubSport(SubSport.TREADMILL)
        lap.setIntensity(intensity)
        applyLapCoursePositions(lap, lapData, includeCourseGps)

        // Link lap to workout step (critical for Garmin/Stryd to recognize structured workouts)
        if (wktStepIndex != null) {
            lap.setWktStepIndex(wktStepIndex)
        }

        // Stryd developer field: Lap Power
        if (strydDevFields != null && avgPower > 0) {
            val devField = DeveloperField(strydDevFields.lapPowerFieldDesc, strydDevFields.devDataIdMesg)
            devField.setValue(avgPower.toInt())
            lap.addDeveloperField(devField)
        }

        // Lap avg Stryd speed on the tHUD-SpeedCalibration developer data ID
        val lapSpeedDesc = treadmillDevFields?.lapStrydSpeedFieldDesc
        if (treadmillDevFields != null && lapSpeedDesc != null && avgStrydSpeedKph > 0) {
            addSpeedMetersPerSecond(lap, lapSpeedDesc, treadmillDevFields.devDataIdMesg, avgStrydSpeedKph)
        }

        if (tymeDevFields != null && avgTymeMinuteVolume > 0.0) {
            val devField = DeveloperField(tymeDevFields.lapMinuteVolumeFieldDesc, tymeDevFields.devDataIdMesg)
            devField.setValue(TymewearProtocol.minuteVolumeUint16(avgTymeMinuteVolume))
            lap.addDeveloperField(devField)
        }

        encoder.write(lap)
    }

    private fun writeSessionMessage(
        encoder: FileEncoder,
        workoutName: String,
        startTimeMs: Long,
        endTimeMs: Long,
        totalElapsedMs: Long,
        totalTimerMs: Long,
        totalDistanceM: Double,
        totalAscent: Double,
        totalDescent: Double = 0.0,
        avgHeartRate: Double,
        maxHeartRate: Double,
        avgSpeed: Double,
        maxSpeed: Double,
        avgPower: Double = 0.0,
        maxPower: Double = 0.0,
        avgCadence: Double = 0.0,
        maxCadence: Int = 0,
        totalCalories: Double = 0.0,
        numLaps: Int = 1,
        avgGrade: Double = 0.0,
        avgInclinePower: Double = 0.0,
        avgRawPower: Double = 0.0,
        avgStrydSpeedKph: Double = 0.0,
        strydDevFields: StrydDevFields? = null,
        tymeDevFields: TymewearDevFields? = null,
        treadmillDevFields: TreadmillSpeedDevFields? = null,
        workoutData: List<WorkoutDataPoint> = emptyList(),
        includeCourseGps: Boolean = true
    ) {
        val session = SessionMesg()
        session.setTimestamp(DateTime(toFitTimestamp(endTimeMs)))
        session.setStartTime(DateTime(toFitTimestamp(startTimeMs)))
        session.setTotalElapsedTime((totalElapsedMs / 1000.0).toFloat())
        session.setTotalTimerTime((totalTimerMs / 1000.0).toFloat())
        session.setTotalDistance(totalDistanceM.toFloat())
        session.setTotalAscent(totalAscentMeters(totalAscent))
        session.setTotalDescent(totalDescentMeters(totalDescent))
        session.setAvgGrade(avgGrade.toFloat())

        if (avgHeartRate > 0) {
            session.setAvgHeartRate(avgHeartRate.toInt().toShort())
        }
        if (maxHeartRate > 0) {
            session.setMaxHeartRate(maxHeartRate.toInt().toShort())
        }

        session.setEnhancedAvgSpeed(avgSpeed.toFloat())
        session.setEnhancedMaxSpeed(maxSpeed.toFloat())

        // Power metrics from foot pod
        if (avgPower > 0) {
            session.setAvgPower(avgPower.toInt())
        }
        if (maxPower > 0) {
            session.setMaxPower(maxPower.toInt())
        }

        // Cadence metrics (already in strides/min which is what FIT uses)
        if (avgCadence > 0) {
            session.setAvgRunningCadence(avgCadence.toInt().toShort())
        }
        if (maxCadence > 0) {
            session.setMaxRunningCadence(maxCadence.toShort())
        }

        // Calories
        if (totalCalories > 0) {
            session.setTotalCalories(totalCalories.toInt())
        }

        // Note: TSS, Load, and TE are NOT written - let Garmin calculate them
        // Garmin's Firstbeat algorithms produce different (usually higher) values

        if (avgRawPower > 0 || avgInclinePower != 0.0) {
            Log.d(TAG, "Session power breakdown: avg_raw=${avgRawPower.toInt()}W, avg_incline=${avgInclinePower.toInt()}W")
        }

        session.setSport(Sport.RUNNING)
        session.setSubSport(SubSport.TREADMILL)
        applySessionCoursePositions(session, workoutData, includeCourseGps)
        session.setFirstLapIndex(0)
        session.setNumLaps(numLaps)
        session.setEvent(Event.SESSION)
        session.setEventType(EventType.STOP)
        session.setTrigger(SessionTrigger.ACTIVITY_END)

        // Stryd developer field: CP (Critical Power ≈ FTP)
        if (strydDevFields != null && avgPower > 0) {
            val devField = DeveloperField(strydDevFields.sessionCpFieldDesc, strydDevFields.devDataIdMesg)
            devField.setValue(strydDevFields.userFtpWatts)
            session.addDeveloperField(devField)
        }

        // Session avg Stryd speed on the tHUD-SpeedCalibration developer data ID
        val sessionSpeedDesc = treadmillDevFields?.sessionStrydSpeedFieldDesc
        if (treadmillDevFields != null && sessionSpeedDesc != null && avgStrydSpeedKph > 0) {
            addSpeedMetersPerSecond(session, sessionSpeedDesc, treadmillDevFields.devDataIdMesg, avgStrydSpeedKph)
        }

        if (tymeDevFields != null) {
            val devField = DeveloperField(tymeDevFields.sessionIdFieldDesc, tymeDevFields.devDataIdMesg)
            devField.setValue(tymeDevFields.deviceId)
            session.addDeveloperField(devField)
        }

        encoder.write(session)
    }

    /**
     * Write Time in Zone message - records time spent in each HR/Power zone.
     * This data helps Garmin calculate training metrics and display zone distribution.
     *
     * @param endTimeMs Timestamp of the last data point
     * @param workoutData All recorded data points for zone calculation
     * @param userLthr User's Lactate Threshold HR for zone boundaries
     * @param userHrRest User's resting HR
     * @param userFtpWatts User's FTP for power zones
     */
    private fun writeTimeInZoneMessage(
        encoder: FileEncoder,
        endTimeMs: Long,
        workoutData: List<WorkoutDataPoint>,
        userLthr: Int,
        userHrRest: Int,
        userFtpWatts: Int
    ) {
        // Calculate time in each HR zone (7 zones: indices 0-6)
        // We use 5 standard zones (1-5) mapped to indices 0-4, with indices 5-6 unused
        val hrZoneTimeMs = LongArray(7) { 0L }

        // Zone boundaries come from user settings. Unit tests encode without a Context and use defaults.
        val prefs = context?.getSharedPreferences(SettingsManager.PREFS_NAME, android.content.Context.MODE_PRIVATE)
        fun readZonePercent(key: String, default: Int): Int {
            val stored = prefs ?: return default
            return SettingsManager.getFloatOrInt(stored, key, default).toInt()
        }
        val z2StartPercent = readZonePercent(
            SettingsManager.PREF_HR_ZONE2_START_PERCENT, SettingsManager.DEFAULT_HR_ZONE2_START_PERCENT
        )
        val z3StartPercent = readZonePercent(
            SettingsManager.PREF_HR_ZONE3_START_PERCENT, SettingsManager.DEFAULT_HR_ZONE3_START_PERCENT
        )
        val z4StartPercent = readZonePercent(
            SettingsManager.PREF_HR_ZONE4_START_PERCENT, SettingsManager.DEFAULT_HR_ZONE4_START_PERCENT
        )
        val z5StartPercent = readZonePercent(
            SettingsManager.PREF_HR_ZONE5_START_PERCENT, SettingsManager.DEFAULT_HR_ZONE5_START_PERCENT
        )

        // Max HR derived from LTHR (LTHR is typically ~90% of max HR)
        val userMaxHr = (userLthr * 1.1).toInt()

        // Garmin uses 7 HR zones (indices 0-6) with 6 boundaries defining upper limits.
        // Zone boundaries are in BPM. Each boundary is the HIGH limit of that zone.
        // To get zone N high boundary: convert zone N+1 START percent to BPM, then subtract 1.
        val z0MaxPercent = (z2StartPercent - 20).coerceAtLeast(50).toDouble()  // ~60% LTHR
        val z0MaxBpm = HeartRateZones.percentToBpm(z0MaxPercent, userLthr).toShort()
        val z1MaxBpm = (HeartRateZones.percentToBpm(z2StartPercent.toDouble(), userLthr) - 1).toShort()
        val z2MaxBpm = (HeartRateZones.percentToBpm(z3StartPercent.toDouble(), userLthr) - 1).toShort()
        val z3MaxBpm = (HeartRateZones.percentToBpm(z4StartPercent.toDouble(), userLthr) - 1).toShort()
        val z4MaxBpm = (HeartRateZones.percentToBpm(z5StartPercent.toDouble(), userLthr) - 1).toShort()
        val z5MaxBpm = userMaxHr.toShort()

        // Track time between consecutive samples using Garmin's 7-zone model
        var lastTimestampMs: Long? = null
        for (dp in workoutData) {
            if (lastTimestampMs != null && dp.heartRateBpm > 0) {
                val intervalMs = dp.timestampMs - lastTimestampMs
                val hrBpm = dp.heartRateBpm.toInt()

                // Classify into Garmin's 7-zone model (indices 0-6) using BPM boundaries
                val zoneIndex = when {
                    hrBpm <= z0MaxBpm -> 0  // Zone 0: warmup/rest
                    hrBpm <= z1MaxBpm -> 1  // Zone 1: easy
                    hrBpm <= z2MaxBpm -> 2  // Zone 2: aerobic
                    hrBpm <= z3MaxBpm -> 3  // Zone 3: tempo
                    hrBpm <= z4MaxBpm -> 4  // Zone 4: threshold
                    hrBpm <= z5MaxBpm -> 5  // Zone 5: VO2max
                    else -> 6               // Zone 6: anaerobic (above max)
                }
                hrZoneTimeMs[zoneIndex] += intervalMs
            }
            lastTimestampMs = dp.timestampMs
        }

        // Calculate time in each Power zone (if power data available)
        val powerZoneTimeMs = LongArray(7) { 0L }
        val hasPowerData = workoutData.any { it.powerWatts > 0 }

        // Read power zone boundaries once (used for both time calculation and FIT boundary fields)
        val pz2StartPercent: Int
        val pz3StartPercent: Int
        val pz4StartPercent: Int
        val pz5StartPercent: Int
        val pz6StartPercent: Int
        val pz0MaxWatts: Int
        val pz1MaxWatts: Int
        val pz2MaxWatts: Int
        val pz3MaxWatts: Int
        val pz4MaxWatts: Int
        val pz5MaxWatts: Int

        if (hasPowerData) {
            // Read power zone boundaries from user settings (zone START percentages of FTP)
            pz2StartPercent = readZonePercent(
                SettingsManager.PREF_POWER_ZONE2_START_PERCENT, SettingsManager.DEFAULT_POWER_ZONE2_START_PERCENT
            )
            pz3StartPercent = readZonePercent(
                SettingsManager.PREF_POWER_ZONE3_START_PERCENT, SettingsManager.DEFAULT_POWER_ZONE3_START_PERCENT
            )
            pz4StartPercent = readZonePercent(
                SettingsManager.PREF_POWER_ZONE4_START_PERCENT, SettingsManager.DEFAULT_POWER_ZONE4_START_PERCENT
            )
            pz5StartPercent = readZonePercent(
                SettingsManager.PREF_POWER_ZONE5_START_PERCENT, SettingsManager.DEFAULT_POWER_ZONE5_START_PERCENT
            )
            pz6StartPercent = pz5StartPercent + 15  // Typically ~120% FTP

            // Convert zone START percentages to zone HIGH boundaries in watts
            // Zone N high = Zone N+1 start watts - 1
            pz0MaxWatts = PowerZones.percentToWatts((pz2StartPercent - 20).coerceAtLeast(30).toDouble(), userFtpWatts)
            pz1MaxWatts = PowerZones.percentToWatts(pz2StartPercent.toDouble(), userFtpWatts) - 1
            pz2MaxWatts = PowerZones.percentToWatts(pz3StartPercent.toDouble(), userFtpWatts) - 1
            pz3MaxWatts = PowerZones.percentToWatts(pz4StartPercent.toDouble(), userFtpWatts) - 1
            pz4MaxWatts = PowerZones.percentToWatts(pz5StartPercent.toDouble(), userFtpWatts) - 1
            pz5MaxWatts = PowerZones.percentToWatts(pz6StartPercent.toDouble(), userFtpWatts) - 1

            lastTimestampMs = null
            for (dp in workoutData) {
                if (lastTimestampMs != null && dp.powerWatts > 0) {
                    val intervalMs = dp.timestampMs - lastTimestampMs
                    val watts = dp.powerWatts.toInt()

                    // Classify into 7-zone model (indices 0-6) using watts boundaries
                    val zoneIndex = when {
                        watts <= pz0MaxWatts -> 0  // Zone 0: recovery
                        watts <= pz1MaxWatts -> 1  // Zone 1: endurance
                        watts <= pz2MaxWatts -> 2  // Zone 2: tempo
                        watts <= pz3MaxWatts -> 3  // Zone 3: threshold
                        watts <= pz4MaxWatts -> 4  // Zone 4: VO2max
                        watts <= pz5MaxWatts -> 5  // Zone 5: anaerobic
                        else -> 6                  // Zone 6: neuromuscular
                    }
                    powerZoneTimeMs[zoneIndex] += intervalMs
                }
                lastTimestampMs = dp.timestampMs
            }
        } else {
            pz0MaxWatts = 0; pz1MaxWatts = 0; pz2MaxWatts = 0
            pz3MaxWatts = 0; pz4MaxWatts = 0; pz5MaxWatts = 0
        }

        val timeInZone = TimeInZoneMesg()
        timeInZone.setTimestamp(DateTime(toFitTimestamp(endTimeMs)))

        // Reference the session message (mesg_num for session = 18)
        timeInZone.setReferenceMesg(MesgNum.SESSION)
        timeInZone.setReferenceIndex(0)  // First (only) session

        // Set time in HR zones (values in seconds with scale 1000 = milliseconds)
        // The SDK handles the scale conversion internally
        for (i in 0 until 7) {
            timeInZone.setTimeInHrZone(i, hrZoneTimeMs[i] / 1000.0f)
        }

        // Set HR zone boundaries (upper boundary for each zone in BPM)
        // Garmin uses 6 boundaries: indices 0-5 for zones 0-5
        timeInZone.setHrZoneHighBoundary(0, z0MaxBpm)
        timeInZone.setHrZoneHighBoundary(1, z1MaxBpm)
        timeInZone.setHrZoneHighBoundary(2, z2MaxBpm)
        timeInZone.setHrZoneHighBoundary(3, z3MaxBpm)
        timeInZone.setHrZoneHighBoundary(4, z4MaxBpm)
        timeInZone.setHrZoneHighBoundary(5, z5MaxBpm)

        // Set HR calculation type (LTHR-based)
        timeInZone.setHrCalcType(HrZoneCalc.PERCENT_LTHR)
        timeInZone.setThresholdHeartRate(userLthr.toShort())
        timeInZone.setRestingHeartRate(userHrRest.toShort())
        timeInZone.setMaxHeartRate(userMaxHr.toShort())

        // Set power zones if we have power data (reuse boundaries computed above)
        if (hasPowerData) {
            for (i in 0 until 7) {
                timeInZone.setTimeInPowerZone(i, powerZoneTimeMs[i] / 1000.0f)
            }

            timeInZone.setPowerZoneHighBoundary(0, pz0MaxWatts)
            timeInZone.setPowerZoneHighBoundary(1, pz1MaxWatts)
            timeInZone.setPowerZoneHighBoundary(2, pz2MaxWatts)
            timeInZone.setPowerZoneHighBoundary(3, pz3MaxWatts)
            timeInZone.setPowerZoneHighBoundary(4, pz4MaxWatts)
            timeInZone.setPowerZoneHighBoundary(5, pz5MaxWatts)

            timeInZone.setPwrCalcType(PwrZoneCalc.PERCENT_FTP)
            timeInZone.setFunctionalThresholdPower(userFtpWatts)
        }

        encoder.write(timeInZone)

        // Log zone distribution for debugging (7 zones: indices 0-6)
        val totalHrTimeMs = hrZoneTimeMs.sum()
        Log.d(TAG, "Time in HR zones (total ${totalHrTimeMs / 1000}s): " +
            "Z0=${hrZoneTimeMs[0] / 1000}s, Z1=${hrZoneTimeMs[1] / 1000}s, Z2=${hrZoneTimeMs[2] / 1000}s, " +
            "Z3=${hrZoneTimeMs[3] / 1000}s, Z4=${hrZoneTimeMs[4] / 1000}s, Z5=${hrZoneTimeMs[5] / 1000}s, Z6=${hrZoneTimeMs[6] / 1000}s")

        if (hasPowerData) {
            val totalPowerTimeMs = powerZoneTimeMs.sum()
            Log.d(TAG, "Time in Power zones (total ${totalPowerTimeMs / 1000}s): " +
                "Z0=${powerZoneTimeMs[0] / 1000}s, Z1=${powerZoneTimeMs[1] / 1000}s, Z2=${powerZoneTimeMs[2] / 1000}s, " +
                "Z3=${powerZoneTimeMs[3] / 1000}s, Z4=${powerZoneTimeMs[4] / 1000}s, Z5=${powerZoneTimeMs[5] / 1000}s, Z6=${powerZoneTimeMs[6] / 1000}s")
        }
    }

    private fun writeActivityMessage(
        encoder: FileEncoder,
        startTimeMs: Long,
        totalElapsedMs: Long,
        totalTimerMs: Long
    ) {
        val activity = ActivityMesg()
        activity.setTimestamp(DateTime(toFitTimestamp(startTimeMs + totalElapsedMs)))
        activity.setTotalTimerTime((totalTimerMs / 1000.0).toFloat())
        activity.setNumSessions(1)
        activity.setType(Activity.MANUAL)
        activity.setEvent(Event.ACTIVITY)
        activity.setEventType(EventType.STOP)

        // Local timestamp = UTC timestamp + timezone offset
        // This is important for Garmin to correctly display the activity time
        val timezoneOffsetMs = java.util.TimeZone.getDefault().getOffset(startTimeMs + totalElapsedMs).toLong()
        activity.setLocalTimestamp(toFitTimestamp(startTimeMs + totalElapsedMs + timezoneOffsetMs))

        encoder.write(activity)
    }


    /**
     * Build mapping from flattened execution step index to original FIT step index.
     * This allows repeated steps to reference the correct original step in FIT format.
     *
     * Garmin's FIT format uses hierarchical steps where:
     * - Child steps appear before their REPEAT parent
     * - REPEAT step references back to its children
     * - Laps from repeated iterations reference the same original step index
     *
     * Example: Workout with [Warmup, REPEAT(Run, Recover), Cooldown]
     * FIT steps: [Warmup(0), Run(1), Recover(2), REPEAT(3), Cooldown(4)]
     * Flattened: [Warmup(0), Run 1/2(1), Recover 1/2(2), Run 2/2(3), Recover 2/2(4), Cooldown(5)]
     * Mapping: 0->0, 1->1, 2->2, 3->1, 4->2, 5->4 (Run 2/2 maps back to original Run at FIT index 1)
     */
    private fun buildFlatToOriginalStepIndexMap(originalSteps: List<WorkoutStep>): Map<Int, Int> {
        val mapping = mutableMapOf<Int, Int>()
        val ordered = fitOrderedWorkoutSteps(originalSteps)
        val originalToFitIndex = ordered.mapIndexed { index, step -> step.id to index }.toMap()

        val childrenByRepeatId = mutableMapOf<Long, MutableList<WorkoutStep>>()
        for (step in originalSteps) {
            step.parentRepeatStepId?.let { parentId ->
                childrenByRepeatId.getOrPut(parentId) { mutableListOf() }.add(step)
            }
        }

        var flatIdx = 0
        for (step in originalSteps) {
            if (step.parentRepeatStepId != null) {
                continue
            }

            if (step.type == StepType.REPEAT) {
                val childSteps = childrenByRepeatId[step.id] ?: emptyList()
                val repeatCount = step.repeatCount ?: 1
                for (iteration in 1..repeatCount) {
                    for (child in childSteps) {
                        val childFitIndex = originalToFitIndex[child.id]
                        if (childFitIndex != null) {
                            mapping[flatIdx] = childFitIndex
                        }
                        flatIdx++
                    }
                }
            } else {
                val stepFitIndex = originalToFitIndex[step.id]
                if (stepFitIndex != null) {
                    mapping[flatIdx] = stepFitIndex
                }
                flatIdx++
            }
        }

        Log.d(TAG, "Built flat-to-FIT index mapping: $mapping")
        return mapping
    }

    /**
     * Aggregated metrics from a single pass over workout data points.
     * Replaces multiple filter{}.map{}.average() chains.
     */
    private class DataAggregator {
        var sumHR = 0.0; var countHR = 0; var maxHR = 0.0
        var sumSpeed = 0.0; var countSpeed = 0; var maxSpeedKph = 0.0
        var sumPower = 0.0; var countPower = 0; var maxPower = 0.0
        var sumCadence = 0.0; var countCadence = 0; var maxCadence = 0
        var sumIncline = 0.0
        var sumStrydSpeed = 0.0; var countStrydSpeed = 0
        var sumInclinePower = 0.0; var countInclinePower = 0
        var sumRawPower = 0.0; var countRawPower = 0
        var sumTymeMinuteVolume = 0.0; var countTymeMinuteVolume = 0
        var count = 0

        fun accumulate(dp: WorkoutDataPoint) {
            count++
            sumIncline += dp.inclinePercent
            if (dp.heartRateBpm > 0) {
                sumHR += dp.heartRateBpm; countHR++
                if (dp.heartRateBpm > maxHR) maxHR = dp.heartRateBpm
            }
            if (dp.speedKph > 0) {
                sumSpeed += dp.speedKph; countSpeed++
                if (dp.speedKph > maxSpeedKph) maxSpeedKph = dp.speedKph
            }
            if (dp.powerWatts > 0) {
                sumPower += dp.powerWatts; countPower++
                if (dp.powerWatts > maxPower) maxPower = dp.powerWatts
            }
            if (dp.cadenceSpm > 0) {
                sumCadence += dp.cadenceSpm; countCadence++
                if (dp.cadenceSpm > maxCadence) maxCadence = dp.cadenceSpm
            }
            if (dp.strydSpeedKph > 0) {
                sumStrydSpeed += dp.strydSpeedKph; countStrydSpeed++
            }
            if (dp.inclinePowerWatts != 0.0) {
                sumInclinePower += dp.inclinePowerWatts; countInclinePower++
            }
            if (dp.rawPowerWatts > 0) {
                sumRawPower += dp.rawPowerWatts; countRawPower++
            }
            if (dp.hasTymewearSample()) {
                sumTymeMinuteVolume += dp.tymeMinuteVolume; countTymeMinuteVolume++
            }
        }

        val avgHR: Double get() = if (countHR > 0) sumHR / countHR else 0.0
        val avgSpeedKph: Double get() = if (countSpeed > 0) sumSpeed / countSpeed else 0.0
        val maxSpeedMs: Double get() = maxSpeedKph / 3.6
        val avgPower: Double get() = if (countPower > 0) sumPower / countPower else 0.0
        val avgCadence: Double get() = if (countCadence > 0) sumCadence / countCadence else 0.0
        val avgIncline: Double get() = if (count > 0) sumIncline / count else 0.0
        val avgStrydSpeedKph: Double get() = if (countStrydSpeed > 0) sumStrydSpeed / countStrydSpeed else 0.0
        val avgInclinePower: Double get() = if (countInclinePower > 0) sumInclinePower / countInclinePower else 0.0
        val avgRawPower: Double get() = if (countRawPower > 0) sumRawPower / countRawPower else 0.0
        val avgTymeMinuteVolume: Double get() =
            if (countTymeMinuteVolume > 0) sumTymeMinuteVolume / countTymeMinuteVolume else 0.0
    }

    private fun aggregateData(data: List<WorkoutDataPoint>): DataAggregator {
        val agg = DataAggregator()
        for (dp in data) agg.accumulate(dp)
        return agg
    }

    private fun treadmillAltitudeM(dataPoint: WorkoutDataPoint): Double =
        ElevationChange.netAltitudeM(dataPoint.elevationGainM, dataPoint.elevationLossM)

    /**
     * Write both standard altitude fields. enhanced_altitude is the modern field;
     * altitude is the legacy component Garmin still reads on some charts.
     */
    private fun setRecordAltitude(record: RecordMesg, altitudeM: Double) {
        val altitude = altitudeM.toFloat()
        record.setEnhancedAltitude(altitude)
        record.setAltitude(altitude)
    }

}
