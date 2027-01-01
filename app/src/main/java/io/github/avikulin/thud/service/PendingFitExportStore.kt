package io.github.avikulin.thud.service

import io.github.avikulin.thud.data.entity.WorkoutStep
import io.github.avikulin.thud.data.model.WorkoutDataPoint
import io.github.avikulin.thud.domain.engine.ExecutionStep
import io.github.avikulin.thud.domain.model.AdjustmentType
import io.github.avikulin.thud.domain.model.AutoAdjustMode
import io.github.avikulin.thud.domain.model.DurationType
import io.github.avikulin.thud.domain.model.EarlyEndCondition
import io.github.avikulin.thud.domain.model.StepType
import io.github.avikulin.thud.util.CourseGeometry
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Durable store for finished runs whose FIT write has not been confirmed.
 * One JSON file per run start time so a later run cannot overwrite an earlier failure.
 */
class PendingFitExportStore(
    private val baseDir: File
) {
    private val pendingDir: File
        get() = File(baseDir, DIR_NAME)

    fun save(snapshot: RunSnapshot): Boolean {
        return try {
            if (!pendingDir.exists() && !pendingDir.mkdirs()) return false
            val target = fileFor(snapshot.startTimeMs)
            val temp = File(pendingDir, "${snapshot.startTimeMs}.json.tmp")
            temp.writeText(serialize(snapshot).toString())
            if (target.exists() && !target.delete()) return false
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            target.exists() && target.length() > 0L
        } catch (_: Exception) {
            false
        }
    }

    fun load(startTimeMs: Long): RunSnapshot? {
        val file = fileFor(startTimeMs)
        if (!file.exists()) return null
        return try {
            deserialize(JSONObject(file.readText()))
        } catch (_: Exception) {
            null
        }
    }

    fun listPending(): List<RunSnapshot> {
        val files = pendingDir.listFiles { file -> file.isFile && file.name.endsWith(".json") }
            ?: return emptyList()
        return files.mapNotNull { file ->
            val startTimeMs = file.name.removeSuffix(".json").toLongOrNull() ?: return@mapNotNull null
            load(startTimeMs)
        }.sortedBy { it.startTimeMs }
    }

    fun hasPending(): Boolean = listPending().isNotEmpty()

    fun clear(startTimeMs: Long) {
        fileFor(startTimeMs).delete()
        File(pendingDir, "$startTimeMs.json.tmp").delete()
    }

    private fun fileFor(startTimeMs: Long): File = File(pendingDir, "$startTimeMs.json")

    private fun serialize(snapshot: RunSnapshot): JSONObject {
        return JSONObject().apply {
            put("v", VERSION)
            put("name", snapshot.workoutName)
            put("start", snapshot.startTimeMs)
            put("dp", serializeDataPoints(snapshot.workoutData))
            put("pe", serializePauseEvents(snapshot.pauseEvents))
            snapshot.executionSteps?.let { put("exec", serializeExecutionSteps(it)) }
            snapshot.originalSteps?.let { put("orig", serializeWorkoutSteps(it)) }
            snapshot.garminWorkoutId?.let { put("gwid", it) }
            put("user", serializeUserSettings(snapshot.userSettings))
            put("hrs", JSONArray().apply {
                snapshot.hrSensors.forEach { (mac, name) ->
                    put(JSONArray().apply { put(mac); put(name) })
                }
            })
            put("rr", JSONObject().apply {
                snapshot.rrIntervalsBySensor.forEach { (mac, intervals) ->
                    put(mac, JSONArray().apply {
                        intervals.forEach { (ts, rr) ->
                            put(JSONArray().apply { put(ts); put(rr.toDouble()) })
                        }
                    })
                }
            })
            put("dfa", snapshot.activeDfaSensorMac)
            put("tyme", snapshot.tymewearId)
            snapshot.courseName?.let { put("cname", it) }
            put("topo", snapshot.courseTopoEnabled)
            snapshot.courseTrack?.let { put("track", serializeTrack(it)) }
            snapshot.includeCourseGps?.let { put("igps", it) }
        }
    }

    private fun deserialize(json: JSONObject): RunSnapshot {
        if (json.optInt("v", 0) != VERSION) {
            throw IllegalArgumentException("Unsupported pending FIT export version")
        }
        return RunSnapshot(
            workoutName = json.getString("name"),
            startTimeMs = json.getLong("start"),
            workoutData = deserializeDataPoints(json.getJSONArray("dp")),
            pauseEvents = deserializePauseEvents(json.getJSONArray("pe")),
            executionSteps = json.optJSONArray("exec")?.let { deserializeExecutionSteps(it) },
            originalSteps = json.optJSONArray("orig")?.let { deserializeWorkoutSteps(it) },
            garminWorkoutId = if (json.has("gwid")) json.getLong("gwid") else null,
            userSettings = deserializeUserSettings(json.getJSONObject("user")),
            hrSensors = json.optJSONArray("hrs")?.let { arr ->
                (0 until arr.length()).map { i ->
                    val pair = arr.getJSONArray(i)
                    pair.getString(0) to pair.getString(1)
                }
            } ?: emptyList(),
            rrIntervalsBySensor = json.optJSONObject("rr")?.let { obj ->
                obj.keys().asSequence().associate { mac ->
                    val arr = obj.getJSONArray(mac)
                    mac to (0 until arr.length()).map { i ->
                        val pair = arr.getJSONArray(i)
                        pair.getLong(0) to pair.getDouble(1).toFloat()
                    }
                }
            } ?: emptyMap(),
            activeDfaSensorMac = json.optString("dfa", ""),
            tymewearId = json.optString("tyme", ""),
            courseTrack = json.optJSONObject("track")?.let { deserializeTrack(it) },
            courseName = if (json.has("cname")) json.getString("cname") else null,
            courseTopoEnabled = json.optBoolean("topo", true),
            includeCourseGps = if (json.has("igps")) json.getBoolean("igps") else null
        )
    }

    private fun serializeDataPoints(dataPoints: List<WorkoutDataPoint>): JSONArray {
        return JSONArray().apply {
            dataPoints.forEach { dp ->
                put(JSONObject().apply {
                    put("ts", dp.timestampMs)
                    put("el", dp.elapsedMs)
                    put("sp", dp.speedKph)
                    put("in", dp.inclinePercent)
                    put("hr", dp.heartRateBpm)
                    put("di", dp.distanceKm)
                    put("ev", dp.elevationGainM)
                    put("ed", dp.elevationLossM)
                    put("ca", dp.caloriesKcal)
                    put("pw", dp.powerWatts)
                    put("rp", dp.rawPowerWatts)
                    put("ip", dp.inclinePowerWatts)
                    put("cd", dp.cadenceSpm)
                    put("ssp", dp.strydSpeedKph)
                    put("rsp", dp.rawTreadmillSpeedKph)
                    put("rin", dp.rawTreadmillInclinePercent)
                    put("si", dp.stepIndex)
                    put("sn", dp.stepName)
                    val ahsObj = JSONObject()
                    dp.allHrSensors.forEach { (idx, bpm) -> ahsObj.put(idx.toString(), bpm) }
                    put("ahs", ahsObj)
                    put("phi", dp.primaryHrIndex)
                    if (dp.dfaAlpha1BySensor.isNotEmpty()) {
                        val dfaObj = JSONObject()
                        dp.dfaAlpha1BySensor.forEach { (idx, a1) ->
                            if (a1 > 0) dfaObj.put(idx.toString(), a1)
                        }
                        if (dfaObj.length() > 0) put("dfa", dfaObj)
                    }
                    if (dp.hasTymewearSample()) {
                        put("tts", dp.tymeTimestampTicks)
                        put("tbr", dp.tymeBreathRateBrpm)
                        put("ttv", dp.tymeTidalVolume)
                        put("tmv", dp.tymeMinuteVolume)
                        if (dp.tymeDeviceName.isNotEmpty()) put("tdn", dp.tymeDeviceName)
                    }
                    val courseLat = dp.courseLatitude
                    val courseLon = dp.courseLongitude
                    if (courseLat != null && courseLon != null) {
                        put("clat", courseLat)
                        put("clon", courseLon)
                        dp.courseElevationM?.let { put("cele", it) }
                        dp.courseDistanceM?.let { put("cdi", it) }
                    }
                })
            }
        }
    }

    private fun deserializeDataPoints(jsonArray: JSONArray): List<WorkoutDataPoint> {
        return (0 until jsonArray.length()).map { i ->
            val dp = jsonArray.getJSONObject(i)
            WorkoutDataPoint(
                timestampMs = dp.getLong("ts"),
                elapsedMs = dp.getLong("el"),
                speedKph = dp.getDouble("sp"),
                inclinePercent = dp.getDouble("in"),
                heartRateBpm = dp.getDouble("hr"),
                distanceKm = dp.getDouble("di"),
                elevationGainM = dp.getDouble("ev"),
                elevationLossM = dp.optDouble("ed", 0.0),
                caloriesKcal = dp.optDouble("ca", 0.0),
                powerWatts = dp.optDouble("pw", 0.0),
                rawPowerWatts = dp.optDouble("rp", 0.0),
                inclinePowerWatts = dp.optDouble("ip", 0.0),
                cadenceSpm = dp.optInt("cd", 0),
                strydSpeedKph = dp.optDouble("ssp", 0.0),
                rawTreadmillSpeedKph = dp.optDouble("rsp", 0.0),
                rawTreadmillInclinePercent = dp.optDouble("rin", 0.0),
                stepIndex = dp.optInt("si", -1),
                stepName = dp.optString("sn", ""),
                allHrSensors = dp.optJSONObject("ahs")?.let { obj ->
                    obj.keys().asSequence().associate { it.toInt() to obj.getInt(it) }
                } ?: emptyMap(),
                primaryHrIndex = dp.optInt("phi", -1),
                dfaAlpha1BySensor = dp.optJSONObject("dfa")?.let { obj ->
                    obj.keys().asSequence().associate { it.toInt() to obj.getDouble(it) }
                } ?: emptyMap(),
                tymeTimestampTicks = dp.optLong("tts", -1L),
                tymeBreathRateBrpm = dp.optDouble("tbr", 0.0),
                tymeTidalVolume = dp.optInt("ttv", 0),
                tymeMinuteVolume = dp.optDouble("tmv", 0.0),
                tymeDeviceName = dp.optString("tdn", ""),
                courseLatitude = if (dp.has("clat")) dp.getDouble("clat") else null,
                courseLongitude = if (dp.has("clon")) dp.getDouble("clon") else null,
                courseElevationM = if (dp.has("cele")) dp.getDouble("cele") else null,
                courseDistanceM = if (dp.has("cdi")) dp.getDouble("cdi") else null
            )
        }
    }

    private fun serializePauseEvents(events: List<PauseEvent>): JSONArray {
        return JSONArray().apply {
            events.forEach { pe ->
                put(JSONObject().apply {
                    put("ts", pe.timestampMs)
                    put("p", pe.isPause)
                })
            }
        }
    }

    private fun deserializePauseEvents(jsonArray: JSONArray): List<PauseEvent> {
        return (0 until jsonArray.length()).map { i ->
            val pe = jsonArray.getJSONObject(i)
            PauseEvent(timestampMs = pe.getLong("ts"), isPause = pe.getBoolean("p"))
        }
    }

    private fun serializeExecutionSteps(steps: List<ExecutionStep>): JSONArray {
        return JSONArray().apply {
            steps.forEach { step ->
                put(JSONObject().apply {
                    put("id", step.stepId)
                    put("ty", step.type.name)
                    put("dt", step.durationType.name)
                    step.durationSeconds?.let { put("ds", it) }
                    step.durationMeters?.let { put("dm", it) }
                    put("pk", step.paceTargetKph)
                    step.paceEndTargetKph?.let { put("pe", it) }
                    put("inc", step.inclineTargetPercent)
                    put("aam", step.autoAdjustMode.name)
                    step.adjustmentType?.let { put("adj", it.name) }
                    step.hrTargetMinPercent?.let { put("hrmin", it) }
                    step.hrTargetMaxPercent?.let { put("hrmax", it) }
                    step.powerTargetMinPercent?.let { put("pwmin", it) }
                    step.powerTargetMaxPercent?.let { put("pwmax", it) }
                    put("eec", step.earlyEndCondition.name)
                    step.hrEndTargetMinPercent?.let { put("hemin", it) }
                    step.hrEndTargetMaxPercent?.let { put("hemax", it) }
                    step.repeatIteration?.let { put("ri", it) }
                    step.repeatTotal?.let { put("rt", it) }
                    put("dn", step.displayName)
                    put("sik", step.stepIdentityKey)
                })
            }
        }
    }

    private fun deserializeExecutionSteps(jsonArray: JSONArray): List<ExecutionStep> {
        return (0 until jsonArray.length()).map { i ->
            val step = jsonArray.getJSONObject(i)
            ExecutionStep(
                stepId = step.getLong("id"),
                type = StepType.valueOf(step.getString("ty")),
                durationType = DurationType.valueOf(step.getString("dt")),
                durationSeconds = if (step.has("ds")) step.getInt("ds") else null,
                durationMeters = if (step.has("dm")) step.getInt("dm") else null,
                paceTargetKph = step.getDouble("pk"),
                paceEndTargetKph = if (step.has("pe")) step.getDouble("pe") else null,
                inclineTargetPercent = step.getDouble("inc"),
                autoAdjustMode = AutoAdjustMode.valueOf(step.optString("aam", AutoAdjustMode.NONE.name)),
                adjustmentType = step.optString("adj").takeIf { it.isNotEmpty() }?.let { AdjustmentType.valueOf(it) },
                hrTargetMinPercent = if (step.has("hrmin")) step.getDouble("hrmin") else null,
                hrTargetMaxPercent = if (step.has("hrmax")) step.getDouble("hrmax") else null,
                powerTargetMinPercent = if (step.has("pwmin")) step.getDouble("pwmin") else null,
                powerTargetMaxPercent = if (step.has("pwmax")) step.getDouble("pwmax") else null,
                earlyEndCondition = EarlyEndCondition.valueOf(step.optString("eec", EarlyEndCondition.NONE.name)),
                hrEndTargetMinPercent = if (step.has("hemin")) step.getDouble("hemin") else null,
                hrEndTargetMaxPercent = if (step.has("hemax")) step.getDouble("hemax") else null,
                repeatIteration = if (step.has("ri")) step.getInt("ri") else null,
                repeatTotal = if (step.has("rt")) step.getInt("rt") else null,
                displayName = step.optString("dn", ""),
                stepIdentityKey = step.optString("sik", "")
            )
        }
    }

    private fun serializeWorkoutSteps(steps: List<WorkoutStep>): JSONArray {
        return JSONArray().apply {
            steps.forEach { step ->
                put(JSONObject().apply {
                    put("id", step.id)
                    put("wid", step.workoutId)
                    put("oi", step.orderIndex)
                    put("ty", step.type.name)
                    put("dt", step.durationType.name)
                    step.durationSeconds?.let { put("ds", it) }
                    step.durationMeters?.let { put("dm", it) }
                    put("eec", step.earlyEndCondition.name)
                    step.hrEndTargetMinPercent?.let { put("hemin", it) }
                    step.hrEndTargetMaxPercent?.let { put("hemax", it) }
                    put("pk", step.paceTargetKph)
                    step.paceEndTargetKph?.let { put("pe", it) }
                    put("inc", step.inclineTargetPercent)
                    put("aam", step.autoAdjustMode.name)
                    step.adjustmentType?.let { put("adj", it.name) }
                    step.hrTargetMinPercent?.let { put("hrmin", it) }
                    step.hrTargetMaxPercent?.let { put("hrmax", it) }
                    step.powerTargetMinPercent?.let { put("pwmin", it) }
                    step.powerTargetMaxPercent?.let { put("pwmax", it) }
                    step.repeatCount?.let { put("rc", it) }
                    step.parentRepeatStepId?.let { put("pr", it) }
                })
            }
        }
    }

    private fun deserializeWorkoutSteps(jsonArray: JSONArray): List<WorkoutStep> {
        return (0 until jsonArray.length()).map { i ->
            val step = jsonArray.getJSONObject(i)
            WorkoutStep(
                id = step.getLong("id"),
                workoutId = step.getLong("wid"),
                orderIndex = step.getInt("oi"),
                type = StepType.valueOf(step.getString("ty")),
                durationType = DurationType.valueOf(step.getString("dt")),
                durationSeconds = if (step.has("ds")) step.getInt("ds") else null,
                durationMeters = if (step.has("dm")) step.getInt("dm") else null,
                earlyEndCondition = EarlyEndCondition.valueOf(step.optString("eec", EarlyEndCondition.NONE.name)),
                hrEndTargetMinPercent = if (step.has("hemin")) step.getDouble("hemin") else null,
                hrEndTargetMaxPercent = if (step.has("hemax")) step.getDouble("hemax") else null,
                paceTargetKph = step.getDouble("pk"),
                paceEndTargetKph = if (step.has("pe")) step.getDouble("pe") else null,
                inclineTargetPercent = step.getDouble("inc"),
                autoAdjustMode = AutoAdjustMode.valueOf(step.optString("aam", AutoAdjustMode.NONE.name)),
                adjustmentType = step.optString("adj").takeIf { it.isNotEmpty() }?.let { AdjustmentType.valueOf(it) },
                hrTargetMinPercent = if (step.has("hrmin")) step.getDouble("hrmin") else null,
                hrTargetMaxPercent = if (step.has("hrmax")) step.getDouble("hrmax") else null,
                powerTargetMinPercent = if (step.has("pwmin")) step.getDouble("pwmin") else null,
                powerTargetMaxPercent = if (step.has("pwmax")) step.getDouble("pwmax") else null,
                repeatCount = if (step.has("rc")) step.getInt("rc") else null,
                parentRepeatStepId = if (step.has("pr")) step.getLong("pr") else null
            )
        }
    }

    private fun serializeUserSettings(settings: UserExportSettings): JSONObject {
        return JSONObject().apply {
            put("hrRest", settings.hrRest)
            put("lthr", settings.lthrBpm)
            put("ftp", settings.ftpWatts)
            put("pace", settings.thresholdPaceKph)
            put("man", settings.fitManufacturer)
            put("prod", settings.fitProductId)
            put("ser", settings.fitDeviceSerial)
            put("sw", settings.fitSoftwareVersion)
        }
    }

    private fun deserializeUserSettings(json: JSONObject): UserExportSettings {
        return UserExportSettings(
            hrRest = json.getInt("hrRest"),
            lthrBpm = json.getInt("lthr"),
            ftpWatts = json.getInt("ftp"),
            thresholdPaceKph = json.getDouble("pace"),
            fitManufacturer = json.getInt("man"),
            fitProductId = json.getInt("prod"),
            fitDeviceSerial = json.getLong("ser"),
            fitSoftwareVersion = json.getInt("sw")
        )
    }

    private fun serializeTrack(track: CourseGeometry.CourseTrack): JSONObject {
        return JSONObject().apply {
            track.name?.let { put("name", it) }
            put("dist", track.totalDistanceM)
            put("gain", track.elevationGainM)
            put("pts", JSONArray().apply {
                track.points.forEach { point ->
                    put(JSONObject().apply {
                        put("lat", point.latitude)
                        put("lon", point.longitude)
                        put("d", point.distanceM)
                        put("raw", point.rawElevationM)
                        put("ele", point.smoothedElevationM)
                    })
                }
            })
        }
    }

    private fun deserializeTrack(json: JSONObject): CourseGeometry.CourseTrack {
        val pointsJson = json.getJSONArray("pts")
        val points = (0 until pointsJson.length()).map { i ->
            val point = pointsJson.getJSONObject(i)
            CourseGeometry.TrackPoint(
                latitude = point.getDouble("lat"),
                longitude = point.getDouble("lon"),
                distanceM = point.getDouble("d"),
                rawElevationM = point.getDouble("raw"),
                smoothedElevationM = point.getDouble("ele")
            )
        }
        return CourseGeometry.CourseTrack(
            name = if (json.has("name")) json.getString("name") else null,
            points = points,
            totalDistanceM = json.getDouble("dist"),
            elevationGainM = json.getDouble("gain")
        )
    }

    companion object {
        private const val DIR_NAME = "pending_fit_exports"
        private const val VERSION = 1
    }
}
