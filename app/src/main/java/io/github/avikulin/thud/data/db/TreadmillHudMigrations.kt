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

    /**
     * Version 12 → 13: saved GPX / Garmin courses for Course Mode.
     */
    val MIGRATION_12_13_SQL = listOf(
        """
        CREATE TABLE IF NOT EXISTS courses (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            name TEXT NOT NULL,
            garminCourseId INTEGER,
            source TEXT NOT NULL,
            pointsJson TEXT NOT NULL,
            distanceMeters REAL NOT NULL,
            elevationGainMeters REAL NOT NULL,
            importedAt INTEGER NOT NULL,
            lastUsedAt INTEGER
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS index_courses_garminCourseId ON courses(garminCourseId)"
    )
}
