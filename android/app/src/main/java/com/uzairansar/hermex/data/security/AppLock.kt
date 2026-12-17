package com.uzairansar.hermex.data.security

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the device can unlock Hermex with right now (iOS `AppLockCapability`). */
enum class AppLockMethod {
    /** The device has an enrolled biometric authenticator. */
    Biometric,

    /** The device falls back to its screen lock credential (PIN, pattern or password). */
    Passcode,
}

/** What the Settings label and the Unlock action name (iOS `AppLockCapability`). */
data class AppLockCapability(
    val method: AppLockMethod,
    /** Android can't authenticate at all without a device screen lock. */
    val hasPasscode: Boolean,
)

/**
 * The system biometric prompt or device credential. `AppLock` asks through this so unit tests can
 * fake it; Android's implementation is `AndroidAppLockAuthenticator` over `androidx.biometric`.
 */
interface AppLockAuthenticator {
    fun capability(): AppLockCapability

    /** Prompts once; true only when the device owner authenticated. */
    suspend fun authenticate(reason: String): Boolean
}

/** Everything the lock's UI reads (stores the derived cover flags too, as iOS observes them). */
data class AppLockState(
    val isLoaded: Boolean = false,
    val isEnabled: Boolean = false,
    val isLocked: Boolean = false,
    /** The lock is on but the device has no screen lock, so nothing can unlock it. */
    val isPasscodeMissing: Boolean = false,
    val isAuthenticating: Boolean = false,
    val capability: AppLockCapability = AppLockCapability(AppLockMethod.Passcode, hasPasscode = true),
    /** The scene isn't active and the lock is on. */
    val isCovered: Boolean = false,
    val showsLockWindow: Boolean = false,
)

/**
 * The optional app lock (iOS `AppLock`, `Auth/AppLock.swift`, #885): one Settings toggle, off by
 * default, app-wide rather than per server, stored under the iOS key `appLockEnabled`.
 *
 * - With the lock on, a cold launch is locked, and so is becoming active more than
 *   [RELOCK_DELAY_MILLIS] after entering the background. Inactive and back (system dialogs, the
 *   biometric prompt) never locks.
 * - While on, the app is covered whenever it isn't active, so the app switcher snapshot shows the
 *   app icon instead of a chat. The lock's own biometric sheet doesn't cover.
 * - When locked, it prompts once by itself as the app becomes active; after a cancel or failure
 *   only the Unlock button tries again.
 * - Turning the lock on or off needs a successful authentication. It can't be turned on without a
 *   device screen lock. If the screen lock is removed while it's on, the lock says so and Continue
 *   turns it off: it never opens silently.
 * - It is a cover, not a gate: the app stays mounted behind it, so streams and reconnects keep
 *   running, and deep links, intents, notification taps and share handoffs land behind it.
 */
class AppLock(
    private val authenticator: AppLockAuthenticator,
    private val scope: CoroutineScope,
    private val persistEnabled: (Boolean) -> Unit = {},
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    initialEnabled: Boolean? = null,
) {
    private enum class Phase {
        Active,
        Inactive,
        Background,
    }

    private var loaded = false
    private var enabled = false
    private var locked = false
    private var passcodeMissing = false
    private var authenticating = false
    private var capabilityValue = AppLockCapability(AppLockMethod.Passcode, hasPasscode = true)
    private var phase = Phase.Inactive
    private var backgroundedAtMillis: Long? = null
    private var didPromptForThisLock = false
    /** A prompt of ours may be holding the app inactive: set when one starts, cleared once the
     * app is active with no prompt running, or in the background. */
    private var promptHoldsScene = false

    private val _state = MutableStateFlow(AppLockState())
    val state: StateFlow<AppLockState> = _state.asStateFlow()

    val isEnabled: Boolean get() = _state.value.isEnabled
    val isLocked: Boolean get() = _state.value.isLocked
    val isPasscodeMissing: Boolean get() = _state.value.isPasscodeMissing
    val isAuthenticating: Boolean get() = _state.value.isAuthenticating
    val capability: AppLockCapability get() = _state.value.capability
    val isCovered: Boolean get() = _state.value.isCovered
    val showsLockWindow: Boolean get() = _state.value.showsLockWindow

    init {
        if (initialEnabled != null) {
            loaded = true
            enabled = initialEnabled
            locked = initialEnabled
            // With the lock off, Settings asks when it appears; don't touch biometrics at launch.
            capabilityValue = if (initialEnabled) {
                authenticator.capability()
            } else {
                AppLockCapability(AppLockMethod.Passcode, hasPasscode = true)
            }
            publish()
        }
    }

    /** Applies the persisted flag read asynchronously at launch (production DataStore load). */
    fun loadEnabled(value: Boolean) {
        if (loaded) return
        loaded = true
        enabled = value
        locked = value
        capabilityValue = if (value) {
            authenticator.capability()
        } else {
            AppLockCapability(AppLockMethod.Passcode, hasPasscode = true)
        }
        publish()
        if (value && phase == Phase.Active) {
            promptIfNeeded()
        }
    }

    fun sceneWillResignActive() {
        phase = Phase.Inactive
        publish()
    }

    fun sceneDidEnterBackground() {
        phase = Phase.Background
        promptHoldsScene = false
        backgroundedAtMillis = nowMillis()
        publish()
    }

    /**
     * Locks if the app was in the background too long, then prompts if this lock hasn't yet.
     * Returns that prompt so tests can wait for it.
     */
    fun sceneDidBecomeActive(): Job? {
        phase = Phase.Active
        if (!authenticating) promptHoldsScene = false
        val backgroundedAt = backgroundedAtMillis
        if (backgroundedAt != null && enabled && nowMillis() - backgroundedAt > RELOCK_DELAY_MILLIS) {
            locked = true
            didPromptForThisLock = false
        }
        backgroundedAtMillis = null
        publish()
        if (!loaded) return null
        return promptIfNeeded()
    }

    private fun promptIfNeeded(): Job? {
        if (!locked || authenticating) return null
        refreshCapability()
        // Checked on every return, so a screen lock set again brings the lock back.
        passcodeMissing = !capabilityValue.hasPasscode
        publish()
        if (passcodeMissing || didPromptForThisLock) return null
        didPromptForThisLock = true
        return scope.launch { unlock() }
    }

    /** The Unlock button, and the automatic prompt. */
    suspend fun unlock() {
        if (!locked || passcodeMissing || authenticating) return
        didPromptForThisLock = true
        if (authenticate("Unlock Hermex")) {
            locked = false
            publish()
        } else {
            refreshCapability()
            if (!capabilityValue.hasPasscode) {
                passcodeMissing = true
                publish()
            }
        }
    }

    /** Continue on the "can't lock" note: the screen lock is gone, so the lock turns off. */
    fun continueWithoutPasscode() {
        if (!passcodeMissing) return
        store(false)
    }

    /** The Settings toggle. Authenticates first, and leaves the lock as it was on failure. */
    suspend fun setEnabled(value: Boolean) {
        if (value == enabled || authenticating) return
        refreshCapability()
        if (!capabilityValue.hasPasscode) {
            // Nothing can authenticate without a screen lock, and only the owner can remove one.
            if (!value) store(false)
            return
        }
        val reason = if (value) "Turn on the app lock" else "Turn off the app lock"
        if (authenticate(reason)) {
            store(value)
        }
    }

    fun refreshCapability() {
        val current = authenticator.capability()
        if (current != capabilityValue) {
            capabilityValue = current
            publish()
        }
    }

    private suspend fun authenticate(reason: String): Boolean {
        authenticating = true
        promptHoldsScene = true
        publish()
        val succeeded = authenticator.authenticate(reason)
        authenticating = false
        if (phase == Phase.Active) promptHoldsScene = false
        publish()
        return succeeded
    }

    private fun store(value: Boolean) {
        persistEnabled(value)
        enabled = value
        if (!value) {
            locked = false
            passcodeMissing = false
        }
        publish()
    }

    private fun computeCovered(): Boolean {
        if (!enabled) return false
        return when (phase) {
            Phase.Active -> false
            Phase.Inactive -> !promptHoldsScene
            Phase.Background -> true
        }
    }

    private fun publish() {
        val covered = computeCovered()
        _state.value = AppLockState(
            isLoaded = loaded,
            isEnabled = enabled,
            isLocked = locked,
            isPasscodeMissing = passcodeMissing,
            isAuthenticating = authenticating,
            capability = capabilityValue,
            isCovered = covered,
            showsLockWindow = locked || covered,
        )
    }

    companion object {
        /** Background time after which becoming active locks again. */
        const val RELOCK_DELAY_MILLIS: Long = 60_000L
    }
}
