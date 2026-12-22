package io.github.avikulin.thud.service.garmin

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/**
 * Reads structured running workouts from Garmin Connect using the active
 * profile's existing OAuth session in [GarminConnectUploader].
 */
class GarminWorkoutClient(private val uploader: GarminConnectUploader) {

    companion object {
        private const val TAG = "GarminWorkoutClient"
        private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

        fun isRunningSport(sportTypeKey: String?): Boolean {
            if (sportTypeKey.isNullOrBlank()) return true
            val key = sportTypeKey.lowercase()
            if (key.contains("cycl") || key.contains("bik") || key.contains("swim") ||
                key.contains("strength") || key.contains("yoga") || key.contains("walk")
            ) {
                return false
            }
            return key.contains("run") || key.contains("treadmill")
        }

        /**
         * Parse calendar-service month JSON into scheduled running workouts.
         */
        fun parseCalendarMonth(json: String, today: LocalDate): List<GarminScheduledWorkout> {
            if (json.isBlank()) return emptyList()
            return try {
                val root = JSONObject(json)
                val items = root.optJSONArray("calendarItems") ?: return emptyList()
                parseCalendarItems(items, today)
            } catch (_: Exception) {
                emptyList()
            }
        }

        fun parseCalendarItems(items: JSONArray, today: LocalDate): List<GarminScheduledWorkout> {
            val result = mutableListOf<GarminScheduledWorkout>()
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val itemType = item.optString("itemType", "")
                val workoutId = item.optLong("workoutId", 0L)
                if (workoutId <= 0L) continue
                if (itemType.isNotEmpty() && itemType != "workout" &&
                    !itemType.contains("workout", ignoreCase = true)
                ) {
                    continue
                }
                val sport = item.optString("sportTypeKey", "").ifEmpty {
                    item.optJSONObject("sportType")?.optString("sportTypeKey", "") ?: ""
                }
                if (!isRunningSport(sport.ifEmpty { null })) continue
                val dateStr = item.optString("date", "")
                val date = parseDate(dateStr) ?: continue
                if (date.isBefore(today)) continue
                val title = item.optString("title", "").ifEmpty {
                    item.optString("workoutName", "Workout")
                }
                result.add(
                    GarminScheduledWorkout(
                        workoutId = workoutId,
                        name = title,
                        date = date.format(DATE_FORMAT),
                        sportTypeKey = sport.ifEmpty { null }
                    )
                )
            }
            return result
        }

        /**
         * Parse workoutScheduleByPeriod JSON. Accepts a raw array or an object
         * wrapping the array. Returns empty on 404-style empty bodies.
         */
        fun parseSchedulePeriod(json: String, today: LocalDate): List<GarminScheduledWorkout> {
            if (json.isBlank()) return emptyList()
            return try {
                val array = when {
                    json.trimStart().startsWith("[") -> JSONArray(json)
                    else -> {
                        val obj = JSONObject(json)
                        obj.optJSONArray("workoutScheduleList")
                            ?: obj.optJSONArray("scheduledWorkouts")
                            ?: obj.optJSONArray("workoutSchedules")
                            ?: JSONArray()
                    }
                }
                parseScheduleArray(array, today)
            } catch (_: Exception) {
                emptyList()
            }
        }

        fun parseScheduleArray(array: JSONArray, today: LocalDate): List<GarminScheduledWorkout> {
            val result = mutableListOf<GarminScheduledWorkout>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val workoutObj = item.optJSONObject("workout")
                val workoutId = when {
                    item.optLong("workoutId", 0L) > 0L -> item.optLong("workoutId")
                    workoutObj != null -> workoutObj.optLong("workoutId", 0L)
                    else -> 0L
                }
                if (workoutId <= 0L) continue
                val sport = workoutObj?.optJSONObject("sportType")?.optString("sportTypeKey", "")
                    ?: item.optString("sportTypeKey", "")
                if (!isRunningSport(sport.ifEmpty { null })) continue
                val dateStr = item.optString("calendarDate", "").ifEmpty {
                    item.optString("date", "")
                }
                val date = parseDate(dateStr) ?: continue
                if (date.isBefore(today)) continue
                val name = workoutObj?.optString("workoutName", "")?.ifEmpty { null }
                    ?: item.optString("workoutName", "").ifEmpty { null }
                    ?: item.optString("title", "Workout")
                result.add(
                    GarminScheduledWorkout(
                        workoutId = workoutId,
                        name = name,
                        date = date.format(DATE_FORMAT),
                        sportTypeKey = sport.ifEmpty { null }
                    )
                )
            }
            return result
        }

        fun parseWorkoutLibrary(json: String): List<GarminLibraryWorkout> {
            if (json.isBlank()) return emptyList()
            return try {
                val array = when {
                    json.trimStart().startsWith("[") -> JSONArray(json)
                    else -> JSONObject(json).optJSONArray("workouts") ?: JSONArray()
                }
                val result = mutableListOf<GarminLibraryWorkout>()
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val workoutId = item.optLong("workoutId", 0L)
                    if (workoutId <= 0L) continue
                    val sport = item.optJSONObject("sportType")?.optString("sportTypeKey", "")
                        ?: item.optString("sportTypeKey", "")
                    if (!isRunningSport(sport.ifEmpty { null })) continue
                    result.add(
                        GarminLibraryWorkout(
                            workoutId = workoutId,
                            name = item.optString("workoutName", "Workout"),
                            sportTypeKey = sport.ifEmpty { null },
                            estimatedDurationSeconds = item.optInt("estimatedDurationInSecs", 0)
                                .takeIf { it > 0 },
                            estimatedDistanceMeters = item.optDouble("estimatedDistanceInMeters", 0.0)
                                .takeIf { it > 0.0 }?.toInt()
                        )
                    )
                }
                result
            } catch (_: Exception) {
                emptyList()
            }
        }

        /**
         * Merge scheduled lists, keeping the first occurrence of each workoutId+date.
         */
        fun mergeScheduled(
            primary: List<GarminScheduledWorkout>,
            secondary: List<GarminScheduledWorkout>
        ): List<GarminScheduledWorkout> {
            val seen = linkedSetOf<String>()
            val merged = mutableListOf<GarminScheduledWorkout>()
            for (item in primary + secondary) {
                val key = "${item.workoutId}|${item.date}"
                if (seen.add(key)) merged.add(item)
            }
            return merged.sortedWith(compareBy({ it.date }, { it.name }))
        }

        private fun parseDate(value: String): LocalDate? {
            if (value.isBlank()) return null
            return try {
                LocalDate.parse(value.take(10), DATE_FORMAT)
            } catch (_: Exception) {
                null
            }
        }
    }

    fun isAuthenticated(): Boolean = uploader.isAuthenticated()

    /**
     * Fetch today-and-upcoming scheduled running workouts from the calendar
     * (current + next month) and the workout schedule period endpoint.
     */
    fun fetchUpcomingScheduled(today: LocalDate = LocalDate.now()): GarminFetchResult<List<GarminScheduledWorkout>> {
        if (!uploader.isAuthenticated()) {
            return GarminFetchResult.NotSignedIn
        }

        val current = YearMonth.from(today)
        val next = current.plusMonths(1)
        val calendarItems = mutableListOf<GarminScheduledWorkout>()

        for (month in listOf(current, next)) {
            when (val result = get("/calendar-service/year/${month.year}/month/${month.monthValue - 1}")) {
                is GarminFetchResult.Success ->
                    calendarItems.addAll(parseCalendarMonth(result.data, today))
                is GarminFetchResult.NotSignedIn -> return GarminFetchResult.NotSignedIn
                is GarminFetchResult.Error -> {
                    Log.w(TAG, "Calendar fetch failed for $month: ${result.message}")
                    if (calendarItems.isEmpty() && month == current) {
                        return result
                    }
                }
            }
        }

        val endDate = next.atEndOfMonth()
        val schedulePath =
            "/workout-service/schedule/workoutScheduleByPeriod?startDate=${today.format(DATE_FORMAT)}" +
                "&endDate=${endDate.format(DATE_FORMAT)}"
        val scheduledFromPeriod = when (val result = get(schedulePath, allowNotFound = true)) {
            is GarminFetchResult.Success -> parseSchedulePeriod(result.data, today)
            is GarminFetchResult.NotSignedIn -> return GarminFetchResult.NotSignedIn
            is GarminFetchResult.Error -> {
                Log.w(TAG, "Schedule period fetch failed: ${result.message}")
                emptyList()
            }
        }

        return GarminFetchResult.Success(mergeScheduled(calendarItems, scheduledFromPeriod))
    }

    fun fetchRunningLibrary(): GarminFetchResult<List<GarminLibraryWorkout>> {
        if (!uploader.isAuthenticated()) {
            return GarminFetchResult.NotSignedIn
        }
        return when (val result = get("/workout-service/workouts?start=0&limit=50&sportTypeKey=running")) {
            is GarminFetchResult.Success -> GarminFetchResult.Success(parseWorkoutLibrary(result.data))
            is GarminFetchResult.NotSignedIn -> GarminFetchResult.NotSignedIn
            is GarminFetchResult.Error -> result
        }
    }

    fun fetchWorkoutDetail(workoutId: Long): GarminFetchResult<String> {
        if (!uploader.isAuthenticated()) {
            return GarminFetchResult.NotSignedIn
        }
        return get("/workout-service/workout/$workoutId")
    }

    private fun get(path: String, allowNotFound: Boolean = false): GarminFetchResult<String> {
        return when (val result = uploader.authenticatedGet(path)) {
            is GarminConnectUploader.AuthenticatedGetResult.Success ->
                GarminFetchResult.Success(result.body)
            is GarminConnectUploader.AuthenticatedGetResult.Unauthenticated ->
                GarminFetchResult.NotSignedIn
            is GarminConnectUploader.AuthenticatedGetResult.HttpError -> {
                if (allowNotFound && (result.code == 404 || result.code == 204)) {
                    GarminFetchResult.Success("")
                } else {
                    GarminFetchResult.Error("Garmin request failed (HTTP ${result.code})")
                }
            }
            is GarminConnectUploader.AuthenticatedGetResult.NetworkError ->
                GarminFetchResult.Error(result.message)
        }
    }
}

data class GarminScheduledWorkout(
    val workoutId: Long,
    val name: String,
    val date: String,
    val sportTypeKey: String? = null
)

data class GarminLibraryWorkout(
    val workoutId: Long,
    val name: String,
    val sportTypeKey: String? = null,
    val estimatedDurationSeconds: Int? = null,
    val estimatedDistanceMeters: Int? = null
)

sealed class GarminFetchResult<out T> {
    data class Success<T>(val data: T) : GarminFetchResult<T>()
    object NotSignedIn : GarminFetchResult<Nothing>()
    data class Error(val message: String) : GarminFetchResult<Nothing>()
}
