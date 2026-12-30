package io.github.avikulin.thud.service.garmin

import android.util.Log
import java.io.File

/**
 * Moves a pre-profile Garmin login into the active profile's token store.
 *
 * The live per-profile file is `<currentPrefsName>.xml`. The only legacy source is
 * `<LEGACY_PREFS_NAME>.xml`. A file named after the current profile is the login
 * itself and is never deleted by migration.
 */
internal object GarminTokenMigration {

    private const val TAG = "GarminUploader"

    const val LEGACY_PREFS_NAME = "GarminConnectTokens"

    data class Tokens(
        val oauth1Token: String,
        val oauth1Secret: String?,
        val oauth2Token: String?,
        val oauth2ExpiresAt: Long,
        val webSessionCookies: String?
    ) {
        fun hasOauth1(): Boolean = oauth1Token.isNotEmpty()
    }

    interface Store {
        fun fileExists(prefsName: String): Boolean
        fun read(prefsName: String): Tokens?
        fun write(prefsName: String, tokens: Tokens): Boolean
        fun deleteFile(prefsName: String)
        fun renameFile(fromPrefsName: String, toPrefsName: String): Boolean
    }

    fun migrate(currentPrefsName: String, store: Store) {
        if (currentPrefsName == LEGACY_PREFS_NAME) return

        val currentExists = store.fileExists(currentPrefsName)
        val legacyExists = store.fileExists(LEGACY_PREFS_NAME)
        if (!legacyExists && !currentExists) return

        try {
            val currentTokens = if (currentExists) safeRead(store, currentPrefsName) else null
            if (currentTokens?.hasOauth1() == true) {
                // Already migrated (or the user signed in on this profile). Keep the
                // live file. Remove a leftover legacy file only after that confirmation.
                if (legacyExists) {
                    Log.d(TAG, "Profile Garmin prefs already have tokens — removing leftover legacy file")
                    store.deleteFile(LEGACY_PREFS_NAME)
                }
                return
            }

            // Current file exists but is unreadable under the profile prefs name.
            // Older builds renamed GarminConnectTokens.xml to the profile filename
            // without re-encrypting, so EncryptedSharedPreferences can only open it
            // under the original legacy name.
            if (!legacyExists && currentExists) {
                recoverIncorrectlyRenamedLegacyFile(currentPrefsName, store)
                return
            }

            if (!legacyExists) return

            val legacyTokens = safeRead(store, LEGACY_PREFS_NAME)
            if (legacyTokens?.hasOauth1() != true) {
                Log.d(TAG, "Legacy Garmin prefs exist but have no tokens — removing leftover legacy file")
                store.deleteFile(LEGACY_PREFS_NAME)
                return
            }

            if (!copyAndConfirm(store, currentPrefsName, legacyTokens)) {
                Log.e(TAG, "Garmin token migration did not confirm the profile copy — keeping legacy file")
                return
            }

            store.deleteFile(LEGACY_PREFS_NAME)
            Log.i(TAG, "Migrated Garmin tokens from '$LEGACY_PREFS_NAME' to '$currentPrefsName'")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to migrate Garmin tokens: ${e.message}", e)
        }
    }

    /**
     * Restore a legacy file that was renamed to the profile filename, copy tokens
     * into the profile store, and only then remove the legacy file. If the profile
     * file is simply a signed-out current-format store, put it back unchanged.
     */
    private fun recoverIncorrectlyRenamedLegacyFile(currentPrefsName: String, store: Store) {
        if (!store.renameFile(currentPrefsName, LEGACY_PREFS_NAME)) {
            Log.e(TAG, "Could not restore incorrectly renamed Garmin prefs file")
            return
        }
        Log.d(TAG, "Restored incorrectly renamed Garmin prefs file")

        try {
            val legacyTokens = safeRead(store, LEGACY_PREFS_NAME)
            if (legacyTokens?.hasOauth1() != true) {
                restoreRenamedFile(store, currentPrefsName)
                return
            }
            if (!copyAndConfirm(store, currentPrefsName, legacyTokens)) {
                restoreRenamedFile(store, currentPrefsName)
                return
            }
            store.deleteFile(LEGACY_PREFS_NAME)
            Log.i(TAG, "Migrated Garmin tokens from '$LEGACY_PREFS_NAME' to '$currentPrefsName'")
        } catch (e: Exception) {
            restoreRenamedFile(store, currentPrefsName)
            throw e
        }
    }

    private fun restoreRenamedFile(store: Store, currentPrefsName: String) {
        if (!store.fileExists(currentPrefsName) && store.fileExists(LEGACY_PREFS_NAME)) {
            store.renameFile(LEGACY_PREFS_NAME, currentPrefsName)
        }
    }

    private fun copyAndConfirm(
        store: Store,
        currentPrefsName: String,
        tokens: Tokens
    ): Boolean {
        if (!store.write(currentPrefsName, tokens)) return false
        val confirmed = safeRead(store, currentPrefsName)
        return confirmed?.oauth1Token == tokens.oauth1Token
    }

    private fun safeRead(store: Store, prefsName: String): Tokens? {
        return try {
            store.read(prefsName)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read Garmin prefs '$prefsName': ${e.message}", e)
            null
        }
    }
}

internal class FileGarminTokenStore(
    private val sharedPrefsDir: File,
    private val opener: (prefsName: String) -> android.content.SharedPreferences
) : GarminTokenMigration.Store {

    override fun fileExists(prefsName: String): Boolean =
        File(sharedPrefsDir, "$prefsName.xml").exists()

    override fun read(prefsName: String): GarminTokenMigration.Tokens? {
        if (!fileExists(prefsName)) return null
        val prefs = opener(prefsName)
        val oauth1 = prefs.getString(GarminConnectUploader.KEY_OAUTH1_TOKEN, null) ?: return null
        if (oauth1.isEmpty()) return null
        return GarminTokenMigration.Tokens(
            oauth1Token = oauth1,
            oauth1Secret = prefs.getString(GarminConnectUploader.KEY_OAUTH1_SECRET, null),
            oauth2Token = prefs.getString(GarminConnectUploader.KEY_OAUTH2_TOKEN, null),
            oauth2ExpiresAt = prefs.getLong(GarminConnectUploader.KEY_OAUTH2_EXPIRES_AT, 0L),
            webSessionCookies = prefs.getString(GarminConnectUploader.KEY_WEB_SESSION_COOKIES, null)
        )
    }

    override fun write(prefsName: String, tokens: GarminTokenMigration.Tokens): Boolean {
        val editor = opener(prefsName).edit()
            .putString(GarminConnectUploader.KEY_OAUTH1_TOKEN, tokens.oauth1Token)
        if (tokens.oauth1Secret != null) {
            editor.putString(GarminConnectUploader.KEY_OAUTH1_SECRET, tokens.oauth1Secret)
        }
        if (tokens.oauth2Token != null) {
            editor.putString(GarminConnectUploader.KEY_OAUTH2_TOKEN, tokens.oauth2Token)
        }
        if (tokens.oauth2ExpiresAt != 0L) {
            editor.putLong(GarminConnectUploader.KEY_OAUTH2_EXPIRES_AT, tokens.oauth2ExpiresAt)
        }
        if (tokens.webSessionCookies != null) {
            editor.putString(GarminConnectUploader.KEY_WEB_SESSION_COOKIES, tokens.webSessionCookies)
        }
        return editor.commit()
    }

    override fun deleteFile(prefsName: String) {
        File(sharedPrefsDir, "$prefsName.xml").delete()
    }

    override fun renameFile(fromPrefsName: String, toPrefsName: String): Boolean {
        val from = File(sharedPrefsDir, "$fromPrefsName.xml")
        val to = File(sharedPrefsDir, "$toPrefsName.xml")
        if (!from.exists() || to.exists()) return false
        return from.renameTo(to)
    }
}
