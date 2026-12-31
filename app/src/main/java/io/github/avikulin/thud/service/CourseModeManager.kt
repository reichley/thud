package io.github.avikulin.thud.service

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import io.github.avikulin.thud.data.entity.Course
import io.github.avikulin.thud.data.repository.CourseRepository
import io.github.avikulin.thud.util.CourseGeometry
import io.github.avikulin.thud.util.CourseInclineEngine
import io.github.avikulin.thud.util.CoursePointCodec
import io.github.avikulin.thud.util.GpxParser

/**
 * Live Course Mode state: loaded track, progress along the route, Auto-Incline,
 * and Grade Scale. Incline commands go through [setTreadmillIncline]; this
 * manager never sends speed.
 */
class CourseModeManager internal constructor(
    private val prefs: SharedPreferences,
    private val state: ServiceStateHolder,
    private val repository: CourseRepository,
    private val setTreadmillIncline: (Double) -> Boolean,
    private val getDistanceMeters: () -> Double,
    private val isRunInProgress: () -> Boolean = { false }
) {
    constructor(
        context: Context,
        state: ServiceStateHolder,
        repository: CourseRepository,
        setTreadmillIncline: (Double) -> Boolean,
        getDistanceMeters: () -> Double,
        isRunInProgress: () -> Boolean = { false }
    ) : this(
        prefs = context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE),
        state = state,
        repository = repository,
        setTreadmillIncline = setTreadmillIncline,
        getDistanceMeters = getDistanceMeters,
        isRunInProgress = isRunInProgress
    )

    companion object {
        private const val TAG = "CourseModeManager"
        const val SLOT_METRICS = "metrics"
        const val SLOT_COURSE = "course"
        val GRADE_SCALES = intArrayOf(50, 75, 100)
    }

    data class Snapshot(
        val courseId: Long?,
        val courseName: String?,
        val track: CourseGeometry.CourseTrack?,
        val distanceM: Double,
        val sample: CourseGeometry.Sample?,
        val currentGradePercent: Double,
        val upcomingGradePercent: Double,
        val remainingM: Double,
        val elevationGainM: Double,
        val autoIncline: Boolean,
        val gradeScalePercent: Int,
        val commandedIncline: Double?,
        val topoEnabled: Boolean
    )

    private val inclineEngine = CourseInclineEngine()

    @Volatile var slotMode: String = prefs.getString(SettingsManager.PREF_COURSE_SLOT_MODE, SLOT_METRICS)
        ?: SLOT_METRICS
        private set

    @Volatile var autoIncline: Boolean = prefs.getBoolean(SettingsManager.PREF_COURSE_AUTO_INCLINE, false)
        private set

    @Volatile var gradeScalePercent: Int = normalizeScale(
        prefs.getInt(SettingsManager.PREF_COURSE_GRADE_SCALE, 100)
    )
        private set

    @Volatile var selectedCourseId: Long? = prefs.getLong(SettingsManager.PREF_COURSE_SELECTED_ID, -1L)
        .takeIf { it > 0L }
        private set

    @Volatile var topoEnabled: Boolean = prefs.getBoolean(SettingsManager.PREF_COURSE_TOPO_ENABLED, true)
        private set

    @Volatile var loadedCourse: Course? = null
        private set

    @Volatile var track: CourseGeometry.CourseTrack? = null
        private set

    /**
     * Virtual shift so the runner can drop in anywhere on the course.
     * Course position is recorded run distance plus this offset. FIT / HUD
     * run distance itself is never rewritten.
     */
    @Volatile var courseDistanceOffsetM: Double = 0.0
        private set

    var onStateChanged: (() -> Unit)? = null

    init {
        inclineEngine.gradeScalePercent = gradeScalePercent
    }

    fun isCourseSlot(): Boolean = slotMode == SLOT_COURSE

    fun ownsIncline(): Boolean = autoIncline && track != null && !(track?.isEmpty ?: true)

    fun setSlotMode(mode: String) {
        slotMode = if (mode == SLOT_COURSE) SLOT_COURSE else SLOT_METRICS
        prefs.edit().putString(SettingsManager.PREF_COURSE_SLOT_MODE, slotMode).apply()
        onStateChanged?.invoke()
    }

    fun toggleSlotMode() {
        setSlotMode(if (isCourseSlot()) SLOT_METRICS else SLOT_COURSE)
    }

    fun setAutoIncline(enabled: Boolean) {
        autoIncline = enabled
        prefs.edit().putBoolean(SettingsManager.PREF_COURSE_AUTO_INCLINE, enabled).apply()
        if (enabled) {
            inclineEngine.reset()
            tick(forceIncline = true)
        }
        onStateChanged?.invoke()
    }

    fun setTopoEnabled(enabled: Boolean) {
        topoEnabled = enabled
        prefs.edit().putBoolean(SettingsManager.PREF_COURSE_TOPO_ENABLED, enabled).apply()
        onStateChanged?.invoke()
    }

    fun setGradeScale(percent: Int) {
        gradeScalePercent = normalizeScale(percent)
        inclineEngine.gradeScalePercent = gradeScalePercent
        prefs.edit().putInt(SettingsManager.PREF_COURSE_GRADE_SCALE, gradeScalePercent).apply()
        if (autoIncline) {
            inclineEngine.reset()
            tick(forceIncline = true)
        }
        onStateChanged?.invoke()
    }

    suspend fun restoreSelectedCourse() {
        val id = selectedCourseId ?: return
        val course = repository.getCourse(id) ?: run {
            selectedCourseId = null
            prefs.edit().remove(SettingsManager.PREF_COURSE_SELECTED_ID).apply()
            return
        }
        applyCourse(course)
    }

    /**
     * New app/service session: no course is loaded. Saved courses stay in the
     * profile database; only the previous selection is cleared.
     */
    fun startSessionWithNoCourse() {
        unloadCourse(resetIncline = false)
    }

    suspend fun selectCourse(id: Long) {
        val course = repository.getCourse(id) ?: return
        repository.markUsed(id)
        selectedCourseId = id
        prefs.edit().putLong(SettingsManager.PREF_COURSE_SELECTED_ID, id).apply()
        applyCourse(course)
        setSlotMode(SLOT_COURSE)
        if (autoIncline) {
            inclineEngine.reset()
            tick(forceIncline = true)
        }
    }

    suspend fun importAndSelectGpx(gpxXml: String, fallbackName: String): Course {
        val course = repository.importGpx(gpxXml, fallbackName, Course.SOURCE_GPX)
        selectCourse(course.id)
        return course
    }

    suspend fun importAndSelectGarmin(
        garminCourseId: Long,
        name: String,
        gpxXml: String?,
        points: List<GpxParser.RawPoint>
    ): Course {
        val course = if (!gpxXml.isNullOrBlank()) {
            repository.importGpx(gpxXml, name, Course.SOURCE_GARMIN, garminCourseId)
        } else {
            repository.importPoints(name, points, Course.SOURCE_GARMIN, garminCourseId)
        }
        selectCourse(course.id)
        return course
    }

    /**
     * Drop the loaded course without deleting it from the saved list.
     * Never commands speed. When a run is underway and Course Mode was
     * controlling incline, commands 0% once through [setTreadmillIncline].
     * Otherwise the belt stays at its current incline.
     */
    fun unloadCourse() {
        unloadCourse(resetIncline = true)
    }

    private fun unloadCourse(resetIncline: Boolean) {
        val resetInclineToFlat = resetIncline && ownsIncline() && isRunInProgress()
        selectedCourseId = null
        prefs.edit().remove(SettingsManager.PREF_COURSE_SELECTED_ID).apply()
        loadedCourse = null
        track = null
        courseDistanceOffsetM = 0.0
        inclineEngine.reset()
        if (resetInclineToFlat) {
            Log.d(TAG, "Course unloaded mid-run; commanding 0% incline")
            setTreadmillIncline(0.0)
        }
        onStateChanged?.invoke()
    }

    /**
     * A finished run drops the loaded course so the next run starts with none.
     * Does not delete the saved course and does not command the belt.
     */
    fun unloadCourseAfterFinishedRun() {
        unloadCourse(resetIncline = false)
    }

    /**
     * Delete a saved course from the local profile database only.
     * Garmin Connect is never contacted. If this course is loaded, unload it first.
     */
    suspend fun deleteCourse(id: Long) {
        if (selectedCourseId == id || loadedCourse?.id == id) {
            unloadCourse()
        }
        repository.delete(id)
    }

    suspend fun listSavedCourses(): List<Course> = repository.listCourses()

    fun snapshot(): Snapshot {
        val currentTrack = track
        val distance = currentDistanceOnCourse()
        val sample = currentTrack?.let { CourseGeometry.interpolate(it, distance) }
        val grade = currentTrack?.let { CourseGeometry.gradeAt(it, distance) } ?: 0.0
        val upcoming = currentTrack?.let { CourseGeometry.upcomingGrade(it, distance) } ?: 0.0
        val remaining = currentTrack?.let { CourseGeometry.remainingDistanceM(it, distance) } ?: 0.0
        return Snapshot(
            courseId = loadedCourse?.id,
            courseName = loadedCourse?.name,
            track = currentTrack,
            distanceM = distance,
            sample = sample,
            currentGradePercent = grade,
            upcomingGradePercent = upcoming,
            remainingM = remaining,
            elevationGainM = currentTrack?.elevationGainM ?: 0.0,
            autoIncline = autoIncline,
            gradeScalePercent = gradeScalePercent,
            commandedIncline = inclineEngine.lastCommandedIncline,
            topoEnabled = topoEnabled
        )
    }

    /**
     * Advance course progress from live run distance and optionally command incline.
     * Safe to call from the telemetry thread; incline commands hop through TelemetryManager.
     */
    fun tick(forceIncline: Boolean = false, nowMs: Long = System.currentTimeMillis()) {
        val currentTrack = track ?: return
        if (currentTrack.isEmpty) return
        inclineEngine.minInclinePercent = state.minInclinePercent
        inclineEngine.maxInclinePercent = state.maxInclinePercent
        inclineEngine.gradeScalePercent = gradeScalePercent

        if (!autoIncline) return
        // Incline motor commands require a moving belt. Periodic 1 Hz ticks and
        // forceIncline (Auto-Incline toggle / grade scale) both wait until speed
        // is live; the first running tick then applies the current course grade.
        if (state.currentSpeedKph <= 0.0) return
        val distance = currentDistanceOnCourse()
        val grade = CourseGeometry.gradeAt(currentTrack, distance)
        val command = inclineEngine.nextCommand(
            rawGradePercent = grade,
            nowMs = nowMs,
            distanceM = distance,
            force = forceIncline
        ) ?: return
        Log.d(TAG, "Auto-incline ${"%.1f".format(command)}% at ${"%.0f".format(distance)} m (grade ${"%.1f".format(grade)}%)")
        setTreadmillIncline(command)
        onStateChanged?.invoke()
    }

    /**
     * Jump the virtual course position to [targetDistanceM] without changing
     * recorded run distance. Subsequent running advances forward from that point.
     */
    fun seekToCourseDistance(targetDistanceM: Double) {
        val currentTrack = track ?: return
        if (currentTrack.isEmpty) return
        val clampedTarget = targetDistanceM.coerceIn(0.0, currentTrack.totalDistanceM)
        courseDistanceOffsetM = clampedTarget - getDistanceMeters()
        if (autoIncline) {
            inclineEngine.reset()
            tick(forceIncline = true)
        }
        onStateChanged?.invoke()
    }

    fun onRunReset() {
        courseDistanceOffsetM = 0.0
        inclineEngine.reset()
        onStateChanged?.invoke()
    }

    private fun applyCourse(course: Course) {
        loadedCourse = course
        val points = CoursePointCodec.decode(course.pointsJson)
        track = CourseGeometry.buildTrack(points, course.name)
        courseDistanceOffsetM = 0.0
        inclineEngine.reset()
        onStateChanged?.invoke()
    }

    /** Attach a processed track without touching the course database. Used by unit tests. */
    internal fun attachTrack(courseTrack: CourseGeometry.CourseTrack) {
        loadedCourse = null
        track = courseTrack
        courseDistanceOffsetM = 0.0
        inclineEngine.reset()
        onStateChanged?.invoke()
    }

    private fun currentDistanceOnCourse(): Double {
        val total = track?.totalDistanceM ?: return 0.0
        // Wrap past each finish so a continuing run/workout loops the course.
        // Recorded run / FIT distance is read-only here and is never rewritten.
        return CourseGeometry.wrapDistanceM(getDistanceMeters() + courseDistanceOffsetM, total)
    }

    private fun normalizeScale(percent: Int): Int {
        return if (percent in GRADE_SCALES) percent else 100
    }
}
