package com.uzairansar.hermex.ui.push

import com.uzairansar.hermex.push.PushPairingFailure
import com.uzairansar.hermex.push.PushPairingMachine
import com.uzairansar.hermex.push.PushPairingStage
import com.uzairansar.hermex.push.PushPairingState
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
    enum class Action { TurnOn, ConfirmTurnOn, TurnOff, ConfirmTurnOff, TryAgain, Dismiss }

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
        val dialog: Dialog? = null,
    )

    sealed interface Effect {
        data object None : Effect

        /** The OS dialog has to run before the host is touched. */
        data object RequestNotificationPermission : Effect

        data object ShowEnableDialog : Effect
        data object ShowDisableDialog : Effect
        data object BeginEnable : Effect
        data object BeginDisable : Effect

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

    /** Enable steps, in the order the host needs them (iOS `HermexPushProvisioner.Step`). */
    private val ENABLE_STEPS = listOf(
        "Set the relay address",
        "Install the plugin",
        "Restart the gateway",
        "Pair this phone",
        "Register for notifications",
    )

    /** Disable steps, named where they can fail. */
    private val DISABLE_STEPS = listOf(
        "Remove this phone from the relay",
        "Disable the plugin",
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

        PushPairingState.ReadingHostKeys -> working(
            detail = Copy("Reading this host’s notification keys."),
            steps = enableSteps(runningIndex = 3, doneCount = 0),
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
        )

        is PushPairingState.Disabling -> Snapshot(
            statusKey = STATUS_TURNING_OFF,
            tone = Tone.Warning,
            detail = Copy("Removing this phone from the relay."),
            relayHost = relayHost(state.pairing.relayUrl),
            action = null,
            steps = disableSteps(runningIndex = 0),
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

            Action.TryAgain -> when {
                state !is PushPairingState.Failed -> Effect.None
                state.stage == PushPairingStage.Disable -> Effect.None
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
     * Whether the host still sends for this server. Mirrors
     * [PushPairingMachine.isStillPaired] and adds nothing: a failed teardown leaves a live
     * pairing, so the screen keeps offering the way out.
     */
    fun isStillPaired(state: PushPairingState): Boolean = PushPairingMachine.isStillPaired(state)

    /** An enable run needs a host login and a device token; a plugin problem is fixable in-run. */
    fun canEnable(settings: Settings): Boolean =
        settings.signedIn && settings.deviceRegistrationAvailable

    private fun working(detail: Copy, steps: List<Step>): Snapshot = Snapshot(
        statusKey = STATUS_SETTING_UP,
        tone = Tone.Neutral,
        detail = detail,
        relayHost = null,
        action = null,
        steps = steps,
    )

    private fun failedSnapshot(state: PushPairingState.Failed, settings: Settings): Snapshot {
        if (state.stage == PushPairingStage.Disable) {
            // The relay call came first, so a refusal left the pairing live (iOS `disable`).
            return Snapshot(
                statusKey = STATUS_ON,
                tone = Tone.Warning,
                detail = disableFailure(state.failure),
                relayHost = state.candidate?.let { relayHost(it.relayUrl) },
                action = Button(
                    labelKey = ACTION_TURN_OFF,
                    enabled = settings.teardownAvailable,
                    destructive = true,
                    action = Action.TurnOff,
                ),
                steps = disableSteps(failedIndex = 0),
            )
        }
        return Snapshot(
            statusKey = STATUS_ATTENTION,
            tone = Tone.Error,
            detail = failureCopy(state.failure),
            relayHost = null,
            action = Button(
                labelKey = ACTION_TRY_AGAIN,
                enabled = canEnable(settings),
                destructive = false,
                action = Action.TryAgain,
            ),
            steps = failureSteps(state.stage),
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

    private fun failureCopy(failure: PushPairingFailure): Copy = when (failure) {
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

            409 -> Copy(
                "The hermex-push plugin is loaded but has no relay address. Set " +
                    "HERMEX_PUSH_RELAY_URL on the host, then try again.",
            )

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

    private fun disableFailure(failure: PushPairingFailure): Copy = when (failure) {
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

    private fun failureSteps(stage: PushPairingStage): List<Step> = when (stage) {
        PushPairingStage.Permission -> emptyList()
        PushPairingStage.HostKeys -> enableSteps(failedIndex = 3)
        PushPairingStage.DeviceToken, PushPairingStage.Relay -> enableSteps(failedIndex = 4, doneCount = 4)
        PushPairingStage.Disable -> disableSteps(failedIndex = 0)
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

    private fun disableSteps(runningIndex: Int = -1, failedIndex: Int = -1): List<Step> =
        DISABLE_STEPS.mapIndexed { index, title ->
            Step(
                titleKey = title,
                state = when {
                    index == failedIndex -> StepState.Failed
                    index == runningIndex -> StepState.Running
                    index < failedIndex || (failedIndex < 0 && index < runningIndex) -> StepState.Done
                    else -> StepState.Waiting
                },
            )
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
