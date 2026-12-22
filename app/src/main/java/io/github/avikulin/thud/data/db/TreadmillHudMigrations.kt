package io.github.avikulin.thud.data.db

/**
 * Room migration SQL kept free of Android/Room types so unit tests can
 * verify schema changes on the JVM.
 */
object TreadmillHudMigrations {
    /**
     * Version 11 → 12: nullable Garmin Connect import identifiers.
     * Existing workout rows are preserved.
     */
    val MIGRATION_11_12_SQL = listOf(
        "ALTER TABLE workouts ADD COLUMN garminWorkoutId INTEGER DEFAULT NULL",
        "ALTER TABLE workouts ADD COLUMN garminScheduledDate TEXT DEFAULT NULL"
    )
}
