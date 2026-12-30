package io.github.avikulin.thud.service.garmin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Garmin login files must survive startup migration. The previous migrator treated
 * GarminConnectTokens_<profile>.xml as leftover legacy data and deleted it.
 */
class GarminTokenMigrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var store: FakeGarminTokenStore

    private val profileA = "GarminConnectTokens_cb3ad612"
    private val profileB = "GarminConnectTokens_guest"
    private val tokensA = tokens("oauth1-a", "secret-a", "oauth2-a")
    private val tokensB = tokens("oauth1-b", "secret-b", "oauth2-b")
    private val legacyTokens = tokens("oauth1-legacy", "secret-legacy", "oauth2-legacy")

    @Before
    fun setUp() {
        store = FakeGarminTokenStore(tempFolder.root)
    }

    @Test
    fun existingProfileLoginSurvivesStartupMigration() {
        store.put(profileA, tokensA)

        GarminTokenMigration.migrate(profileA, store)

        assertTrue(store.fileExists(profileA))
        assertEquals(tokensA, store.read(profileA))
        assertFalse(store.fileExists(GarminTokenMigration.LEGACY_PREFS_NAME))
    }

    @Test
    fun repeatedStartupsKeepEveryProfileLogin() {
        store.put(profileA, tokensA)
        store.put(profileB, tokensB)

        repeat(3) {
            GarminTokenMigration.migrate(profileA, store)
            GarminTokenMigration.migrate(profileB, store)
        }

        assertEquals(tokensA, store.read(profileA))
        assertEquals(tokensB, store.read(profileB))
        assertTrue(store.fileExists(profileA))
        assertTrue(store.fileExists(profileB))
    }

    @Test
    fun genuineLegacyLoginMigratesThenLegacyFileIsRemoved() {
        store.put(GarminTokenMigration.LEGACY_PREFS_NAME, legacyTokens)

        GarminTokenMigration.migrate(profileA, store)

        assertEquals(legacyTokens, store.read(profileA))
        assertTrue(store.fileExists(profileA))
        assertFalse(store.fileExists(GarminTokenMigration.LEGACY_PREFS_NAME))
    }

    @Test
    fun legacyFileIsKeptUntilNewProfileFileHoldsTheTokens() {
        store.put(GarminTokenMigration.LEGACY_PREFS_NAME, legacyTokens)
        store.failWrites = true

        GarminTokenMigration.migrate(profileA, store)

        assertEquals(legacyTokens, store.read(GarminTokenMigration.LEGACY_PREFS_NAME))
        assertTrue(store.fileExists(GarminTokenMigration.LEGACY_PREFS_NAME))
        assertNull(store.read(profileA))
    }

    @Test
    fun interruptedMigrationKeepsTheOnlyCopy() {
        store.put(GarminTokenMigration.LEGACY_PREFS_NAME, legacyTokens)
        store.interruptAfterWrite = true

        GarminTokenMigration.migrate(profileA, store)

        val surviving = store.read(profileA) ?: store.read(GarminTokenMigration.LEGACY_PREFS_NAME)
        assertNotNull(surviving)
        assertEquals(legacyTokens.oauth1Token, surviving!!.oauth1Token)
        assertTrue(
            store.fileExists(profileA) || store.fileExists(GarminTokenMigration.LEGACY_PREFS_NAME)
        )
    }

    @Test
    fun alreadyMigratedProfileDeletesLeftoverLegacyWithoutTouchingCurrentLogin() {
        store.put(profileA, tokensA)
        store.put(GarminTokenMigration.LEGACY_PREFS_NAME, legacyTokens)

        GarminTokenMigration.migrate(profileA, store)

        assertEquals(tokensA, store.read(profileA))
        assertTrue(store.fileExists(profileA))
        assertFalse(store.fileExists(GarminTokenMigration.LEGACY_PREFS_NAME))
    }

    @Test
    fun oneProfileLoginIsNeverCopiedIntoOrDeletedByAnotherProfile() {
        store.put(profileA, tokensA)

        GarminTokenMigration.migrate(profileB, store)

        assertEquals(tokensA, store.read(profileA))
        assertTrue(store.fileExists(profileA))
        assertNull(store.read(profileB))
        assertFalse(store.fileExists(profileB))
    }

    @Test
    fun migratingOneProfileLeavesTheOtherProfileLoginIntact() {
        store.put(profileA, tokensA)
        store.put(GarminTokenMigration.LEGACY_PREFS_NAME, legacyTokens)

        GarminTokenMigration.migrate(profileB, store)

        assertEquals(tokensA, store.read(profileA))
        assertTrue(store.fileExists(profileA))
        assertEquals(legacyTokens, store.read(profileB))
        assertFalse(store.fileExists(GarminTokenMigration.LEGACY_PREFS_NAME))
    }

    @Test
    fun explicitSignOutClearsOnlyThatProfilesLogin() {
        store.put(profileA, tokensA)
        store.put(profileB, tokensB)

        store.clear(profileA)
        GarminTokenMigration.migrate(profileA, store)
        GarminTokenMigration.migrate(profileB, store)

        assertNull(store.read(profileA))
        assertEquals(tokensB, store.read(profileB))
        assertTrue(store.fileExists(profileB))
    }

    @Test
    fun incorrectlyRenamedLegacyFileStillMigrates() {
        store.putBoundToName(
            encryptionName = GarminTokenMigration.LEGACY_PREFS_NAME,
            filePrefsName = profileA,
            tokens = legacyTokens
        )

        GarminTokenMigration.migrate(profileA, store)

        assertEquals(legacyTokens, store.read(profileA))
        assertTrue(store.fileExists(profileA))
        assertFalse(store.fileExists(GarminTokenMigration.LEGACY_PREFS_NAME))
    }

    private fun tokens(oauth1: String, secret: String, oauth2: String) =
        GarminTokenMigration.Tokens(
            oauth1Token = oauth1,
            oauth1Secret = secret,
            oauth2Token = oauth2,
            oauth2ExpiresAt = 1_700_000_000_000L,
            webSessionCookies = "cookie-$oauth1"
        )
}

/**
 * Filename-bound token store used by unit tests. EncryptedSharedPreferences on a
 * device ties ciphertext to the prefs name, so a raw rename is unreadable until
 * the original name is restored.
 */
internal class FakeGarminTokenStore(
    private val dir: File
) : GarminTokenMigration.Store {

    private val payloads = mutableMapOf<String, GarminTokenMigration.Tokens>()
    private val fileEncryptionName = mutableMapOf<String, String>()

    var failWrites: Boolean = false
    var interruptAfterWrite: Boolean = false

    fun put(prefsName: String, tokens: GarminTokenMigration.Tokens) {
        putBoundToName(encryptionName = prefsName, filePrefsName = prefsName, tokens = tokens)
    }

    fun putBoundToName(
        encryptionName: String,
        filePrefsName: String,
        tokens: GarminTokenMigration.Tokens
    ) {
        payloads[encryptionName] = tokens
        fileEncryptionName[filePrefsName] = encryptionName
        File(dir, "$filePrefsName.xml").writeText("encrypted")
    }

    fun clear(prefsName: String) {
        payloads.remove(prefsName)
        fileEncryptionName[prefsName] = prefsName
        File(dir, "$prefsName.xml").writeText("cleared")
    }

    override fun fileExists(prefsName: String): Boolean =
        File(dir, "$prefsName.xml").exists()

    override fun read(prefsName: String): GarminTokenMigration.Tokens? {
        if (!fileExists(prefsName)) return null
        val encryptionName = fileEncryptionName[prefsName] ?: return null
        if (encryptionName != prefsName) return null
        return payloads[encryptionName]
    }

    override fun write(prefsName: String, tokens: GarminTokenMigration.Tokens): Boolean {
        if (failWrites) return false
        payloads[prefsName] = tokens
        fileEncryptionName[prefsName] = prefsName
        File(dir, "$prefsName.xml").writeText("encrypted")
        if (interruptAfterWrite) {
            throw IllegalStateException("simulated interrupt after writing migrated tokens")
        }
        return true
    }

    override fun deleteFile(prefsName: String) {
        File(dir, "$prefsName.xml").delete()
        val encryptionName = fileEncryptionName.remove(prefsName)
        if (encryptionName != null && fileEncryptionName.values.none { it == encryptionName }) {
            payloads.remove(encryptionName)
        }
    }

    override fun renameFile(fromPrefsName: String, toPrefsName: String): Boolean {
        val from = File(dir, "$fromPrefsName.xml")
        val to = File(dir, "$toPrefsName.xml")
        if (!from.exists() || to.exists()) return false
        if (!from.renameTo(to)) return false
        val encryptionName = fileEncryptionName.remove(fromPrefsName)
        if (encryptionName != null) {
            fileEncryptionName[toPrefsName] = encryptionName
        }
        return true
    }
}
