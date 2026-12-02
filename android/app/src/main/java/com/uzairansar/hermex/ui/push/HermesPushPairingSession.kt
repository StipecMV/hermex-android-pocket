package com.uzairansar.hermex.ui.push

import com.uzairansar.hermex.push.PushDeviceRegistrar
import com.uzairansar.hermex.push.PushPairing
import com.uzairansar.hermex.push.PushPairingEvent
import com.uzairansar.hermex.push.PushPairingMachine
import com.uzairansar.hermex.push.PushPairingRead
import com.uzairansar.hermex.push.PushPairingState
import com.uzairansar.hermex.push.PushPairingStore
import com.uzairansar.hermex.push.PushRegistrationOutcome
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

/** The host's own refusals this session maps itself: no relay address is a 409 on the plugin. */
private const val HTTP_CONFLICT = 409

/** What a registration body the relay could never accept would have been answered with. */
private const val HTTP_BAD_REQUEST = 400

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
     * already on disk in, a confirmed teardown out, and — since #141 — a real enable run
     * when the app hands in a device token and a way to read the host's keys.
     *
     * The first draw is the document, not a cached copy: a phone that was paired in an
     * earlier launch (or whose pairing survived a reinstall) shows "On" with its relay host
     * instead of offering to pair again. Nothing here writes the document — [registrar] is
     * still its only writer, and it drops the relay device before it removes the keys
     * (ADR-18).
     *
     * Both [tokenProvider] and [hostPairing] are needed before an enable run is offered: a
     * run without either would stop halfway. Their absence is not an error — a build with no
     * Firebase config has no token provider, and that must still let a paired phone out
     * ([teardownAvailable] stays true, because a revocation only needs the token the stored
     * document already carries).
     *
     * @param stored the persisted pairing for [serverKey], read on construction only.
     * @param tokenProvider the transport's device token, or null when there is none. Called
     *   once per enable run, after the host keys are read.
     * @param hostPairing `GET pairing` against this server, classified. Called first, so a
     *   phone with no permission or no host is never asked for a token.
     */
    class Registrar(
        private val serverKey: String,
        private val stored: () -> PushPairing?,
        private val registrar: PushDeviceRegistrar,
        private val tokenProvider: (suspend () -> String?)? = null,
        private val hostPairing: (suspend () -> PushPairingRead)? = null,
    ) : HermesPushPairingSession {
        private val _state = MutableStateFlow(restored())

        override val state: StateFlow<PushPairingState> = _state.asStateFlow()

        /** Both halves have to be wired; an enable run that lacks either could not finish. */
        override val deviceRegistrationAvailable: Boolean =
            tokenProvider != null && hostPairing != null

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
                HermesPushRun.Enable -> enable(emit)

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

        /**
         * The enable run in the only order the machine allows: host keys, then the device
         * token, then the relay. Each answer is emitted where it lands, so the screen's steps
         * follow the run instead of a spinner.
         *
         * The host read comes first on purpose: a host with no relay address, an off plugin
         * or a rejected sign-in fails the run before a token is minted, and nothing is ever
         * stored (that stays [PushDeviceRegistrar.register]'s rule).
         */
        private suspend fun enable(emit: (PushPairingEvent) -> Unit) {
            val readHost = hostPairing
            val mintToken = tokenProvider
            if (readHost == null || mintToken == null) {
                emit(PushPairingEvent.DeviceTokenUnavailable)
                return
            }

            // A host that never answers is a refusal with no HTTP status; the screen renders
            // `RELAY_UNREACHED_STATUS` as "could not be reached", not as an HTTP code.
            val pairing = when (val read = runCatching { readHost() }.getOrElse {
                PushPairingRead.Refused(RELAY_UNREACHED_STATUS)
            }) {
                is PushPairingRead.Paired -> read.pairing
                PushPairingRead.RelayUrlUnset -> {
                    emit(PushPairingEvent.HostRefused(HTTP_CONFLICT))
                    return
                }
                is PushPairingRead.RouteMissing -> {
                    emit(PushPairingEvent.HostNotReady(read.reason))
                    return
                }
                is PushPairingRead.Refused -> {
                    emit(PushPairingEvent.HostRefused(read.status))
                    return
                }
                // The host answered 200 with keys nothing could use; there is no pairing to
                // carry, so the run fails at the same stage as unusable keys.
                PushPairingRead.Unusable -> {
                    emit(PushPairingEvent.HostKeysMalformed)
                    return
                }
            }
            emit(PushPairingEvent.HostKeysRead(pairing))

            val token = runCatching { mintToken() }.getOrNull()?.takeIf { it.isNotBlank() }
            if (token == null) {
                emit(PushPairingEvent.DeviceTokenUnavailable)
                return
            }
            emit(PushPairingEvent.DeviceTokenMinted(token))

            // The registrar writes the document only after the relay accepted the token; a
            // throw here (a save that failed after acceptance) still has to end the run,
            // because leaving the screen on `Registering` would offer no way forward.
            val outcome = runCatching { registrar.register(serverKey, pairing, token) }.getOrNull()
            when (outcome) {
                is PushRegistrationOutcome.Registered -> emit(PushPairingEvent.RelayAccepted)
                is PushRegistrationOutcome.Refused -> emit(PushPairingEvent.RelayRefused(outcome.status))
                PushRegistrationOutcome.Unreachable ->
                    emit(PushPairingEvent.RelayRefused(RELAY_UNREACHED_STATUS))
                // Nothing the relay could address; a 400 is what it would have answered.
                PushRegistrationOutcome.Unusable ->
                    emit(PushPairingEvent.RelayRefused(HTTP_BAD_REQUEST))
                null -> emit(PushPairingEvent.RelayRefused(RELAY_UNREACHED_STATUS))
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
         * @param tokenProvider the transport's device token; null in a build with no FCM
         *   config, which then offers no enable run.
         * @param hostPairing `GET pairing` for this server; null when the server key is not a
         *   URL this app could address, so no run is offered either.
         */
        fun forServer(
            serverKey: String,
            store: PushPairingStore?,
            registrar: () -> PushDeviceRegistrar,
            tokenProvider: (suspend () -> String?)? = null,
            hostPairing: (suspend () -> PushPairingRead)? = null,
        ): HermesPushPairingSession {
            if (store == null) return Unavailable()
            return runCatching {
                Registrar(
                    serverKey = serverKey,
                    stored = { store.pairing(serverKey) },
                    registrar = registrar(),
                    tokenProvider = tokenProvider,
                    hostPairing = hostPairing,
                )
            }.getOrElse { Unavailable() }
        }
    }
}
