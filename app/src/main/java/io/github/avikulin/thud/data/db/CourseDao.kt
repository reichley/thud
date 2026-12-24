package io.github.avikulin.thud.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import io.github.avikulin.thud.data.entity.Course

@Dao
interface CourseDao {

    @Query("SELECT * FROM courses ORDER BY COALESCE(lastUsedAt, importedAt) DESC")
    suspend fun getAll(): List<Course>

    @Query("SELECT * FROM courses WHERE id = :id")
    suspend fun getById(id: Long): Course?

    @Query("SELECT * FROM courses WHERE garminCourseId = :garminCourseId LIMIT 1")
    suspend fun getByGarminId(garminCourseId: Long): Course?

    @Insert
    suspend fun insert(course: Course): Long

    @Update
    suspend fun update(course: Course)

    @Query("UPDATE courses SET lastUsedAt = :usedAt WHERE id = :id")
    suspend fun touchLastUsed(id: Long, usedAt: Long)

    @Query("DELETE FROM courses WHERE id = :id")
    suspend fun deleteById(id: Long)
}
