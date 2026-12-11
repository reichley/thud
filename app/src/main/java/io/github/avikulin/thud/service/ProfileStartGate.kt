package io.github.avikulin.thud.service

/**
 * Decides whether a start is a fresh start that must wait for a profile
 * (and that profile's PIN, when one is set) before the belt or a workout moves.
 *
 * Resume, an already-running belt, an in-progress session, and a programmatic
 * start skip the picker. The belt is not started by this class — callers start
 * only after [GateResult.Proceed] or [ConfirmResult.Accepted] with a request.
 */
enum class BeltPhase {
    /** Idle, stopped, results, or unknown. A start from here is from scratch. */
    IDLE,
    /** Paused workout. Start means resume. */
    PAUSED,
    /** Belt or workout already running. */
    RUNNING
}

/**
 * What the user asked to start. Carried across a profile switch when the
 * action still makes sense on the profile that was just unlocked.
 */
sealed class StartRequest {
    /** Physical console Start. Fresh start runs the preloaded free run. */
    data object Physical : StartRequest()

    /** Touchscreen pace selection. [adjustedKph] is the calibrated speed. */
    data class Pace(val adjustedKph: Double) : StartRequest()

    /**
     * Editor RUN. The workout row lives in the active profile's database,
     * so it cannot be started after a switch to a different profile.
     */
    data class Workout(val workoutId: Long) : StartRequest()
}

object ProfileStartGate {
    /**
     * @param sessionActive Engine running/paused, recording, or unexported samples.
     *   That session already belongs to the active profile.
     */
    fun requiresConfirmation(
        belt: BeltPhase,
        sessionActive: Boolean,
        programmaticStartInProgress: Boolean
    ): Boolean {
        if (programmaticStartInProgress) return false
        if (belt == BeltPhase.PAUSED || belt == BeltPhase.RUNNING) return false
        if (sessionActive) return false
        return true
    }
}

enum class PinStatus {
    /** No PIN on the profile, or the entered PIN matches. */
    OK,
    /** Profile has a PIN and the user has not entered one yet. */
    NEED_PIN,
    /** Digits were entered but they do not match the stored hash. */
    WRONG,
    /** Not 4–8 digits. Do not check the hash. */
    INVALID
}

/**
 * PIN check for the start gate. Uses [ProfileManager.hashPin] and
 * [ProfileManager.isValidPinFormat] — the same hash the User settings
 * Set / Change / Remove Pin buttons store.
 */
object ProfilePinCheck {
    fun check(pinHash: String?, enteredPin: String?): PinStatus {
        if (pinHash.isNullOrEmpty()) return PinStatus.OK
        if (enteredPin == null) return PinStatus.NEED_PIN
        if (!ProfileManager.isValidPinFormat(enteredPin)) return PinStatus.INVALID
        if (ProfileManager.hashPin(enteredPin) != pinHash) return PinStatus.WRONG
        return PinStatus.OK
    }
}

sealed class GateResult {
    /** No picker. Caller may start immediately. */
    data class Proceed(val request: StartRequest) : GateResult()

    /** Show the profile list. Do not start. */
    data object ShowPicker : GateResult()

    /** Picker is already up. Do not start and do not replace the pending request. */
    data object AlreadyShowing : GateResult()
}

sealed class ConfirmResult {
    data object NeedPin : ConfirmResult()
    data object WrongPin : ConfirmResult()
    data object InvalidPin : ConfirmResult()

    /** Confirm was called when nothing was waiting. Do not start. */
    data object NotAwaiting : ConfirmResult()

    /**
     * Profile accepted.
     *
     * @param switchesProfile Selected profile is not the active one. Caller restarts
     *   onto [profileId] before running [request].
     * @param unlockedWithPin The profile has a PIN and the entered PIN matched.
     * @param request Null when a workout cannot move to another profile.
     *   Caller switches profile and does not start the belt.
     */
    data class Accepted(
        val profileId: String,
        val profileName: String,
        val switchesProfile: Boolean,
        val unlockedWithPin: Boolean,
        val request: StartRequest?
    ) : ConfirmResult()
}

/**
 * One fresh-start attempt. UI-thread only.
 * Pending state stays set across a wrong PIN so the belt cannot start until
 * the profile is actually accepted or the user cancels.
 */
class ProfileStartController {
    private var pending: StartRequest? = null

    val isAwaitingProfile: Boolean get() = pending != null

    fun onStartRequested(
        belt: BeltPhase,
        sessionActive: Boolean,
        programmaticStartInProgress: Boolean,
        request: StartRequest
    ): GateResult {
        if (pending != null) return GateResult.AlreadyShowing
        if (!ProfileStartGate.requiresConfirmation(belt, sessionActive, programmaticStartInProgress)) {
            return GateResult.Proceed(request)
        }
        pending = request
        return GateResult.ShowPicker
    }

    fun onProfileConfirmed(
        activeProfileId: String,
        selectedProfileId: String,
        selectedProfileName: String,
        pinHash: String?,
        enteredPin: String?
    ): ConfirmResult {
        val request = pending ?: return ConfirmResult.NotAwaiting
        return when (ProfilePinCheck.check(pinHash, enteredPin)) {
            PinStatus.NEED_PIN -> ConfirmResult.NeedPin
            PinStatus.WRONG -> ConfirmResult.WrongPin
            PinStatus.INVALID -> ConfirmResult.InvalidPin
            PinStatus.OK -> {
                pending = null
                val switches = selectedProfileId != activeProfileId
                val carried = if (switches && request is StartRequest.Workout) null else request
                ConfirmResult.Accepted(
                    profileId = selectedProfileId,
                    profileName = selectedProfileName,
                    switchesProfile = switches,
                    unlockedWithPin = !pinHash.isNullOrEmpty(),
                    request = carried
                )
            }
        }
    }

    /** User backed out of the profile list. The belt stays stopped. */
    fun onCancel() {
        pending = null
    }
}
