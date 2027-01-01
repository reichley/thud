package io.github.avikulin.thud.service

/**
 * Cold starts (boot, app update, process death) always open Guest.
 * An intentional in-session profile switch is the only restart that keeps
 * the profile that was just selected.
 */
object StartupProfilePolicy {
    fun profileIdOnServiceStart(
        storedActiveId: String,
        profileSwitchRestart: Boolean,
        guestId: String = ProfileManager.GUEST_PROFILE_ID
    ): String {
        return if (profileSwitchRestart) storedActiveId else guestId
    }

    fun requiresStartupPin(pinHash: String?, authenticatedSwitch: Boolean): Boolean {
        return !pinHash.isNullOrEmpty() && !authenticatedSwitch
    }
}
