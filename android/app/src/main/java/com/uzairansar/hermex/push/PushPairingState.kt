package com.uzairansar.hermex.push

/**
 * The client half of "turn push on for this host", as a pure state machine so the order the
 * iOS implementation guarantees (2.2.0 `Push/PushRegistrar.swift` + `HermexPushProvisioner`)
 * can be asserted without Android, a network or a keychain.
 *
 * The order matters for three reasons:
 *  - permission comes first, so a phone that cannot show a notification never touches the host;
 *  - the pairing is stored only after the relay accepted the device token, so a half-finished
 *    enable leaves no credentials behind (`PushPairingMachine.persistable`);
 *  - while paired, a new device token re-registers every stored pairing, because the relay
 *    revokes a device on its own when Apple reports a token invalid.
 */
sealed interface PushPairingState {
    /** No pairing for this server, and nothing in flight. */
    data object Unpaired : PushPairingState

    data object CheckingPermission : PushPairingState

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

    /** The relay is being told to drop this device; the keys are still on disk. */
    data class Disabling(val pairing: PushPairing) : PushPairingState

    data class Failed(
        val stage: PushPairingStage,
        val failure: PushPairingFailure,
        /** Keys read before the failure, if any. In memory only — never persisted. */
        val candidate: PushPairing? = null,
    ) : PushPairingState
}

enum class PushPairingStage { Permission, HostKeys, DeviceToken, Relay, Disable }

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
                PushPairingEvent.PermissionGranted -> PushPairingState.ReadingHostKeys
                PushPairingEvent.PermissionDenied -> PushPairingState.Failed(
                    stage = PushPairingStage.Permission,
                    failure = PushPairingFailure.PermissionDenied,
                )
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
                PushPairingEvent.BeginDisable -> PushPairingState.Disabling(state.pairing)
                else -> state
            }

            is PushPairingState.Disabling -> when (event) {
                // The relay call came first, so the keys may go now.
                PushPairingEvent.RelayRevoked -> PushPairingState.Unpaired
                // Nothing changed: the pairing is still live and the keys stay.
                is PushPairingEvent.RelayRevokeRefused -> PushPairingState.Failed(
                    stage = PushPairingStage.Disable,
                    failure = PushPairingFailure.RelayRefused(event.status),
                    candidate = state.pairing,
                )
                else -> state
            }

            is PushPairingState.Failed -> when (event) {
                PushPairingEvent.Retry -> retry(state)
                else -> state
            }
        }
    }

    private fun retry(state: PushPairingState.Failed): PushPairingState = when (state.stage) {
        PushPairingStage.Permission -> PushPairingState.CheckingPermission
        PushPairingStage.HostKeys -> PushPairingState.ReadingHostKeys
        PushPairingStage.DeviceToken, PushPairingStage.Relay ->
            state.candidate?.let(PushPairingState::AwaitingDeviceToken) ?: PushPairingState.CheckingPermission
        PushPairingStage.Disable ->
            state.candidate?.let(PushPairingState::Disabling) ?: PushPairingState.Unpaired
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
            (state is PushPairingState.Failed && state.stage == PushPairingStage.Disable)
}
