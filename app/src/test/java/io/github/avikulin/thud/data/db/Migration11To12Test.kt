package io.github.avikulin.thud.data.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.sql.DriverManager

/**
 * Verifies MIGRATION_11_12 SQL is additive and preserves existing workout rows.
 */
class Migration11To12Test {

    @Test
    fun migrationSqlAddsNullableGarminColumns() {
        assertEquals(2, TreadmillHudMigrations.MIGRATION_11_12_SQL.size)
        assertTrue(
            TreadmillHudMigrations.MIGRATION_11_12_SQL[0].contains(
                "ALTER TABLE workouts ADD COLUMN garminWorkoutId INTEGER DEFAULT NULL"
            )
        )
        assertTrue(
            TreadmillHudMigrations.MIGRATION_11_12_SQL[1].contains(
                "ALTER TABLE workouts ADD COLUMN garminScheduledDate TEXT DEFAULT NULL"
            )
        )
        TreadmillHudMigrations.MIGRATION_11_12_SQL.forEach { sql ->
            assertTrue("Migration must not drop or rebuild tables: $sql", !sql.contains("DROP", ignoreCase = true))
        }
    }

    @Test
    fun migrationPreservesExistingWorkoutsAndAddsColumns() {
        Class.forName("org.sqlite.JDBC")
        DriverManager.getConnection("jdbc:sqlite::memory:").use { connection ->
            connection.createStatement().use { statement ->
                statement.execute(
                    """
                    CREATE TABLE workouts (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        name TEXT NOT NULL,
                        description TEXT,
                        createdAt INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL,
                        estimatedDurationSeconds INTEGER,
                        estimatedDistanceMeters INTEGER,
                        stepCount INTEGER NOT NULL,
                        estimatedTss INTEGER,
                        systemWorkoutType TEXT,
                        useDefaultWarmup INTEGER NOT NULL,
                        useDefaultCooldown INTEGER NOT NULL,
                        adjustmentScope TEXT NOT NULL,
                        lastExecutedAt INTEGER
                    )
                    """.trimIndent()
                )
                statement.execute(
                    """
                    INSERT INTO workouts (
                        id, name, description, createdAt, updatedAt, estimatedDurationSeconds,
                        estimatedDistanceMeters, stepCount, estimatedTss, systemWorkoutType,
                        useDefaultWarmup, useDefaultCooldown, adjustmentScope, lastExecutedAt
                    ) VALUES (
                        7, 'Existing Tempo', 'keep me', 1000, 2000, 1800,
                        5000, 4, 40, NULL,
                        0, 1, 'ALL_STEPS', 3000
                    )
                    """.trimIndent()
                )

                TreadmillHudMigrations.MIGRATION_11_12_SQL.forEach { sql ->
                    statement.execute(sql)
                }

                statement.executeQuery("SELECT * FROM workouts WHERE id = 7").use { rows ->
                    assertTrue(rows.next())
                    assertEquals("Existing Tempo", rows.getString("name"))
                    assertEquals("keep me", rows.getString("description"))
                    assertEquals(1800, rows.getInt("estimatedDurationSeconds"))
                    assertEquals(1, rows.getInt("useDefaultCooldown"))
                    assertEquals("ALL_STEPS", rows.getString("adjustmentScope"))
                    rows.getLong("garminWorkoutId")
                    assertTrue(rows.wasNull())
                    rows.getString("garminScheduledDate")
                    assertTrue(rows.wasNull())
                }

                statement.execute(
                    "UPDATE workouts SET garminWorkoutId = 4242, garminScheduledDate = '2026-12-23' WHERE id = 7"
                )
                statement.executeQuery(
                    "SELECT garminWorkoutId, garminScheduledDate FROM workouts WHERE id = 7"
                ).use { rows ->
                    assertTrue(rows.next())
                    assertEquals(4242L, rows.getLong("garminWorkoutId"))
                    assertEquals("2026-12-23", rows.getString("garminScheduledDate"))
                }
            }
        }
    }
}
