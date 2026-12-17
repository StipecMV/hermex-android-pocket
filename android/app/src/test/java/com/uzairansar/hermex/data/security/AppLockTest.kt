package com.uzairansar.hermex.data.security

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The app lock's rules (iOS `AppLockTests`, `Auth/AppLock.swift`, #885), driven through the app
 * lifecycle inputs `AppVisibilityTracker` forwards, with a fake authenticator and a hand-moved
 * clock. The system prompt and the app switcher snapshot need a device.
 */
class AppLockTest {
    private val authenticator = FakeAppLockAuthenticator()
    private val clock = ManualClock()

    @Test
    fun coldLaunchLocksOnlyWhenTheLockIsOn() = runTest {
        val on = newLock(enabled = true)
        assertTrue(on.isLocked)

        val off = newLock(enabled = false)
        assertFalse(off.isLocked)
        assertNull("With the lock off nothing prompts", off.sceneDidBecomeActive())
        off.sceneWillResignActive()
        off.sceneDidEnterBackground()
        assertFalse("With the lock off nothing covers the app", off.showsLockWindow)
        assertEquals(emptyList<String>(), authenticator.reasons)
    }

    @Test
    fun persistedFlagLoadsAsynchronouslyAndLocksAColdLaunch() = runTest {
        val lock = newLock(enabled = null)
        assertFalse(lock.state.value.isLoaded)
        assertFalse(lock.showsLockWindow)

        lock.loadEnabled(true)
        assertTrue(lock.state.value.isLoaded)
        assertTrue(lock.isLocked)

        authenticator.answers.add(true)
        lock.sceneDidBecomeActive()?.join()
        assertFalse(lock.isLocked)
    }

    @Test
    fun returningAfterMoreThanAMinuteInTheBackgroundLocksAndPromptsAgain() = runTest {
        val lock = unlockedLock()

        lock.sceneWillResignActive()
        lock.sceneDidEnterBackground()
        clock.advance(by = 59_000L)
        assertNull(lock.sceneDidBecomeActive())
        assertFalse(lock.isLocked)

        lock.sceneWillResignActive()
        lock.sceneDidEnterBackground()
        clock.advance(by = 61_000L)
        // The answer queue is empty now, so the prompt is cancelled and the lock stays up.
        lock.sceneDidBecomeActive()?.join()
        assertTrue(lock.isLocked)
        assertEquals("A new lock prompts once by itself", 2, authenticator.reasons.size)
    }

    @Test
    fun inactiveThenActiveNeverLocks() = runTest {
        val lock = unlockedLock()

        // Control Center, Notification Center or a system sheet, however long it stays up.
        lock.sceneWillResignActive()
        clock.advance(by = 600_000L)
        lock.sceneDidBecomeActive()

        assertFalse(lock.isLocked)
    }

    @Test
    fun theCoverShowsExactlyWhileTheSceneIsNotActive() = runTest {
        val lock = unlockedLock()
        assertFalse(lock.showsLockWindow)

        lock.sceneWillResignActive()
        assertTrue(lock.isCovered)
        assertTrue(lock.showsLockWindow)
        lock.sceneDidEnterBackground()
        assertTrue(lock.showsLockWindow)
        lock.sceneDidBecomeActive()
        assertFalse(lock.isCovered)
        assertFalse(lock.showsLockWindow)

        // Locked too: the lock window shows the icon alone, not the Unlock button.
        lock.sceneWillResignActive()
        lock.sceneDidEnterBackground()
        clock.advance(by = 61_000L)
        lock.sceneDidBecomeActive()?.join()
        assertTrue("The automatic prompt was cancelled", lock.isLocked)
        assertFalse(lock.isCovered)
        lock.sceneWillResignActive()
        assertTrue(lock.isCovered)
    }

    @Test
    fun itsOwnPromptNeverShowsTheCover() = runTest {
        val lock = newLock(enabled = true)
        // The biometric sheet makes the scene inactive; success arrives before it is active again.
        authenticator.duringPrompt = { lock.sceneWillResignActive() }
        authenticator.answers.add(true)
        lock.sceneDidBecomeActive()?.join()

        assertFalse(lock.isLocked)
        assertFalse("Unlocking doesn't swap the lock for the blank cover", lock.showsLockWindow)

        lock.sceneDidBecomeActive()
        lock.sceneWillResignActive()
        assertTrue("Once active again, going inactive covers as usual", lock.showsLockWindow)
    }

    @Test
    fun authenticationUnlocksAndTheAutomaticPromptRunsOncePerLock() = runTest {
        val lock = newLock(enabled = true)

        authenticator.answers.add(false)
        lock.sceneDidBecomeActive()?.join()
        assertTrue("A cancel or failure keeps the lock up", lock.isLocked)

        // The biometric sheet's own inactive/active pair isn't a return from the background.
        lock.sceneWillResignActive()
        assertNull("No prompt loop after a cancel", lock.sceneDidBecomeActive())
        assertEquals(1, authenticator.reasons.size)

        authenticator.answers.add(true)
        lock.unlock()
        assertFalse(lock.isLocked)
        assertEquals(listOf("Unlock Hermex", "Unlock Hermex"), authenticator.reasons)
    }

    @Test
    fun turningTheLockOnOrOffNeedsAuthenticationAndPersists() = runTest {
        val persisted = mutableListOf<Boolean>()
        val lock = newLock(enabled = false, persist = { persisted += it })
        lock.sceneDidBecomeActive()

        authenticator.answers.add(false)
        lock.setEnabled(true)
        assertFalse("A failed prompt leaves the toggle as it was", lock.isEnabled)
        assertEquals(emptyList<Boolean>(), persisted)

        authenticator.answers.add(true)
        lock.setEnabled(true)
        assertTrue(lock.isEnabled)
        assertEquals(listOf(true), persisted)
        assertFalse("Turning it on doesn't lock the user out now", lock.isLocked)

        authenticator.answers.add(false)
        lock.setEnabled(false)
        assertTrue(lock.isEnabled)

        authenticator.answers.add(true)
        lock.setEnabled(false)
        assertFalse(lock.isEnabled)
        assertEquals(listOf(true, false), persisted)
        assertEquals(
            listOf(
                "Turn on the app lock",
                "Turn on the app lock",
                "Turn off the app lock",
                "Turn off the app lock",
            ),
            authenticator.reasons,
        )
    }

    @Test
    fun withoutAScreenLockTheLockCanOnlyBeTurnedOff() = runTest {
        authenticator.capabilityValue = AppLockCapability(AppLockMethod.Passcode, hasPasscode = false)
        val off = newLock(enabled = false)
        off.setEnabled(true)
        assertFalse(off.isEnabled)
        assertFalse(off.capability.hasPasscode)

        // Nothing can authenticate once the screen lock is gone, and the owner removed it.
        val on = newLock(enabled = true)
        on.setEnabled(false)
        assertFalse(on.isEnabled)
        assertEquals(emptyList<String>(), authenticator.reasons)
    }

    @Test
    fun aScreenLockRemovedWhileOnShowsTheNoteAndContinueTurnsTheLockOff() = runTest {
        val persisted = mutableListOf<Boolean>()
        val lock = newLock(enabled = true, persist = { persisted += it })
        authenticator.capabilityValue = AppLockCapability(AppLockMethod.Passcode, hasPasscode = false)

        assertNull(lock.sceneDidBecomeActive())
        assertTrue(lock.isPasscodeMissing)
        assertTrue("It never opens silently", lock.showsLockWindow)

        lock.continueWithoutPasscode()
        assertFalse(lock.showsLockWindow)
        assertFalse(lock.isEnabled)
        assertEquals(listOf(false), persisted)
        assertEquals(emptyList<String>(), authenticator.reasons)
    }

    @Test
    fun capabilityMethodNamesBiometricsWhenEnrolled() = runTest {
        authenticator.capabilityValue = AppLockCapability(AppLockMethod.Biometric, hasPasscode = true)
        val lock = newLock(enabled = true)
        assertEquals(AppLockMethod.Biometric, lock.capability.method)
        assertNotNull(lock.state.value.capability)
    }

    // MARK: - Helpers

    private fun TestScope.newLock(
        enabled: Boolean?,
        persist: (Boolean) -> Unit = {},
    ): AppLock = AppLock(
        authenticator = authenticator,
        scope = backgroundScope,
        persistEnabled = persist,
        nowMillis = { clock.now },
        initialEnabled = enabled,
    )

    private suspend fun TestScope.unlockedLock(): AppLock {
        val lock = newLock(enabled = true)
        authenticator.answers.add(true)
        val prompt = lock.sceneDidBecomeActive()
        assertNotNull(prompt)
        prompt?.join()
        assertFalse(lock.isLocked)
        return lock
    }
}

private class FakeAppLockAuthenticator : AppLockAuthenticator {
    var capabilityValue = AppLockCapability(AppLockMethod.Biometric, hasPasscode = true)
    /** Answers for the next prompts, in order; an empty queue fails like a cancel. */
    val answers = ArrayDeque<Boolean>()
    /** Runs while a prompt is up, as the system sheet would. */
    var duringPrompt: (() -> Unit)? = null
    val reasons = mutableListOf<String>()

    override fun capability(): AppLockCapability = capabilityValue

    override suspend fun authenticate(reason: String): Boolean {
        reasons += reason
        duringPrompt?.invoke()
        return answers.removeFirstOrNull() ?: false
    }
}

private class ManualClock(var now: Long = 0L) {
    fun advance(by: Long) {
        now += by
    }
}
