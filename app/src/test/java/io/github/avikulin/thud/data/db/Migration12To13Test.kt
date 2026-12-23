package io.github.avikulin.thud.data.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.sql.DriverManager

class Migration12To13Test {

    @Test
    fun migrationSqlCreatesCoursesTableWithoutDroppingWorkouts() {
        assertEquals(2, TreadmillHudMigrations.MIGRATION_12_13_SQL.size)
        assertTrue(TreadmillHudMigrations.MIGRATION_12_13_SQL[0].contains("CREATE TABLE IF NOT EXISTS courses"))
        TreadmillHudMigrations.MIGRATION_12_13_SQL.forEach { sql ->
            assertTrue("Migration must not drop tables: $sql", !sql.contains("DROP", ignoreCase = true))
        }
    }

    @Test
    fun migrationCreatesCoursesTableAndPreservesWorkouts() {
        Class.forName("org.sqlite.JDBC")
        DriverManager.getConnection("jdbc:sqlite::memory:").use { connection ->
            connection.createStatement().use { statement ->
                statement.execute(
                    """
                    CREATE TABLE workouts (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        name TEXT NOT NULL
                    )
                    """.trimIndent()
                )
                statement.execute("INSERT INTO workouts (id, name) VALUES (7, 'Existing Tempo')")
                TreadmillHudMigrations.MIGRATION_12_13_SQL.forEach { sql ->
                    statement.execute(sql)
                }
                statement.executeQuery("SELECT name FROM workouts WHERE id = 7").use { rows ->
                    assertTrue(rows.next())
                    assertEquals("Existing Tempo", rows.getString("name"))
                }
                statement.execute(
                    """
                    INSERT INTO courses (
                        name, garminCourseId, source, pointsJson, distanceMeters,
                        elevationGainMeters, importedAt, lastUsedAt
                    ) VALUES (
                        'Ridge', 42, 'garmin', '[]', 5200.0, 140.0, 1000, NULL
                    )
                    """.trimIndent()
                )
                statement.executeQuery("SELECT name, garminCourseId, source FROM courses").use { rows ->
                    assertTrue(rows.next())
                    assertEquals("Ridge", rows.getString("name"))
                    assertEquals(42L, rows.getLong("garminCourseId"))
                    assertEquals("garmin", rows.getString("source"))
                }
            }
        }
    }
}
