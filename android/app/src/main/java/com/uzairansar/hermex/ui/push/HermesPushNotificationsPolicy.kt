package com.uzairansar.hermex.ui.push

import com.uzairansar.hermex.push.PushDisableStep
import com.uzairansar.hermex.push.PushHostStep
import com.uzairansar.hermex.push.PushPairing
import com.uzairansar.hermex.push.PushPairingFailure
import com.uzairansar.hermex.push.PushPairingMachine
import com.uzairansar.hermex.push.PushPairingStage
import com.uzairansar.hermex.push.PushPreferences
import com.uzairansar.hermex.push.PushPairingState
import com.uzairansar.hermex.push.PushRelayTestOutcome
import com.uzairansar.hermex.push.PushRouteMissing
import java.net.URI

/**
 * Everything the connection screen may show and do about push, decided without Android.
 *
 * iOS 2.2.0 (`Features/Bots/HermexPushSectionView.swift`, `HermexPushProvisioner.swift`,
 * commit `f4b4f147`) puts the whole setup behind one confirmed button and explains every
 * failed or unsupported state beside the step that produced it. The Android screen keeps
 * that shape but never re-derives the setup's order: the order is [PushPairingMachine]'s,
 * and this router only decides what a state looks like and which event a tap produces.
 *
 * Two rules make the Compose view branchless:
 *  - [snapshot] always answers with copy — a status, one plain-words sentence, an optional
 *    action and the progress steps — for every state, including the ones nobody can act on;
 *  - [decide] turns `(state, user action, settings)` into exactly one [HermesPushEffect], so
 *    a composable only has to forward the effect.
 *
 * No key material is part of either answer: the paired branch reads the relay host only, so
 * the pairing (and its `install_key` / `preview_key`) never leaves `push/`'s document
 * (ADR-15).
 */
object HermesPushNotificationsPolicy {
    /** A tap the user can make in the section. */
    enum class Action {
        TurnOn, ConfirmTurnOn, TurnOff, ConfirmTurnOff, SendTestNotification, TryAgain, Dismiss,
        RetryPreferences,
    }

    /** The four device choices a paired server exposes (iOS `PushPreferences` key paths). */
    enum class Preference { Replies, Subagents, Previews, PresenceSuppression }

    /** One toggle row: the switch shows [checked], which is inverted where iOS inverts it. */
    data class PreferenceToggle(
        val preference: Preference,
        val titleKey: String,
        val checked: Boolean,
    )

    /**
     * The paired row's preference surface (iOS `HermexPushSettingsPage.swift:83-100`): either
     * the four switches with their caption, or — while the journal still owes the relay a
     * confirmation — the "Not synced with the relay yet." line and "Try again." instead.
     */
    sealed interface Preferences {
        data class Editable(
            val toggles: List<PreferenceToggle>,
            val footnoteKey: String,
        ) : Preferences

        data class PendingSync(val messageKey: String, val retry: Button) : Preferences
    }

    /** The red row a refused preference write shows (iOS `Couldn’t save preferences`). */
    data class PreferencesFailure(val titleKey: String, val messageKey: String)

    /** What a failed, unconfirmed or superseded preference write reports. */
    val PREFERENCES_FAILURE = PreferencesFailure(
        titleKey = PREFERENCES_FAILED_TITLE,
        messageKey = PREFERENCES_FAILED_MESSAGE,
    )

    /** What the host is believed to be able to do, before an enable run finds out for sure. */
    enum class HostStatus { Unchecked, Ready, PluginOff, PluginNotLoaded, RelayAddressMissing, Unreachable }

    /** The platform facts the router needs; permission and sign-in are read, never cached. */
    data class Settings(
        val signedIn: Boolean,
        val notificationsPermissionGranted: Boolean,
        /**
         * False when this build cannot mint a device token yet. iOS still completes pairing
         * with a nil APNs token (the entitlement landed later, #558); Android's machine only
         * pairs after the relay accepted a token, so without one the screen explains itself
         * instead of pretending a run could finish.
         */
        val deviceRegistrationAvailable: Boolean,
        /**
         * Whether a paired phone can be turned off. A revocation reuses the token the stored
         * pairing already carries, so it does not need this build to mint a new one — the
         * two facts only coincide while no registrar is wired at all.
         */
        val teardownAvailable: Boolean = deviceRegistrationAvailable,
        /**
         * Whether another configured server reaches the same host's pairing, so turning this
         * one off must leave the plugin on for it (iOS #1178). The confirmation says so.
         */
        val sharesHostPairing: Boolean = false,
        val host: HostStatus = HostStatus.Unchecked,
    )

    enum class Tone { Neutral, On, Warning, Error }

    enum class StepState { Done, Running, Waiting, Failed }

    /** One localized line; [arguments] are filled into `%lld`/`%@` by the view. */
    data class Copy(val key: String, val arguments: List<Any> = emptyList()) {
        init {
            require(key.isNotBlank()) { "Push copy must be a catalogue key, not a blank string." }
        }
    }

    data class Step(val titleKey: String, val state: StepState)

    data class Button(
        val labelKey: String,
        val enabled: Boolean,
        val destructive: Boolean,
        val action: Action,
    )

    data class Dialog(
        val titleKey: String,
        val messageKey: String,
        val confirmKey: String,
        val destructive: Boolean,
        val confirmAction: Action,
    )

    data class Snapshot(
        val statusKey: String,
        val tone: Tone,
        val detail: Copy,
        /** The relay's host only (never a URL with credentials); null unless paired. */
        val relayHost: String?,
        val action: Button?,
        val steps: List<Step>,
        /** Settings' end-to-end check; present only while a usable pairing exists (iOS #874). */
        val testAction: Button? = null,
        /** The last test's state, held by the controller, never by the pairing machine. */
        val testStatus: TestStatus? = null,
        val dialog: Dialog? = null,
        /** The preference surface while paired (iOS `HermexPushSettingsPage` 92-95). */
        val preferences: Preferences? = null,
        /** "Saving…" while a preference write is in flight; held by the controller. */
        val preferencesSaving: Boolean = false,
        /** A refused preference write, held by the controller; null otherwise. */
        val preferencesFailure: PreferencesFailure? = null,
    )

    /**
     * One test notification's life, mirroring iOS `HermexPushProvisioner.Phase.sendingTest` /
     * `.tested` / `.failed`. It is deliberately outside [PushPairingState]: a test never
     * changes the pairing, so it must not move the machine.
     */
    sealed interface TestStatus {
        data object Sending : TestStatus

        /** Any 200: Apple accepted every banner, or the relay already sent this event. */
        data object Delivered : TestStatus

        /** What refused it, in the red row under the button (iOS `Failure`). */
        data class Failed(val titleKey: String, val message: Copy) : TestStatus
    }

    sealed interface Effect {
        data object None : Effect

        /** The OS dialog has to run before the host is touched. */
        data object RequestNotificationPermission : Effect

        data object ShowEnableDialog : Effect
        data object ShowDisableDialog : Effect
        data object BeginEnable : Effect
        data object BeginDisable : Effect

        /** Settings' one-request test through the relay's own `/notify` route (iOS #874). */
        data object SendTestNotification : Effect

        /**
         * Re-send the stored preferences to confirm a journaled write (iOS "Try again." at
         * `HermexPushSettingsPage.swift:87` → `updatePreferences(pairing.effectivePreferences)`).
         */
        data object RetryPreferences : Effect

        /** Re-enter the failed stage through [PushPairingMachine]. */
        data object Retry : Effect

        /** Drop this screen's in-memory attempt; nothing was stored. */
        data object Dismiss : Effect
    }

    data class Decision(val snapshot: Snapshot, val effect: Effect)

    /** Status copy. */
    private const val STATUS_ON = "On"
    private const val STATUS_OFF = "Off"
    private const val STATUS_ATTENTION = "Needs attention"
    private const val STATUS_SETTING_UP = "Setting up…"
    private const val STATUS_TURNING_OFF = "Turning off…"

    /** Action copy. */
    private const val ACTION_TURN_ON = "Turn on notifications…"
    private const val ACTION_TURN_OFF = "Turn off notifications…"
    private const val ACTION_TRY_AGAIN = "Try again"
    private const val ACTION_SEND_TEST = "Send Test Notification"

    /** The red row a refused test opens (iOS `Failure(title:)`). */
    private const val TEST_FAILED_TITLE = "Test notification failed"

    /** The paired row's preference copy (iOS `HermexPushSettingsPage` 83-100). */
    private const val PREFERENCES_PENDING = "Not synced with the relay yet."
    private const val PREFERENCES_RETRY = "Try again."
    private const val PREFERENCES_FOOTNOTE = "Previews include message text."
    private const val PREFERENCES_FAILED_TITLE = "Couldn’t save preferences"
    private const val PREFERENCES_FAILED_MESSAGE = "Try again."

    /** "Saving…" while a preference write is in flight (iOS `HermexPushSettingsPage` 99-101). */
    const val SAVING_KEY = "Saving…"

    /** The four toggle titles, in iOS order, with the key paths they map to. */
    private const val PREFERENCES_REPLIES = "Reply Notifications"
    private const val PREFERENCES_SUBAGENTS = "Subagent Notifications"
    private const val PREFERENCES_PREVIEWS = "Show Previews"
    private const val PREFERENCES_PRESENCE = "Quiet the Open Chat"

    /** Enable steps, in the order the host needs them (iOS `HermexPushProvisioner.Step`). */
    private val ENABLE_STEPS = listOf(
        "Set the relay address",
        "Install the plugin",
        "Restart the gateway",
        "Pair this phone",
        "Register for notifications",
    )

    /**
     * Disable steps, named where they can fail. The host's plugin goes first (iOS `disable`):
     * a failure there changes nothing the user has to unpick, and the phone is still paired.
     */
    private val DISABLE_STEPS = listOf(
        "Disable the plugin",
        "Remove this phone from the relay",
    )

    val ENABLE_DIALOG = Dialog(
        titleKey = "Set this Hermes host up for push?",
        messageKey = "If this host is not set up yet, Hermex installs the hermex-push plugin on it " +
            "and restarts its gateway, interrupting work running there. A host that is already " +
            "set up is only paired. Nothing happens until you tap this.",
        confirmKey = "Set up push",
        destructive = false,
        confirmAction = Action.ConfirmTurnOn,
    )

    val DISABLE_DIALOG = Dialog(
        titleKey = "Turn off notifications for this server?",
        messageKey = "This phone is removed from the relay, the plugin is disabled on your Hermes " +
            "host, and the keys stored on this phone are deleted.",
        confirmKey = "Turn off notifications",
        destructive = true,
        confirmAction = Action.ConfirmTurnOff,
    )

    /**
     * The same confirmation when another connection to this server shares the pairing: the
     * plugin has to stay on for it, so the copy above would promise something the run does
     * not do (iOS #1178).
     */
    val DISABLE_SHARED_DIALOG = DISABLE_DIALOG.copy(
        messageKey = "This phone is removed from the relay and its keys are deleted. The " +
            "hermex-push plugin stays on, because another connection to this server uses the " +
            "same pairing.",
    )

    /** The one answer the view renders; it never branches on the pairing state itself. */
    fun snapshot(state: PushPairingState, settings: Settings): Snapshot = when (state) {
        PushPairingState.Unpaired -> Snapshot(
            statusKey = STATUS_OFF,
            tone = Tone.Neutral,
            detail = idleDetail(settings),
            relayHost = null,
            action = Button(
                labelKey = ACTION_TURN_ON,
                enabled = canEnable(settings),
                destructive = false,
                action = Action.TurnOn,
            ),
            steps = emptyList(),
        )

        PushPairingState.CheckingPermission -> working(
            detail = Copy("Waiting for notification permission."),
            steps = emptyList(),
        )

        // iOS starts its progress list at "Set the relay address" before the host answers,
        // because that is the step this read decides the run needs.
        PushPairingState.ReadingHostState -> working(
            detail = Copy("Checking what this Hermes host still needs."),
            steps = enableSteps(runningIndex = 0),
        )

        is PushPairingState.PreparingHost -> working(
            detail = Copy(
                when (state.step) {
                    PushHostStep.RelayAddress -> "Setting this host’s relay address."
                    PushHostStep.Install -> "Installing the hermex-push plugin on this host."
                    PushHostStep.Enable -> "Enabling the hermex-push plugin on this host."
                    PushHostStep.Restart -> "Restarting this host’s gateway."
                },
            ),
            steps = enableSteps(
                runningIndex = state.step.enableStepIndex,
                doneCount = state.step.enableStepIndex,
            ),
        )

        PushPairingState.ReadingHostKeys -> working(
            detail = Copy("Reading this host’s notification keys."),
            steps = enableSteps(runningIndex = 3, doneCount = 3),
        )

        is PushPairingState.AwaitingDeviceToken -> working(
            detail = Copy("Pairing this phone with its relay."),
            steps = enableSteps(doneCount = 4),
        )

        is PushPairingState.Registering -> working(
            detail = Copy("Registering this phone for notifications."),
            steps = enableSteps(runningIndex = 4, doneCount = 4),
        )

        is PushPairingState.Paired -> Snapshot(
            statusKey = STATUS_ON,
            tone = Tone.On,
            detail = Copy(
                "This phone is paired with this server’s Hermes host. Its keys stay on this " +
                    "phone, for this server alone.",
            ),
            relayHost = relayHost(state.pairing.relayUrl),
            action = Button(
                labelKey = ACTION_TURN_OFF,
                enabled = settings.teardownAvailable,
                destructive = true,
                action = Action.TurnOff,
            ),
            steps = emptyList(),
            // iOS `canSendTest` needs a usable pairing; the controller adds "sending"/"sent"
            // and the refusal copy, which never change the pairing itself.
            testAction = if (state.pairing.isUsable) {
                Button(
                    labelKey = ACTION_SEND_TEST,
                    enabled = true,
                    destructive = false,
                    action = Action.SendTestNotification,
                )
            } else {
                null
            },
            preferences = pairedPreferences(state.pairing),
        )

        is PushPairingState.Disabling -> Snapshot(
            statusKey = STATUS_TURNING_OFF,
            tone = Tone.Warning,
            detail = Copy(
                when (state.step) {
                    PushDisableStep.Plugin -> "Turning the hermex-push plugin off on this host."
                    PushDisableStep.Relay -> "Removing this phone from the relay."
                },
            ),
            relayHost = relayHost(state.pairing.relayUrl),
            action = null,
            steps = disableSteps(
                runningIndex = state.step.disableStepIndex,
                doneCount = state.step.disableStepIndex,
            ),
        )

        is PushPairingState.Failed -> failedSnapshot(state, settings)
    }

    /**
     * One action in, at most one effect out. Events that cannot happen in a state produce
     * [Effect.None] rather than an exception, so a stale tap after the screen changed cannot
     * restart a run or tear down a live pairing.
     */
    fun decide(state: PushPairingState, action: Action, settings: Settings): Decision {
        val snapshot = snapshot(state, settings)
        val effect = when (action) {
            Action.TurnOn ->
                if (state is PushPairingState.Unpaired && snapshot.action?.enabled == true) {
                    Effect.ShowEnableDialog
                } else {
                    Effect.None
                }

            Action.ConfirmTurnOn -> when {
                state !is PushPairingState.Unpaired -> Effect.None
                !settings.notificationsPermissionGranted -> Effect.RequestNotificationPermission
                snapshot.action?.enabled == true -> Effect.BeginEnable
                else -> Effect.None
            }

            Action.TurnOff ->
                if (isStillPaired(state) && snapshot.action?.enabled == true) {
                    Effect.ShowDisableDialog
                } else {
                    Effect.None
                }

            Action.ConfirmTurnOff ->
                if (isStillPaired(state) && snapshot.action?.enabled == true) {
                    Effect.BeginDisable
                } else {
                    Effect.None
                }

            // The test exists only on a paired row with a usable pairing; a stale tap after
            // the pairing went away sends nothing (iOS `sendTestNotification`'s guard).
            Action.SendTestNotification ->
                if (state is PushPairingState.Paired && state.pairing.isUsable) {
                    Effect.SendTestNotification
                } else {
                    Effect.None
                }

            // "Try again." exists only while the journal is pending on a paired server
            // (iOS `HermexPushSettingsPage.swift:87`).
            Action.RetryPreferences ->
                if (state is PushPairingState.Paired && state.pairing.preferencesNeedSync) {
                    Effect.RetryPreferences
                } else {
                    Effect.None
                }

            Action.TryAgain -> when {
                state !is PushPairingState.Failed -> Effect.None
                isStillPaired(state) -> Effect.None
                state.stage == PushPairingStage.Permission &&
                    !settings.notificationsPermissionGranted -> Effect.RequestNotificationPermission
                snapshot.action?.enabled == true -> Effect.Retry
                else -> Effect.None
            }

            Action.Dismiss ->
                if (state is PushPairingState.Failed && !isStillPaired(state)) Effect.Dismiss else Effect.None
        }
        return Decision(snapshot, effect)
    }

    /**
     * The status the row shows for one test outcome (iOS `HermexPushProvisioner.testFailure`).
     * Nil for delivered, which the row renders as the green "Sent" line. Every other answer
     * names what refused it — this phone's connection, Apple/FCM, the relay, or its hosting —
     * and never the Hermes host: the test does not touch it.
     */
    fun testStatus(outcome: PushRelayTestOutcome): TestStatus = when (outcome) {
        PushRelayTestOutcome.Delivered -> TestStatus.Delivered
        PushRelayTestOutcome.Unreachable -> TestStatus.Failed(
            titleKey = TEST_FAILED_TITLE,
            message = Copy("Couldn’t reach the relay. Check this device’s internet connection, then try again."),
        )
        PushRelayTestOutcome.UnusablePairing -> TestStatus.Failed(
            titleKey = TEST_FAILED_TITLE,
            message = Copy(
                "This Hermes host returned pairing keys Hermex cannot use. Update the hermex-push plugin.",
            ),
        )
        is PushRelayTestOutcome.Rejected -> TestStatus.Failed(
            titleKey = TEST_FAILED_TITLE,
            message = rejectedCopy(outcome),
        )
    }

    /** The refusal sentence, keyed by the relay's own `result` word (iOS `testFailure`). */
    private fun rejectedCopy(outcome: PushRelayTestOutcome.Rejected): Copy = when (outcome.result) {
        "apns_rejected" -> Copy(
            "Google refused the test notification. Turn notifications off and on again for this server.",
        )
        "delivery_retry", "temporarily_unavailable", "event_limit" -> Copy(
            "The relay couldn’t deliver the test right now (HTTP %lld). Try again in a few minutes.",
            listOf(outcome.status),
        )
        null -> Copy(
            "The relay’s hosting refused the request (HTTP %lld). The relay may be over its daily limit or switched off.",
            listOf(outcome.status),
        )
        else -> Copy("The relay couldn’t deliver (HTTP %lld).", listOf(outcome.status))
    }

    /**
     * The paired row's preferences, exactly as iOS `HermexPushSettingsPage` draws them: with
     * the journal pending it shows the line and "Try again." instead of the switches
     * (`preferencesNeedSync == true`, lines 83-90); otherwise the four switches with the
     * previews caption (lines 92-95).
     */
    fun pairedPreferences(pairing: PushPairing): Preferences =
        if (pairing.preferencesNeedSync) {
            Preferences.PendingSync(
                messageKey = PREFERENCES_PENDING,
                retry = Button(
                    labelKey = PREFERENCES_RETRY,
                    enabled = true,
                    destructive = false,
                    action = Action.RetryPreferences,
                ),
            )
        } else {
            Preferences.Editable(
                toggles = preferenceToggles(pairing.preferences),
                footnoteKey = PREFERENCES_FOOTNOTE,
            )
        }

    /**
     * The four switches in iOS order. `Subagent Notifications` is inverted: it shows the
     * opposite of `muteSubagents`, because turning the switch on means subagents notify
     * (iOS `preferenceToggle(..., keyPath: \.muteSubagents, inverted: true)`).
     */
    fun preferenceToggles(preferences: PushPreferences): List<PreferenceToggle> = listOf(
        PreferenceToggle(Preference.Replies, PREFERENCES_REPLIES, preferences.replies),
        PreferenceToggle(Preference.Subagents, PREFERENCES_SUBAGENTS, !preferences.muteSubagents),
        PreferenceToggle(Preference.Previews, PREFERENCES_PREVIEWS, preferences.previews),
        PreferenceToggle(Preference.PresenceSuppression, PREFERENCES_PRESENCE, preferences.presenceSuppression),
    )

    /**
     * One switch moved: the value written back to the preference, inverting the subagent
     * switch the same way the row draws it (iOS `preferences[keyPath:] = value != inverted`).
     */
    fun applyPreference(
        preferences: PushPreferences,
        preference: Preference,
        checked: Boolean,
    ): PushPreferences = when (preference) {
        Preference.Replies -> preferences.copy(replies = checked)
        Preference.Subagents -> preferences.copy(muteSubagents = !checked)
        Preference.Previews -> preferences.copy(previews = checked)
        Preference.PresenceSuppression -> preferences.copy(presenceSuppression = checked)
    }

    /**
     * Whether the host still sends for this server. Mirrors
     * [PushPairingMachine.isStillPaired] and adds nothing: a failed teardown leaves a live
     * pairing, so the screen keeps offering the way out.
     */
    fun isStillPaired(state: PushPairingState): Boolean = PushPairingMachine.isStillPaired(state)

    /** An enable run needs a host login and a device token; a plugin problem is fixable in-run. */
    fun canEnable(settings: Settings): Boolean =
        settings.signedIn && settings.deviceRegistrationAvailable

    /**
     * The confirmation the "Turn off" tap shows. Which one is decided by whether another
     * connection shares this pairing, so the copy never promises a plugin write the run will
     * deliberately skip (iOS #1178).
     */
    fun disableDialog(settings: Settings): Dialog =
        if (settings.sharesHostPairing) DISABLE_SHARED_DIALOG else DISABLE_DIALOG

    private fun working(detail: Copy, steps: List<Step>): Snapshot = Snapshot(
        statusKey = STATUS_SETTING_UP,
        tone = Tone.Neutral,
        detail = detail,
        relayHost = null,
        action = null,
        steps = steps,
    )

    private fun failedSnapshot(state: PushPairingState.Failed, settings: Settings): Snapshot {
        if (PushPairingMachine.isStillPaired(state)) {
            // The host write or the relay call came first, so a failure left the pairing live
            // (iOS `disable`); the row keeps offering the way out.
            val failedAt = if (state.stage == PushPairingStage.DisablePlugin) 0 else 1
            return Snapshot(
                statusKey = STATUS_ON,
                tone = Tone.Warning,
                detail = disableFailure(state),
                relayHost = state.candidate?.let { relayHost(it.relayUrl) },
                action = Button(
                    labelKey = ACTION_TURN_OFF,
                    enabled = settings.teardownAvailable,
                    destructive = true,
                    action = Action.TurnOff,
                ),
                steps = disableSteps(failedIndex = failedAt, doneCount = failedAt),
            )
        }
        return Snapshot(
            statusKey = STATUS_ATTENTION,
            tone = Tone.Error,
            detail = failureCopy(state.failure, state.stage),
            relayHost = null,
            action = Button(
                labelKey = ACTION_TRY_AGAIN,
                enabled = canEnable(settings),
                destructive = false,
                action = Action.TryAgain,
            ),
            steps = failureSteps(state),
        )
    }

    /**
     * The sentence under "Off". Order is deliberate: a missing login and a build without a
     * device token both make the rest moot, and a host problem is only worth naming once the
     * phone could actually pair. Every branch is user-facing copy, never silence.
     */
    private fun idleDetail(settings: Settings): Copy = when {
        !settings.signedIn -> Copy("Connect to this Hermes host first.")
        !settings.deviceRegistrationAvailable ->
            Copy("This build of Hermex can’t receive push notifications.")

        !settings.notificationsPermissionGranted -> Copy(
            "Notifications are off for Hermex, so this server’s notifications can’t show on this phone.",
        )

        else -> when (settings.host) {
            HostStatus.PluginOff -> Copy(
                "The hermex-push plugin is not enabled on this Hermes host. Turn it on in " +
                    "Settings → Plugins, then try again.",
            )

            HostStatus.PluginNotLoaded -> Copy(
                "The hermex-push plugin is installed, but this host has not loaded it yet. " +
                    "Restart Hermes, then try again.",
            )

            HostStatus.RelayAddressMissing -> Copy(
                "The hermex-push plugin is loaded but has no relay address. Set " +
                    "HERMEX_PUSH_RELAY_URL on the host, then try again.",
            )

            HostStatus.Unreachable ->
                Copy("Could not reach this Hermes host. Check the connection, then try again.")

            HostStatus.Unchecked, HostStatus.Ready -> Copy(
                "Turn on notifications to get this server’s replies and approvals on this phone.",
            )
        }
    }

    private fun failureCopy(failure: PushPairingFailure, stage: PushPairingStage): Copy = when (failure) {
        PushPairingFailure.PermissionDenied ->
            Copy("Allow notifications for Hermex in Android settings, then turn this on again.")

        PushPairingFailure.MalformedKeys -> Copy(
            "This Hermes host returned pairing keys Hermex cannot use. Update the hermex-push plugin.",
        )

        is PushPairingFailure.HostNotReady -> when (failure.reason) {
            PushRouteMissing.PluginOff ->
                Copy("The hermex-push plugin is not enabled on this Hermes host.")

            PushRouteMissing.NotMounted -> Copy(
                "The hermex-push plugin is installed but this host has not loaded it. " +
                    "Restart Hermes, then try again.",
            )
        }

        is PushPairingFailure.HostRefused -> when (failure.status) {
            // No status exists when the host never answered; say that instead of "HTTP 0".
            RELAY_UNREACHED_STATUS ->
                Copy("Could not reach this Hermes host. Check the connection, then try again.")

            401, 403 ->
                Copy("This Hermes host rejected the saved sign-in. Reconnect above, then try again.")

            409 -> if (stage == PushPairingStage.HostKeys) {
                Copy(
                    "The hermex-push plugin is loaded but has no relay address. Set " +
                        "HERMEX_PUSH_RELAY_URL on the host, then try again.",
                )
            } else {
                // The host refused the write itself (the relay address or a plugin call);
                // nothing on the phone can fix that, and the logs are where it is explained.
                Copy(
                    "This Hermes host refused the step (HTTP %lld). Check the host’s logs, then try again.",
                    listOf(failure.status),
                )
            }

            else -> Copy(
                "This Hermes host refused the step (HTTP %lld). Check the host’s logs, then try again.",
                listOf(failure.status),
            )
        }

        PushPairingFailure.TokenUnavailable ->
            Copy("This build of Hermex can’t receive push notifications.")

        is PushPairingFailure.RelayRefused -> Copy(
            "The relay refused this phone (%lld). Check the relay address, then try again.",
            listOf(failure.status),
        )
    }

    /**
     * The sentence under the failed teardown. The stage says which write stopped: a plugin
     * that would not turn off left the host sending, and a relay that refused left the phone
     * registered — either way the pairing is still live.
     */
    private fun disableFailure(state: PushPairingState.Failed): Copy = when (state.stage) {
        PushPairingStage.DisablePlugin -> when (val failure = state.failure) {
            is PushPairingFailure.HostRefused ->
                if (failure.status == RELAY_UNREACHED_STATUS) {
                    Copy(
                        "This phone is still paired. The hermex-push plugin could not be turned " +
                            "off on your Hermes host; check the connection, then try again.",
                    )
                } else {
                    Copy(
                        "This phone is still paired. Your Hermes host refused to turn the plugin " +
                            "off (HTTP %lld).",
                        listOf(failure.status),
                    )
                }

            else -> Copy(
                "This phone is still paired. Turning the plugin off did not finish; try again.",
            )
        }

        else -> when (val failure = state.failure) {
            is PushPairingFailure.RelayRefused ->
                if (failure.status == RELAY_UNREACHED_STATUS) {
                    Copy(
                        "This phone is still paired. The relay could not be reached; " +
                            "try again when you are online.",
                    )
                } else {
                    Copy(
                        "This phone is still paired. The relay refused the request (%lld).",
                        listOf(failure.status),
                    )
                }

            else -> Copy(
                "This phone is still paired. Removing it from the relay did not finish; " +
                    "try again when the phone is online.",
            )
        }
    }

    /**
     * The progress list for a failed enable run: the host write that stopped, or the pairing
     * read after it. A host failure names the step it happened on, since no two host writes
     * share one (iOS `completed`/`step`).
     */
    private fun failureSteps(state: PushPairingState.Failed): List<Step> = when (state.stage) {
        PushPairingStage.Permission -> emptyList()
        PushPairingStage.Host -> {
            val index = state.hostStep?.enableStepIndex ?: 0
            enableSteps(failedIndex = index, doneCount = index)
        }
        PushPairingStage.HostKeys -> enableSteps(failedIndex = 3, doneCount = 3)
        PushPairingStage.DeviceToken, PushPairingStage.Relay -> enableSteps(failedIndex = 4, doneCount = 4)
        // A teardown's failure is drawn by `failedSnapshot` on the paired row instead.
        PushPairingStage.DisablePlugin, PushPairingStage.DisableRelay -> emptyList()
    }

    private fun enableSteps(
        runningIndex: Int = -1,
        failedIndex: Int = -1,
        doneCount: Int = 0,
    ): List<Step> = ENABLE_STEPS.mapIndexed { index, title ->
        Step(
            titleKey = title,
            state = when {
                index == failedIndex -> StepState.Failed
                index == runningIndex -> StepState.Running
                index < doneCount -> StepState.Done
                else -> StepState.Waiting
            },
        )
    }

    private fun disableSteps(
        runningIndex: Int = -1,
        failedIndex: Int = -1,
        doneCount: Int = 0,
    ): List<Step> = DISABLE_STEPS.mapIndexed { index, title ->
        Step(
            titleKey = title,
            state = when {
                index == failedIndex -> StepState.Failed
                index == runningIndex -> StepState.Running
                index < doneCount -> StepState.Done
                else -> StepState.Waiting
            },
        )
    }

    /**
     * The enable list's row for a host write. "Install" and "Enable" share one row: an
     * installed plugin that is off is the same step to the user, and iOS's own list has no
     * separate enable row either.
     */
    private val PushHostStep.enableStepIndex: Int
        get() = when (this) {
            PushHostStep.RelayAddress -> 0
            PushHostStep.Install, PushHostStep.Enable -> 1
            PushHostStep.Restart -> 2
        }

    private val PushDisableStep.disableStepIndex: Int
        get() = when (this) {
            PushDisableStep.Plugin -> 0
            PushDisableStep.Relay -> 1
        }

    /** The relay's host, for display beside "On" — never the keys or a full install URL. */
    internal fun relayHost(relayUrl: String): String? {
        val normalized = relayUrl.trim().trimEnd('/')
        if (normalized.isEmpty()) return null
        return runCatching { URI(normalized).host }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: normalized
    }
}
