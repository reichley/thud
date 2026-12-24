package io.github.avikulin.thud.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A saved GPX course imported from Garmin Connect or a local file.
 * Points are stored as JSON via [io.github.avikulin.thud.util.CoursePointCodec].
 */
@Entity(
    tableName = "courses",
    indices = [Index(value = ["garminCourseId"], unique = false)]
)
data class Course(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val name: String,
    val garminCourseId: Long? = null,
    val source: String,
    val pointsJson: String,
    val distanceMeters: Double,
    val elevationGainMeters: Double,
    val importedAt: Long = System.currentTimeMillis(),
    val lastUsedAt: Long? = null
) {
    companion object {
        const val SOURCE_GARMIN = "garmin"
        const val SOURCE_GPX = "gpx"
    }
}
