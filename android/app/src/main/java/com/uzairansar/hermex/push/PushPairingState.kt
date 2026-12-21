package com.uzairansar.hermex.push

/**
 * The client half of "turn push on for this host", as a pure state machine so the order the
 * iOS implementation guarantees (2.2.0 `Push/PushRegistrar.swift` + `HermexPushProvisioner`)
 * can be asserted without Android, a network or a keychain.
 *
 * The order matters for four reasons:
 *  - permission comes first, so a phone that cannot show a notification never touches the host;
 *  - the host is asked what it still needs before anything is written to it, so a host that
 *    is already set up is only paired — no install and no restart interrupting its work;
 *  - a host that is not set up is prepared in the order it needs (`HermexPushProvisioner.setUp`):
 *    relay address, install, enable, gateway restart, and only then the keys;
 *  - the pairing is stored only after the relay accepted the device token, so a half-finished
 *    enable leaves no credentials behind (`PushPairingMachine.persistable`);
 *  - while paired, a new device token re-registers every stored pairing, because the relay
 *    revokes a device on its own when the transport reports a token invalid.
 */
sealed interface PushPairingState {
    /** No pairing for this server, and nothing in flight. */
    data object Unpaired : PushPairingState

    data object CheckingPermission : PushPairingState

    /**
     * Asking the host what it still needs (`GET pairing`, and the plugin hub only when that
     * answer is a 404 the host could not otherwise explain).
     */
    data object ReadingHostState : PushPairingState

    /**
     * Writing the host into shape for the run's [plan]: the relay address first, then — for
     * [PushHostPlan.Full] — install, enable and a gateway restart. [step] is the call running
     * now, so the screen names what is happening to the user's server.
     */
    data class PreparingHost(val step: PushHostStep, val plan: PushHostPlan) : PushPairingState

    /** The plugin's keys are being read; nothing has been stored yet. */
    data object ReadingHostKeys : PushPairingState

    /** Keys are in memory only; nothing has been stored yet. */
    data class AwaitingDeviceToken(val pairing: PushPairing) : PushPairingState

    data class Registering(val pairing: PushPairing, val token: String) : PushPairingState

    /** The only state whose pairing may be persisted. */
    data class Paired(val pairing: PushPairing) : PushPairingState {
        init {
            require(pairing.registeredToken != null) {
                "A paired host must carry the device token the relay accepted."
            }
        }
    }

    /**
     * Push is being turned off. The host goes first (`HermexPushProvisioner.disable`), so a
     * failure at either step changes nothing the user has to unpick; the relay device and the
     * keys follow. While another configured server shares the pairing, the plugin stays on for
     * it and only this entry's keys go.
     */
    data class Disabling(val pairing: PushPairing, val step: PushDisableStep) : PushPairingState

    data class Failed(
        val stage: PushPairingStage,
        val failure: PushPairingFailure,
        /** Keys read before the failure, if any. In memory only — never persisted. */
        val candidate: PushPairing? = null,
        /** The host write that stopped, for [PushPairingStage.Host]; null elsewhere. */
        val hostStep: PushHostStep? = null,
    ) : PushPairingState
}

enum class PushPairingStage {
    Permission,

    /** Reading or preparing the host before any key exists: relay address, install, enable, restart. */
    Host,
    HostKeys,
    DeviceToken,
    Relay,

    /** The host's plugin could not be turned off; the phone is still paired. */
    DisablePlugin,

    /** The relay could not be told to drop this device; the keys stay. */
    DisableRelay,
}

/** The enable run's host writes, in the order the host needs them (iOS `Step`). */
enum class PushHostStep { RelayAddress, Install, Enable, Restart }

/** How much of the host a run has to write, from what its pairing route answered. */
enum class PushHostPlan {
    /** Loaded but relay-less (409): only `HERMEX_PUSH_RELAY_URL` is missing. */
    RelayOnly,

    /** Off or missing: relay address, install, enable, restart. */
    Full,
}

/** The two writes of a teardown, in order: the host's plugin, then this device at the relay. */
enum class PushDisableStep { Plugin, Relay }

sealed interface PushPairingFailure {
    data object PermissionDenied : PushPairingFailure
    data object MalformedKeys : PushPairingFailure
    data class HostNotReady(val reason: PushRouteMissing) : PushPairingFailure
    data class HostRefused(val status: Int) : PushPairingFailure
    data object TokenUnavailable : PushPairingFailure
    data class RelayRefused(val status: Int) : PushPairingFailure
}

sealed interface PushPairingEvent {
    data object Begin : PushPairingEvent
    data object PermissionGranted : PushPairingEvent
    data object PermissionDenied : PushPairingEvent

    /**
     * What the host says it needs. One event rather than six: the machine decides where the
     * run goes from that answer, so a session cannot skip a step by emitting the wrong one.
     */
    data class HostStateRead(val host: PushHostState) : PushPairingEvent

    /** `PUT api/env` answered; the relay address is on the host. */
    data object RelayAddressSet : PushPairingEvent

    /** `POST install` answered, so the plugin is on the host's disk. */
    data object PluginInstalled : PushPairingEvent

    /** `POST .../enable` answered. */
    data object PluginEnabled : PushPairingEvent

    /** `POST api/gateway/restart` answered, so the running gateway loads the plugin. */
    data object GatewayRestarted : PushPairingEvent

    /**
     * One host write did not finish: [status] is the refusal, or
     * [PushHostState.UNREACHED] when the request never got an answer. [step] is the enable
     * run's call, or null for a teardown's plugin write, which is not one of those steps.
     */
    data class HostStepFailed(val step: PushHostStep?, val status: Int) : PushPairingEvent

    data class HostKeysRead(val pairing: PushPairing) : PushPairingEvent

    /**
     * The host answered 200 but with keys nothing could use (`PushPairingRead.Unusable`).
     * A separate event because there is no pairing to carry: the host's answer was not
     * decodable, so the run fails at the same stage as [HostKeysRead] with bad keys.
     */
    data object HostKeysMalformed : PushPairingEvent
    data class HostNotReady(val reason: PushRouteMissing) : PushPairingEvent
    data class HostRefused(val status: Int) : PushPairingEvent
    data class DeviceTokenMinted(val token: String) : PushPairingEvent
    data object DeviceTokenUnavailable : PushPairingEvent
    data object RelayAccepted : PushPairingEvent
    data class RelayRefused(val status: Int) : PushPairingEvent
    data object Retry : PushPairingEvent
    data object BeginDisable : PushPairingEvent

    /** `POST .../disable` answered: the host stops sending for this pairing. */
    data object PluginDisabled : PushPairingEvent

    /**
     * The plugin write was deliberately not made: another configured server shares this
     * pairing, so turning it off would stop that one's notifications too (iOS #1178).
     */
    data object PluginDisableSkipped : PushPairingEvent

    data object RelayRevoked : PushPairingEvent
    data class RelayRevokeRefused(val status: Int) : PushPairingEvent
    data object Forget : PushPairingEvent
}

object PushPairingMachine {
    /**
     * The next state. An event that cannot happen in [state] leaves it unchanged rather than
     * throwing: a late relay answer for a screen the user already left must not resurrect a
     * pairing, and a duplicate permission callback must not restart a run.
     */
    fun transition(state: PushPairingState, event: PushPairingEvent): PushPairingState {
        if (event is PushPairingEvent.Forget) return PushPairingState.Unpaired
        return when (state) {
            PushPairingState.Unpaired ->
                if (event is PushPairingEvent.Begin) PushPairingState.CheckingPermission else state

            PushPairingState.CheckingPermission -> when (event) {
                PushPairingEvent.PermissionGranted -> PushPairingState.ReadingHostState
                PushPairingEvent.PermissionDenied -> PushPairingState.Failed(
                    stage = PushPairingStage.Permission,
                    failure = PushPairingFailure.PermissionDenied,
                )
                else -> state
            }

            PushPairingState.ReadingHostState -> when (event) {
                is PushPairingEvent.HostStateRead -> hostStateRead(event.host)
                else -> state
            }

            is PushPairingState.PreparingHost -> when (event) {
                PushPairingEvent.RelayAddressSet -> when (state.plan) {
                    PushHostPlan.RelayOnly -> PushPairingState.ReadingHostKeys
                    PushHostPlan.Full ->
                        PushPairingState.PreparingHost(PushHostStep.Install, PushHostPlan.Full)
                }
                PushPairingEvent.PluginInstalled -> PushPairingState.PreparingHost(
                    PushHostStep.Enable,
                    PushHostPlan.Full,
                )
                PushPairingEvent.PluginEnabled -> PushPairingState.PreparingHost(
                    PushHostStep.Restart,
                    PushHostPlan.Full,
                )
                PushPairingEvent.GatewayRestarted -> PushPairingState.ReadingHostKeys
                // A late failure for a step this run already finished cannot undo it.
                is PushPairingEvent.HostStepFailed -> if (event.step == state.step) {
                    PushPairingState.Failed(
                        stage = PushPairingStage.Host,
                        failure = PushPairingFailure.HostRefused(event.status),
                        hostStep = event.step,
                    )
                } else {
                    state
                }
                else -> state
            }

            PushPairingState.ReadingHostKeys -> when (event) {
                is PushPairingEvent.HostKeysRead -> if (event.pairing.isUsable) {
                    PushPairingState.AwaitingDeviceToken(event.pairing)
                } else {
                    PushPairingState.Failed(
                        stage = PushPairingStage.HostKeys,
                        failure = PushPairingFailure.MalformedKeys,
                    )
                }
                PushPairingEvent.HostKeysMalformed -> PushPairingState.Failed(
                    stage = PushPairingStage.HostKeys,
                    failure = PushPairingFailure.MalformedKeys,
                )
                is PushPairingEvent.HostNotReady -> PushPairingState.Failed(
                    stage = PushPairingStage.HostKeys,
                    failure = PushPairingFailure.HostNotReady(event.reason),
                )
                is PushPairingEvent.HostRefused -> PushPairingState.Failed(
                    stage = PushPairingStage.HostKeys,
                    failure = PushPairingFailure.HostRefused(event.status),
                )
                else -> state
            }

            is PushPairingState.AwaitingDeviceToken -> when (event) {
                is PushPairingEvent.DeviceTokenMinted ->
                    PushPairingState.Registering(state.pairing, event.token)
                PushPairingEvent.DeviceTokenUnavailable -> PushPairingState.Failed(
                    stage = PushPairingStage.DeviceToken,
                    failure = PushPairingFailure.TokenUnavailable,
                    candidate = state.pairing,
                )
                else -> state
            }

            is PushPairingState.Registering -> when (event) {
                PushPairingEvent.RelayAccepted ->
                    PushPairingState.Paired(state.pairing.withRegisteredToken(state.token))
                is PushPairingEvent.RelayRefused -> PushPairingState.Failed(
                    stage = PushPairingStage.Relay,
                    failure = PushPairingFailure.RelayRefused(event.status),
                    candidate = state.pairing,
                )
                else -> state
            }

            is PushPairingState.Paired -> when (event) {
                // Same token again is the launch refresh, not a rotation.
                is PushPairingEvent.DeviceTokenMinted ->
                    if (event.token == state.pairing.registeredToken) {
                        state
                    } else {
                        PushPairingState.Registering(state.pairing, event.token)
                    }
                PushPairingEvent.BeginDisable ->
                    PushPairingState.Disabling(state.pairing, PushDisableStep.Plugin)
                else -> state
            }

            is PushPairingState.Disabling -> when (event) {
                // The plugin is off (or was deliberately left on for a shared pairing):
                // only this phone is left to remove at the relay.
                PushPairingEvent.PluginDisabled, PushPairingEvent.PluginDisableSkipped ->
                    if (state.step == PushDisableStep.Plugin) {
                        PushPairingState.Disabling(state.pairing, PushDisableStep.Relay)
                    } else {
                        state
                    }
                // The host still sends and the keys stay: the phone is still paired.
                is PushPairingEvent.HostStepFailed -> if (state.step == PushDisableStep.Plugin) {
                    PushPairingState.Failed(
                        stage = PushPairingStage.DisablePlugin,
                        failure = PushPairingFailure.HostRefused(event.status),
                        candidate = state.pairing,
                    )
                } else {
                    state
                }
                // The relay call came last, so the keys may go now. A revoked relay device
                // while the plugin write is still pending cannot skip that step.
                PushPairingEvent.RelayRevoked -> if (state.step == PushDisableStep.Relay) {
                    PushPairingState.Unpaired
                } else {
                    state
                }
                // Nothing changed: the pairing is still live and the keys stay.
                is PushPairingEvent.RelayRevokeRefused -> if (state.step == PushDisableStep.Relay) {
                    PushPairingState.Failed(
                        stage = PushPairingStage.DisableRelay,
                        failure = PushPairingFailure.RelayRefused(event.status),
                        candidate = state.pairing,
                    )
                } else {
                    state
                }
                else -> state
            }

            is PushPairingState.Failed -> when (event) {
                PushPairingEvent.Retry -> retry(state)
                // A confirmed teardown on a pairing a failed teardown left live re-enters
                // the teardown at the step that stopped, exactly like "try again".
                PushPairingEvent.BeginDisable -> when (state.stage) {
                    PushPairingStage.DisablePlugin, PushPairingStage.DisableRelay -> retry(state)
                    else -> state
                }
                else -> state
            }
        }
    }

    /**
     * Where a run goes once the host said what it needs (iOS `setUp`'s `switch`). A host that
     * answers with keys is paired as it stands; one that is on disk but unmounted can only be
     * finished by restarting the dashboard on the host, which a gateway restart does not do
     * (iOS #1178).
     */
    private fun hostStateRead(host: PushHostState): PushPairingState = when (host) {
        is PushHostState.Paired -> PushPairingState.AwaitingDeviceToken(host.pairing)
        PushHostState.RelayUnset ->
            PushPairingState.PreparingHost(PushHostStep.RelayAddress, PushHostPlan.RelayOnly)
        PushHostState.NotInstalled ->
            PushPairingState.PreparingHost(PushHostStep.RelayAddress, PushHostPlan.Full)
        PushHostState.NeedsDashboardRestart -> PushPairingState.Failed(
            stage = PushPairingStage.Host,
            failure = PushPairingFailure.HostNotReady(PushRouteMissing.NotMounted),
        )
        PushHostState.Unusable -> PushPairingState.Failed(
            stage = PushPairingStage.HostKeys,
            failure = PushPairingFailure.MalformedKeys,
        )
        is PushHostState.Refused -> PushPairingState.Failed(
            stage = PushPairingStage.Host,
            failure = PushPairingFailure.HostRefused(host.status),
        )
    }

    /**
     * Where "try again" resumes. Every enable failure reads the host again first (iOS retries
     * the whole `setUp`): the plugin may have been installed by hand between attempts, and a
     * second install over a working one would restart the user's gateway for nothing. A relay
     * or token failure reads the host again too, so a pairing the host has since changed
     * (a new relay address or freshly minted keys) is never re-registered from the stale
     * candidate the failed attempt carried.
     */
    private fun retry(state: PushPairingState.Failed): PushPairingState = when (state.stage) {
        PushPairingStage.Permission -> PushPairingState.CheckingPermission
        PushPairingStage.Host, PushPairingStage.HostKeys,
        PushPairingStage.DeviceToken, PushPairingStage.Relay -> PushPairingState.ReadingHostState
        PushPairingStage.DisablePlugin ->
            state.candidate?.let { PushPairingState.Disabling(it, PushDisableStep.Plugin) }
                ?: PushPairingState.Unpaired
        PushPairingStage.DisableRelay ->
            state.candidate?.let { PushPairingState.Disabling(it, PushDisableStep.Relay) }
                ?: PushPairingState.Unpaired
    }

    /**
     * What may be written to secure storage. Empty until the relay accepted the device, so a
     * failed or abandoned enable never leaves a pairing that could not be revoked.
     */
    fun persistable(state: PushPairingState): PushPairing? =
        (state as? PushPairingState.Paired)?.pairing

    /**
     * Whether the host is still sending for this server. A failed teardown leaves the stored
     * pairing untouched (iOS `disable` throws and changes nothing), so the UI keeps showing
     * the host as paired with the failure beside it.
     */
    fun isStillPaired(state: PushPairingState): Boolean =
        state is PushPairingState.Paired ||
            (state is PushPairingState.Failed &&
                (state.stage == PushPairingStage.DisablePlugin || state.stage == PushPairingStage.DisableRelay))
}
