package com.uzairansar.hermex.ui.push

import com.uzairansar.hermex.push.PushDeviceRegistrar
import com.uzairansar.hermex.push.PushPairing
import com.uzairansar.hermex.push.PushPairingEvent
import com.uzairansar.hermex.push.PushPairingMachine
import com.uzairansar.hermex.push.PushPairingState
import com.uzairansar.hermex.push.PushPairingStore
import com.uzairansar.hermex.push.PushRevocationOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The two runs the screen can confirm. */
enum class HermesPushRun { Enable, Disable }

/**
 * The status a relay call carries when no HTTP status exists: the request never got an
 * answer. The screen reads it as "could not reach the relay", never as a refusal code.
 */
internal const val RELAY_UNREACHED_STATUS = 0

/**
 * The whole view the connection screen has of push, as ADR-18 defines the boundary: the
 * state to draw and the machine events a tap produces. The token, the relay calls and the
 * only writes to `PushPairingStore` belong to the registrar in `push/` (#50); a screen that
 * held the store could un-pair a server through a read-modify-write it does not serialize.
 *
 * The state is `PushPairingState` because ADR-18 allows exactly that above `push/`; the UI
 * reads its status and the relay host for display and nothing else.
 */
interface HermesPushPairingSession {
    val state: StateFlow<PushPairingState>

    /** False when this build cannot mint a device token yet. */
    val deviceRegistrationAvailable: Boolean

    /**
     * Whether a teardown can run. Revoking uses the device token the pairing document already
     * holds, so it needs neither a fresh token nor a host read: only the registrar that owns
     * the document. Enable needs both, which is why the two facts are separate — a build
     * without a token provider must still let a phone that *is* paired out.
     */
    val teardownAvailable: Boolean
        get() = deviceRegistrationAvailable

    /** Applies one machine event. Persistence, when the state permits it, is the session's. */
    fun dispatch(event: PushPairingEvent)

    /**
     * Runs the enable or disable work, emitting each machine event as it lands. Enable is
     * only called when [deviceRegistrationAvailable] is true; a teardown only needs the
     * token the stored pairing already carries ([teardownAvailable]).
     */
    suspend fun provision(run: HermesPushRun, emit: (PushPairingEvent) -> Unit)

    /**
     * Stands in for the registrar until #50 lands it: no token, no host call, no store.
     * The policy then explains that this build cannot receive push instead of offering a
     * run that could not finish, and no screen state is ever persisted.
     */
    class Unavailable : HermesPushPairingSession {
        override val state: StateFlow<PushPairingState> =
            MutableStateFlow<PushPairingState>(PushPairingState.Unpaired).asStateFlow()

        override val deviceRegistrationAvailable: Boolean = false

        override fun dispatch(event: PushPairingEvent) {
            // Deliberately inert: without a device token the machine cannot reach `Paired`,
            // so a transition here would only produce a "Setting up…" that never ends.
        }

        override suspend fun provision(run: HermesPushRun, emit: (PushPairingEvent) -> Unit) = Unit
    }

    /**
     * The session over the registrar that ships today (#50): the pairing document that is
     * already on disk in, a confirmed teardown out.
     *
     * The first draw is the document, not a cached copy: a phone that was paired in an
     * earlier launch (or whose pairing survived a reinstall) shows "On" with its relay host
     * instead of offering to pair again. Nothing here writes the document — [registrar] is
     * still its only writer, and it drops the relay device before it removes the keys
     * (ADR-18).
     *
     * Enable is not run from here yet: it needs a host `pairing` read and a device token handed
     * in, and this build has neither (the FCM receive path ships in #110, but no token provider
     * is wired to this session). [deviceRegistrationAvailable] therefore answers
     * false, while [teardownAvailable] is true because a revocation only needs the token the
     * stored document already carries.
     *
     * @param stored the persisted pairing for [serverKey], read on construction only.
     */
    class Registrar(
        private val serverKey: String,
        private val stored: () -> PushPairing?,
        private val registrar: PushDeviceRegistrar,
    ) : HermesPushPairingSession {
        private val _state = MutableStateFlow(restored())

        override val state: StateFlow<PushPairingState> = _state.asStateFlow()

        /** No token provider wired into this session: an enable run could not finish. */
        override val deviceRegistrationAvailable: Boolean = false

        /** A stored pairing can always be revoked with the token it was registered under. */
        override val teardownAvailable: Boolean = true

        private fun restored(): PushPairingState =
            stored()
                ?.takeIf { it.registeredToken != null }
                ?.let(PushPairingState::Paired)
                ?: PushPairingState.Unpaired

        override fun dispatch(event: PushPairingEvent) {
            _state.value = PushPairingMachine.transition(_state.value, event)
        }

        override suspend fun provision(run: HermesPushRun, emit: (PushPairingEvent) -> Unit) {
            when (run) {
                // Unreachable through the controller while `deviceRegistrationAvailable` is
                // false; answering with the token failure keeps the machine honest if a
                // token provider lands without a host read.
                HermesPushRun.Enable -> emit(PushPairingEvent.DeviceTokenUnavailable)

                HermesPushRun.Disable -> when (val outcome = registrar.revoke(serverKey)) {
                    // The registrar dropped the relay device and then the keys: the row may
                    // go to `Unpaired` only now (`PushPairingMachine` allows it here alone).
                    PushRevocationOutcome.Revoked -> emit(PushPairingEvent.RelayRevoked)

                    // Nothing was removable, so the registrar already dropped the keys.
                    PushRevocationOutcome.Unusable -> emit(PushPairingEvent.RelayRevoked)

                    is PushRevocationOutcome.Refused ->
                        emit(PushPairingEvent.RelayRevokeRefused(outcome.status))

                    // Kept the keys, exactly like a refusal: the phone is still paired.
                    PushRevocationOutcome.Unreachable ->
                        emit(PushPairingEvent.RelayRevokeRefused(RELAY_UNREACHED_STATUS))
                }
            }
        }
    }

    companion object {
        /**
         * The session one server gets in the shipping app (#123): the [Registrar] over the
         * pairing document the app already holds, or [Unavailable] when there is no document
         * to read.
         *
         * The store and the registrar are passed in, never built here: `AppContainer` owns the
         * one `AndroidSecretStore` (two instances would each cache their own map and let a
         * stale write resurrect deleted pairing keys), so this stays a pure decision the JVM
         * suite can assert.
         *
         * @param store the app's one pairing document, or null when secure storage failed to
         *   open. A store that throws on the first read also lands here rather than taking the
         *   settings screen down with it.
         */
        fun forServer(
            serverKey: String,
            store: PushPairingStore?,
            registrar: () -> PushDeviceRegistrar,
        ): HermesPushPairingSession {
            if (store == null) return Unavailable()
            return runCatching {
                Registrar(
                    serverKey = serverKey,
                    stored = { store.pairing(serverKey) },
                    registrar = registrar(),
                )
            }.getOrElse { Unavailable() }
        }
    }
}
