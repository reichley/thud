package io.github.avikulin.thud.service.garmin

import io.github.avikulin.thud.data.entity.Workout
import io.github.avikulin.thud.data.entity.WorkoutStep
import io.github.avikulin.thud.domain.model.AdjustmentType
import io.github.avikulin.thud.domain.model.AutoAdjustMode
import io.github.avikulin.thud.domain.model.DurationType
import io.github.avikulin.thud.domain.model.EarlyEndCondition
import io.github.avikulin.thud.domain.model.StepType
import io.github.avikulin.thud.util.HrRecoveryPace
import io.github.avikulin.thud.util.WorkoutDefaults
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.round

/**
 * Converts Garmin Connect workout JSON into tHUD [Workout] + [WorkoutStep] lists
 * that [io.github.avikulin.thud.domain.engine.WorkoutStepFlattener] can execute.
 */
object GarminWorkoutConverter {

    data class Profile(
        val thresholdPaceKph: Double = 10.0,
        val lthrBpm: Int = 170,
        val ftpWatts: Int = 250,
        val hrZone2StartPercent: Double = 80.0,
        val hrZone3StartPercent: Double = 88.0,
        val hrZone4StartPercent: Double = 95.0,
        val hrZone5StartPercent: Double = 102.0,
        val powerZone2StartPercent: Double = 55.0,
        val powerZone3StartPercent: Double = 75.0,
        val powerZone4StartPercent: Double = 90.0,
        val powerZone5StartPercent: Double = 105.0,
        val minSpeedKph: Double = 2.0,
        val maxSpeedKph: Double = 20.0
    )

    data class ConvertedWorkout(
        val workout: Workout,
        val steps: List<WorkoutStep>
    )

    private const val OPEN_WARMUP_COOLDOWN_SECONDS = 300
    private const val OPEN_RUN_SECONDS = 600
    private const val OPEN_RECOVER_REST_SECONDS = 120
    private const val MPS_TO_KPH = 3.6
    private const val HR_ZONE1_MIN_PERCENT = 70.0
    private const val HR_ZONE5_MAX_PERCENT = 110.0
    private const val POWER_ZONE1_MIN_PERCENT = 40.0
    private const val POWER_ZONE5_MAX_PERCENT = 120.0

    /**
     * Convert a Garmin workout detail JSON payload.
     * Returns null when the workout is not running/treadmill or has no usable steps.
     */
    fun convert(
        json: String,
        profile: Profile,
        scheduledDate: String? = null
    ): ConvertedWorkout? {
        if (json.isBlank()) return null
        return try {
            convert(JSONObject(json), profile, scheduledDate)
        } catch (_: Exception) {
            null
        }
    }

    fun convert(
        root: JSONObject,
        profile: Profile,
        scheduledDate: String? = null
    ): ConvertedWorkout? {
        val sportKey = sportTypeKey(root)
        if (!GarminWorkoutClient.isRunningSport(sportKey)) return null

        val garminWorkoutId = root.optLong("workoutId", 0L).takeIf { it > 0L }
        val name = root.optString("workoutName", "").ifBlank {
            root.optString("workoutName", "Garmin Workout")
        }.ifBlank { "Garmin Workout" }
        val description = root.optString("description", "").ifBlank { null }

        val builder = StepBuilder()
        val segments = root.optJSONArray("workoutSegments") ?: JSONArray()
        var convertedAnySegment = false
        for (i in 0 until segments.length()) {
            val segment = segments.optJSONObject(i) ?: continue
            val segmentSport = sportTypeKey(segment) ?: sportKey
            if (!GarminWorkoutClient.isRunningSport(segmentSport)) continue
            val steps = segment.optJSONArray("workoutSteps") ?: continue
            convertStepList(steps, profile, builder, nested = false)
            convertedAnySegment = true
        }

        // Some payloads put steps at the top level
        if (!convertedAnySegment) {
            val topSteps = root.optJSONArray("workoutSteps")
            if (topSteps != null) {
                convertStepList(topSteps, profile, builder, nested = false)
            }
        }

        val built = builder.build()
        val steps = HrRecoveryPace.capAssignedEasyPaces(
            built,
            builder.assignedEasyIndexes(),
            profile.thresholdPaceKph
        )
        if (steps.none { it.type != StepType.REPEAT }) return null

        val workout = Workout(
            name = name,
            description = description,
            garminWorkoutId = garminWorkoutId,
            garminScheduledDate = scheduledDate
        )
        return ConvertedWorkout(workout, steps)
    }

    private fun convertStepList(
        steps: JSONArray,
        profile: Profile,
        builder: StepBuilder,
        nested: Boolean
    ) {
        for (i in 0 until steps.length()) {
            val step = steps.optJSONObject(i) ?: continue
            val typeName = step.optString("type", "")
            val stepTypeKey = step.optJSONObject("stepType")?.optString("stepTypeKey", "") ?: ""
            val isRepeat = typeName == "RepeatGroupDTO" ||
                stepTypeKey.equals("repeat", ignoreCase = true) ||
                step.has("numberOfIterations") && step.has("workoutSteps")

            if (isRepeat) {
                convertRepeat(step, profile, builder, nested)
            } else {
                val converted = convertExecutable(step, profile)
                builder.addExecutable(converted.step, converted.assignedEasyPace)
            }
        }
    }

    private fun convertRepeat(
        step: JSONObject,
        profile: Profile,
        builder: StepBuilder,
        nested: Boolean
    ) {
        val iterations = step.optInt("numberOfIterations", 1).coerceAtLeast(1)
        val skipLastRest = step.optBoolean("skipLastRestStep", false)
        val childArray = step.optJSONArray("workoutSteps") ?: JSONArray()

        val childBuilder = StepBuilder()
        convertStepList(childArray, profile, childBuilder, nested = true)
        val builtChildren = childBuilder.build()
        val flagsById = builtChildren.mapIndexed { index, child ->
            child.id to childBuilder.assignedEasyAt(index)
        }.toMap()
        var children = unrollRepeats(builtChildren).filter { it.type != StepType.REPEAT }
        if (children.isEmpty()) return
        val childFlags = children.map { flagsById[it.id] == true }

        if (nested) {
            emitUnrolled(children, childFlags, iterations, skipLastRest, builder)
            return
        }

        val lastIsRest = isRestOrRecover(children.last())
        if (skipLastRest && lastIsRest) {
            if (iterations <= 1) {
                children.dropLast(1).forEachIndexed { index, child ->
                    builder.addExecutable(child, childFlags[index])
                }
            } else {
                builder.addRepeat(iterations - 1, children, childFlags)
                children.dropLast(1).forEachIndexed { index, child ->
                    builder.addExecutable(child, childFlags[index])
                }
            }
        } else {
            builder.addRepeat(iterations, children, childFlags)
        }
    }

    private fun emitUnrolled(
        children: List<WorkoutStep>,
        childFlags: List<Boolean>,
        iterations: Int,
        skipLastRest: Boolean,
        builder: StepBuilder
    ) {
        val lastIsRest = children.isNotEmpty() && isRestOrRecover(children.last())
        for (i in 1..iterations) {
            val sliceCount = if (skipLastRest && lastIsRest && i == iterations) {
                children.size - 1
            } else {
                children.size
            }
            for (index in 0 until sliceCount) {
                builder.addExecutable(children[index], childFlags[index])
            }
        }
    }

    /**
     * Expand any remaining REPEAT blocks (nested repeats already converted as REPEAT)
     * into a flat list of executable steps.
     */
    internal fun unrollRepeats(steps: List<WorkoutStep>): List<WorkoutStep> {
        val result = mutableListOf<WorkoutStep>()
        var i = 0
        while (i < steps.size) {
            val step = steps[i]
            if (step.type == StepType.REPEAT) {
                val count = (step.repeatCount ?: 1).coerceAtLeast(1)
                val children = mutableListOf<WorkoutStep>()
                var j = i + 1
                while (j < steps.size && steps[j].parentRepeatStepId != null) {
                    children.add(steps[j])
                    j++
                }
                val flatChildren = unrollRepeats(children.map { it.copy(parentRepeatStepId = null) })
                repeat(count) {
                    flatChildren.forEach { child ->
                        result.add(child.copy(parentRepeatStepId = null))
                    }
                }
                i = j
            } else {
                result.add(step.copy(parentRepeatStepId = null))
                i++
            }
        }
        return result
    }

    private fun convertExecutable(step: JSONObject, profile: Profile): ConvertedExecutable {
        val type = mapStepType(step.optJSONObject("stepType")?.optString("stepTypeKey", ""))
        val endKey = step.optJSONObject("endCondition")?.optString("conditionTypeKey", "") ?: ""
        val endValue = optDoubleOrNull(step, "endConditionValue")

        val duration: DurationSpec = when (endKey.lowercase()) {
            "time" -> {
                val seconds = endValue?.toInt()?.takeIf { it > 0 }
                if (seconds != null) {
                    DurationSpec(DurationType.TIME, seconds, null, EarlyEndCondition.NONE)
                } else {
                    openDuration(type)
                }
            }
            "distance" -> {
                val meters = endValue?.toInt()?.takeIf { it > 0 }
                if (meters != null) {
                    DurationSpec(DurationType.DISTANCE, null, meters, EarlyEndCondition.NONE)
                } else {
                    openDuration(type)
                }
            }
            "lap.button", "lap.button.press" -> openDuration(type)
            else -> openDuration(type)
        }

        val targets = resolveAutoAdjust(step, profile)
        val pace = resolvePaceKph(step, type, profile, targets)

        return ConvertedExecutable(
            step = WorkoutStep(
                workoutId = 0,
                orderIndex = 0,
                type = type,
                durationType = duration.durationType,
                durationSeconds = duration.durationSeconds,
                durationMeters = duration.durationMeters,
                earlyEndCondition = duration.earlyEndCondition,
                paceTargetKph = pace.kph,
                inclineTargetPercent = 0.0,
                autoAdjustMode = targets.mode,
                adjustmentType = targets.adjustmentType,
                hrTargetMinPercent = targets.hrMin,
                hrTargetMaxPercent = targets.hrMax,
                powerTargetMinPercent = targets.powerMin,
                powerTargetMaxPercent = targets.powerMax
            ),
            assignedEasyPace = pace.assignedEasyPace
        )
    }

    private fun resolvePaceKph(
        step: JSONObject,
        type: StepType,
        profile: Profile,
        targets: AutoAdjustTargets
    ): ResolvedPace {
        val primary = targetKey(step.optJSONObject("targetType"))
        val secondary = targetKey(step.optJSONObject("secondaryTargetType"))
        val paceFromPrimary = paceFromTarget(
            primary,
            optDoubleOrNull(step, "targetValueOne"),
            optDoubleOrNull(step, "targetValueTwo")
        )
        val paceFromSecondary = paceFromTarget(
            secondary,
            optDoubleOrNull(step, "secondaryTargetValueOne"),
            optDoubleOrNull(step, "secondaryTargetValueTwo")
        )
        val explicit = paceFromPrimary ?: paceFromSecondary
        if (explicit != null) {
            if (explicit <= 0.0) return ResolvedPace(0.0, assignedEasyPace = false)
            return ResolvedPace(
                explicit.coerceIn(profile.minSpeedKph, profile.maxSpeedKph),
                assignedEasyPace = false
            )
        }

        // HR-only rest/recovery: same easy pace as an HR warm-up or cooldown.
        // A rest with no HR target and no pace stays 0.0 (standing / walking).
        val hrOnlyRecovery = (type == StepType.REST || type == StepType.RECOVER) &&
            targets.mode == AutoAdjustMode.HR &&
            targets.hrMin != null &&
            targets.hrMax != null
        val raw = if (hrOnlyRecovery) {
            HrRecoveryPace.easyPaceKph(profile.thresholdPaceKph)
        } else {
            WorkoutDefaults.defaultPaceKph(type, profile.thresholdPaceKph)
        }
        if (raw <= 0.0) return ResolvedPace(0.0, assignedEasyPace = false)
        return ResolvedPace(
            raw.coerceIn(profile.minSpeedKph, profile.maxSpeedKph),
            assignedEasyPace = hrOnlyRecovery
        )
    }

    private fun paceFromTarget(key: String?, one: Double?, two: Double?): Double? {
        if (key == null) return null
        val normalized = key.lowercase()
        if (normalized != "pace.zone" && normalized != "speed.zone" &&
            normalized != "pace" && normalized != "speed"
        ) {
            return null
        }
        val values = listOfNotNull(one, two).filter { it > 0.0 }
        if (values.isEmpty()) return null
        return values.average() * MPS_TO_KPH
    }

    private fun resolveAutoAdjust(step: JSONObject, profile: Profile): AutoAdjustTargets {
        val primary = readMetricTarget(
            targetKey(step.optJSONObject("targetType")),
            zoneNumber(step, "zoneNumber"),
            optDoubleOrNull(step, "targetValueOne"),
            optDoubleOrNull(step, "targetValueTwo"),
            profile
        )
        if (primary != null) return primary

        val secondary = readMetricTarget(
            targetKey(step.optJSONObject("secondaryTargetType")),
            zoneNumber(step, "secondaryZoneNumber"),
            optDoubleOrNull(step, "secondaryTargetValueOne"),
            optDoubleOrNull(step, "secondaryTargetValueTwo"),
            profile
        )
        return secondary ?: AutoAdjustTargets()
    }

    private fun readMetricTarget(
        key: String?,
        zone: Int?,
        one: Double?,
        two: Double?,
        profile: Profile
    ): AutoAdjustTargets? {
        if (key == null) return null
        return when (key.lowercase()) {
            "heart.rate.zone", "heart.rate" -> hrTarget(zone, one, two, profile)
            "power.zone", "power.between", "power" -> powerTarget(zone, one, two, profile)
            else -> null
        }
    }

    private fun hrTarget(
        zone: Int?,
        one: Double?,
        two: Double?,
        profile: Profile
    ): AutoAdjustTargets? {
        if (profile.lthrBpm <= 0) return null
        val range = when {
            zone != null && zone in 1..5 -> zonePercentRange(
                zone,
                profile.hrZone2StartPercent,
                profile.hrZone3StartPercent,
                profile.hrZone4StartPercent,
                profile.hrZone5StartPercent,
                HR_ZONE1_MIN_PERCENT,
                HR_ZONE5_MAX_PERCENT
            )
            else -> customRangeToPercent(one, two, profile.lthrBpm.toDouble())
        } ?: return null
        return AutoAdjustTargets(
            mode = AutoAdjustMode.HR,
            adjustmentType = AdjustmentType.SPEED,
            hrMin = range.first,
            hrMax = range.second
        )
    }

    private fun powerTarget(
        zone: Int?,
        one: Double?,
        two: Double?,
        profile: Profile
    ): AutoAdjustTargets? {
        if (profile.ftpWatts <= 0) return null
        val range = when {
            zone != null && zone in 1..5 -> zonePercentRange(
                zone,
                profile.powerZone2StartPercent,
                profile.powerZone3StartPercent,
                profile.powerZone4StartPercent,
                profile.powerZone5StartPercent,
                POWER_ZONE1_MIN_PERCENT,
                POWER_ZONE5_MAX_PERCENT
            )
            else -> customRangeToPercent(one, two, profile.ftpWatts.toDouble())
        } ?: return null
        return AutoAdjustTargets(
            mode = AutoAdjustMode.POWER,
            adjustmentType = AdjustmentType.SPEED,
            powerMin = range.first,
            powerMax = range.second
        )
    }

    private fun customRangeToPercent(one: Double?, two: Double?, threshold: Double): Pair<Double, Double>? {
        val values = listOfNotNull(one, two).filter { it > 0.0 }
        if (values.isEmpty() || threshold <= 0.0) return null
        val min = values.min()
        val max = values.max()
        return round1(min * 100.0 / threshold) to round1(max * 100.0 / threshold)
    }

    internal fun zonePercentRange(
        zone: Int,
        z2: Double,
        z3: Double,
        z4: Double,
        z5: Double,
        zone1Min: Double,
        zone5Max: Double
    ): Pair<Double, Double> {
        val (min, max) = when (zone) {
            1 -> zone1Min to z2
            2 -> z2 to z3
            3 -> z3 to z4
            4 -> z4 to z5
            else -> z5 to zone5Max
        }
        return if (min <= max) min to max else max to min
    }

    private fun mapStepType(key: String?): StepType {
        return when (key?.lowercase()) {
            "warmup" -> StepType.WARMUP
            "interval", "run" -> StepType.RUN
            "recovery" -> StepType.RECOVER
            "rest" -> StepType.REST
            "cooldown" -> StepType.COOLDOWN
            else -> StepType.RUN
        }
    }

    private fun openDuration(type: StepType): DurationSpec {
        val seconds = when (type) {
            StepType.WARMUP, StepType.COOLDOWN -> OPEN_WARMUP_COOLDOWN_SECONDS
            StepType.RECOVER, StepType.REST -> OPEN_RECOVER_REST_SECONDS
            else -> OPEN_RUN_SECONDS
        }
        return DurationSpec(DurationType.TIME, seconds, null, EarlyEndCondition.OPEN)
    }

    private fun isRestOrRecover(step: WorkoutStep): Boolean {
        return step.type == StepType.REST || step.type == StepType.RECOVER
    }

    private fun sportTypeKey(obj: JSONObject): String? {
        val nested = obj.optJSONObject("sportType")?.optString("sportTypeKey", "")
        if (!nested.isNullOrBlank()) return nested
        val direct = obj.optString("sportTypeKey", "")
        return direct.ifBlank { null }
    }

    private fun targetKey(obj: JSONObject?): String? {
        if (obj == null) return null
        val key = obj.optString("workoutTargetTypeKey", "")
        return key.ifBlank { null }
    }

    private fun zoneNumber(step: JSONObject, key: String): Int? {
        if (!step.has(key) || step.isNull(key)) return null
        val value = step.optInt(key, 0)
        return value.takeIf { it > 0 }
    }

    private fun optDoubleOrNull(obj: JSONObject, key: String): Double? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val value = obj.optDouble(key, Double.NaN)
        return if (value.isNaN()) null else value
    }

    private fun round1(value: Double): Double = round(value * 10.0) / 10.0

    private data class DurationSpec(
        val durationType: DurationType,
        val durationSeconds: Int?,
        val durationMeters: Int?,
        val earlyEndCondition: EarlyEndCondition
    )

    private data class ConvertedExecutable(
        val step: WorkoutStep,
        val assignedEasyPace: Boolean
    )

    private data class ResolvedPace(
        val kph: Double,
        val assignedEasyPace: Boolean
    )

    private data class AutoAdjustTargets(
        val mode: AutoAdjustMode = AutoAdjustMode.NONE,
        val adjustmentType: AdjustmentType? = null,
        val hrMin: Double? = null,
        val hrMax: Double? = null,
        val powerMin: Double? = null,
        val powerMax: Double? = null
    )

    /**
     * Collects converted steps and assigns temporary IDs / parent repeat links.
     */
    private class StepBuilder {
        private val steps = mutableListOf<WorkoutStep>()
        private val assignedEasy = mutableListOf<Boolean>()
        private var nextTempId = -1L

        fun addExecutable(step: WorkoutStep, assignedEasyPace: Boolean = false) {
            steps.add(step.copy(id = nextTempId--, parentRepeatStepId = null))
            assignedEasy.add(assignedEasyPace)
        }

        fun addRepeat(count: Int, children: List<WorkoutStep>, childFlags: List<Boolean>) {
            val repeatId = nextTempId--
            steps.add(
                WorkoutStep(
                    id = repeatId,
                    workoutId = 0,
                    orderIndex = 0,
                    type = StepType.REPEAT,
                    durationType = DurationType.TIME,
                    paceTargetKph = 0.0,
                    inclineTargetPercent = 0.0,
                    repeatCount = count
                )
            )
            assignedEasy.add(false)
            children.forEachIndexed { index, child ->
                steps.add(
                    child.copy(
                        id = nextTempId--,
                        parentRepeatStepId = repeatId,
                        repeatCount = null
                    )
                )
                assignedEasy.add(childFlags.getOrElse(index) { false })
            }
        }

        fun assignedEasyAt(index: Int): Boolean = assignedEasy.getOrElse(index) { false }

        fun assignedEasyIndexes(): Set<Int> {
            return assignedEasy.mapIndexedNotNull { index, assigned ->
                if (assigned) index else null
            }.toSet()
        }

        fun build(): List<WorkoutStep> {
            return steps.mapIndexed { index, step -> step.copy(orderIndex = index) }
        }
    }
}
