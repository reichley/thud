package io.github.avikulin.thud.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fresh-start gating and the profile PIN check.
 * The belt and workout start only on Proceed, or on Accepted with a request.
 * Wrong PIN, invalid PIN, cancel, and a workout that cannot change profiles do not.
 */
class ProfileStartGateTest {

    @Test
    fun freshIdleStartRequiresAProfileBeforeAnythingStarts() {
        assertTrue(ProfileStartGate.requiresConfirmation(BeltPhase.IDLE, sessionActive = false, programmaticStartInProgress = false))

        val controller = ProfileStartController()
        val result = controller.onStartRequested(
            BeltPhase.IDLE, sessionActive = false, programmaticStartInProgress = false, StartRequest.Physical
        )
        assertEquals(GateResult.ShowPicker, result)
        assertTrue(controller.isAwaitingProfile)
    }

    @Test
    fun pausedAndRunningStartsProceedWithoutAProfile() {
        assertFalse(ProfileStartGate.requiresConfirmation(BeltPhase.PAUSED, sessionActive = false, programmaticStartInProgress = false))
        assertFalse(ProfileStartGate.requiresConfirmation(BeltPhase.RUNNING, sessionActive = true, programmaticStartInProgress = false))

        val paused = ProfileStartController()
        val pausedResult = paused.onStartRequested(
            BeltPhase.PAUSED, sessionActive = false, programmaticStartInProgress = false, StartRequest.Physical
        )
        assertEquals(GateResult.Proceed(StartRequest.Physical), pausedResult)
        assertFalse(paused.isAwaitingProfile)

        val running = ProfileStartController()
        val pace = StartRequest.Pace(8.0)
        val runningResult = running.onStartRequested(
            BeltPhase.RUNNING, sessionActive = true, programmaticStartInProgress = false, pace
        )
        assertEquals(GateResult.Proceed(pace), runningResult)
        assertFalse(running.isAwaitingProfile)
    }

    @Test
    fun activeSessionAndProgrammaticStartSkipThePicker() {
        assertFalse(ProfileStartGate.requiresConfirmation(BeltPhase.IDLE, sessionActive = true, programmaticStartInProgress = false))
        assertFalse(ProfileStartGate.requiresConfirmation(BeltPhase.IDLE, sessionActive = false, programmaticStartInProgress = true))

        val controller = ProfileStartController()
        val workout = StartRequest.Workout(42L)
        val result = controller.onStartRequested(
            BeltPhase.IDLE, sessionActive = true, programmaticStartInProgress = false, workout
        )
        assertEquals(GateResult.Proceed(workout), result)
    }

    @Test
    fun secondStartWhilePickerIsUpDoesNotReplaceTheRequestOrStart() {
        val controller = ProfileStartController()
        assertEquals(
            GateResult.ShowPicker,
            controller.onStartRequested(BeltPhase.IDLE, false, false, StartRequest.Physical)
        )
        assertEquals(
            GateResult.AlreadyShowing,
            controller.onStartRequested(BeltPhase.IDLE, false, false, StartRequest.Pace(6.0))
        )

        val accepted = controller.onProfileConfirmed(
            activeProfileId = "user",
            selectedProfileId = "user",
            selectedProfileName = "Alex",
            pinHash = null,
            enteredPin = null
        )
        assertEquals(
            ConfirmResult.Accepted(
                profileId = "user",
                profileName = "Alex",
                switchesProfile = false,
                unlockedWithPin = false,
                request = StartRequest.Physical
            ),
            accepted
        )
    }

    @Test
    fun cancelClearsTheGateSoTheBeltDoesNotStart() {
        val controller = ProfileStartController()
        controller.onStartRequested(BeltPhase.IDLE, false, false, StartRequest.Pace(5.0))
        controller.onCancel()
        assertFalse(controller.isAwaitingProfile)
        assertEquals(
            ConfirmResult.NotAwaiting,
            controller.onProfileConfirmed("user", "user", "Alex", null, null)
        )

        assertEquals(
            GateResult.ShowPicker,
            controller.onStartRequested(BeltPhase.IDLE, false, false, StartRequest.Physical)
        )
    }

    @Test
    fun unlockedProfileStartsImmediatelyOnTheSameProfile() {
        val controller = awaiting(StartRequest.Workout(7L))
        val accepted = controller.onProfileConfirmed("user", "user", "Alex", pinHash = null, enteredPin = "9999")
        assertEquals(
            ConfirmResult.Accepted("user", "Alex", switchesProfile = false, unlockedWithPin = false, request = StartRequest.Workout(7L)),
            accepted
        )
        assertFalse(controller.isAwaitingProfile)
    }

    @Test
    fun unlockedOtherProfileKeepsPaceAndDropsWorkout() {
        val pace = awaiting(StartRequest.Pace(9.5))
        val paceAccepted = pace.onProfileConfirmed("user", "guest", "Guest", null, null) as ConfirmResult.Accepted
        assertTrue(paceAccepted.switchesProfile)
        assertEquals(StartRequest.Pace(9.5), paceAccepted.request)

        val workout = awaiting(StartRequest.Workout(3L))
        val workoutAccepted = workout.onProfileConfirmed("user", "guest", "Guest", null, null) as ConfirmResult.Accepted
        assertTrue(workoutAccepted.switchesProfile)
        assertNull(workoutAccepted.request)
        assertFalse(workout.isAwaitingProfile)
    }

    @Test
    fun pinFormatAndHashMatchTheSettingsPin() {
        assertEquals(PinStatus.OK, ProfilePinCheck.check(null, null))
        assertEquals(PinStatus.OK, ProfilePinCheck.check("", "1234"))
        assertEquals(PinStatus.NEED_PIN, ProfilePinCheck.check(ProfileManager.hashPin("1234"), null))
        assertEquals(PinStatus.INVALID, ProfilePinCheck.check(ProfileManager.hashPin("1234"), "12"))
        assertEquals(PinStatus.INVALID, ProfilePinCheck.check(ProfileManager.hashPin("1234"), "12ab"))
        assertEquals(PinStatus.INVALID, ProfilePinCheck.check(ProfileManager.hashPin("1234"), "123456789"))
        assertEquals(PinStatus.WRONG, ProfilePinCheck.check(ProfileManager.hashPin("1234"), "9999"))
        assertEquals(PinStatus.OK, ProfilePinCheck.check(ProfileManager.hashPin("1234"), "1234"))

        // SHA-256 of the UTF-8 digits. Changing the algorithm would lock out existing profiles.
        assertEquals(
            "03ac674216f3e15c761ee1a5e255f067953623c8b388b4459e13f978d7c846f4",
            ProfileManager.hashPin("1234")
        )
        assertTrue(ProfileManager.isValidPinFormat("1234"))
        assertTrue(ProfileManager.isValidPinFormat("12345678"))
        assertFalse(ProfileManager.isValidPinFormat("123"))
    }

    @Test
    fun wrongPinDoesNotAuthorizeAndCorrectPinDoes() {
        val hash = ProfileManager.hashPin("4321")
        val controller = awaiting(StartRequest.Physical)
        assertEquals(
            ConfirmResult.NeedPin,
            controller.onProfileConfirmed("user", "other", "Sam", hash, null)
        )
        assertTrue(controller.isAwaitingProfile)

        assertEquals(
            ConfirmResult.WrongPin,
            controller.onProfileConfirmed("user", "other", "Sam", hash, "0000")
        )
        assertTrue("wrong PIN must leave the gate closed", controller.isAwaitingProfile)

        assertEquals(
            ConfirmResult.InvalidPin,
            controller.onProfileConfirmed("user", "other", "Sam", hash, "nope")
        )
        assertTrue(controller.isAwaitingProfile)

        val accepted = controller.onProfileConfirmed("user", "other", "Sam", hash, "4321") as ConfirmResult.Accepted
        assertEquals("other", accepted.profileId)
        assertTrue(accepted.switchesProfile)
        assertTrue(accepted.unlockedWithPin)
        assertEquals(StartRequest.Physical, accepted.request)
        assertFalse(controller.isAwaitingProfile)
    }

    @Test
    fun sameProfileWithCorrectPinKeepsTheWorkout() {
        val hash = ProfileManager.hashPin("5555")
        val controller = awaiting(StartRequest.Workout(11L))
        val accepted = controller.onProfileConfirmed("user", "user", "Alex", hash, "5555") as ConfirmResult.Accepted
        assertFalse(accepted.switchesProfile)
        assertEquals(StartRequest.Workout(11L), accepted.request)
    }

    @Test
    fun cancelAfterPinPromptStillDoesNotStart() {
        val hash = ProfileManager.hashPin("2468")
        val controller = awaiting(StartRequest.Pace(4.0))
        assertEquals(ConfirmResult.NeedPin, controller.onProfileConfirmed("user", "user", "Alex", hash, null))
        controller.onCancel()
        assertFalse(controller.isAwaitingProfile)
        assertEquals(ConfirmResult.NotAwaiting, controller.onProfileConfirmed("user", "user", "Alex", hash, "2468"))
    }

    private fun awaiting(request: StartRequest): ProfileStartController {
        val controller = ProfileStartController()
        assertEquals(GateResult.ShowPicker, controller.onStartRequested(BeltPhase.IDLE, false, false, request))
        return controller
    }
}
