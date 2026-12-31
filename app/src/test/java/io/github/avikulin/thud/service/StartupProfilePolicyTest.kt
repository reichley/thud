package io.github.avikulin.thud.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupProfilePolicyTest {

    @Test
    fun coldStartUsesGuestEvenWhenNickWasLastActive() {
        assertEquals(
            ProfileManager.GUEST_PROFILE_ID,
            StartupProfilePolicy.profileIdOnServiceStart(
                storedActiveId = "nick",
                profileSwitchRestart = false
            )
        )
    }

    @Test
    fun bootAndAppUpdateStartsAreGuest() {
        assertEquals(
            ProfileManager.GUEST_PROFILE_ID,
            StartupProfilePolicy.profileIdOnServiceStart(
                storedActiveId = ProfileManager.GUEST_PROFILE_ID,
                profileSwitchRestart = false
            )
        )
    }

    @Test
    fun intentionalProfileSwitchKeepsTheUnlockedProfile() {
        assertEquals(
            "nick",
            StartupProfilePolicy.profileIdOnServiceStart(
                storedActiveId = "nick",
                profileSwitchRestart = true
            )
        )
    }

    @Test
    fun switchingBackToGuestStaysGuest() {
        assertEquals(
            ProfileManager.GUEST_PROFILE_ID,
            StartupProfilePolicy.profileIdOnServiceStart(
                storedActiveId = ProfileManager.GUEST_PROFILE_ID,
                profileSwitchRestart = true
            )
        )
    }

    @Test
    fun pinChallengeIsSkippedOnlyAfterAnAuthenticatedSwitch() {
        assertFalse(
            StartupProfilePolicy.requiresStartupPin(
                pinHash = "abc",
                authenticatedSwitch = true
            )
        )
        assertTrue(
            StartupProfilePolicy.requiresStartupPin(
                pinHash = "abc",
                authenticatedSwitch = false
            )
        )
        assertFalse(
            StartupProfilePolicy.requiresStartupPin(
                pinHash = null,
                authenticatedSwitch = false
            )
        )
    }
}
