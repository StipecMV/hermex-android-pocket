package com.uzairansar.hermex.ui.push

import com.uzairansar.hermex.push.PushDeviceRegistrar
import com.uzairansar.hermex.push.PushDisableStep
import com.uzairansar.hermex.push.PushHostApi
import com.uzairansar.hermex.push.PushHostPlan
import com.uzairansar.hermex.push.PushHostPreparing
import com.uzairansar.hermex.push.PushHostState
import com.uzairansar.hermex.push.PushHostStep
import com.uzairansar.hermex.push.PushPairing
import com.uzairansar.hermex.push.PushPairingEvent
import com.uzairansar.hermex.push.PushPairingMachine
import com.uzairansar.hermex.push.PushPairingRead
import com.uzairansar.hermex.push.PushPairingState
import com.uzairansar.hermex.push.PushPairingStore
import com.uzairansar.hermex.push.PushPreferences
import com.uzairansar.hermex.push.PushPreferencesOutcome
import com.uzairansar.hermex.push.PushRegistrationOutcome
import com.uzairansar.hermex.push.PushRelayTestOutcome
import com.uzairansar.hermex.push.PushRevocationOutcome
import com.uzairansar.hermex.push.PushRouteMissing
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The two runs the screen can confirm. */
enum class HermesPushRun { Enable, Disable }

/**
 * The status a relay call carries when no HTTP status exists: the request never got an
 * answer. The screen reads it as "could not reach the relay", never as a refusal code.
 */
internal const val RELAY_UNREACHED_STATUS = 0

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
     * the document. Enable also needs the host's routes, which is why the two facts are
     * separate — a build without a token provider must still let a phone that *is* paired out.
     */
    val teardownAvailable: Boolean
        get() = deviceRegistrationAvailable

    /**
     * Whether another configured server reaches the same host's pairing, so turning this one
     * off leaves the plugin on for it (iOS `sharesHostPairing`, #1178). Read when the
     * confirmation is drawn, so the dialog says what the run will actually do.
     */
    val sharesHostPairing: Boolean get() = false

    /** Applies one machine event. Persistence, when the state permits it, is the session's. */
    fun dispatch(event: PushPairingEvent)

    /**
     * Runs the enable or disable work, emitting each machine event as it lands. Enable is
     * only called when [deviceRegistrationAvailable] is true; a teardown only needs the
     * token the stored pairing already carries ([teardownAvailable]).
     */
    suspend fun provision(run: HermesPushRun, emit: (PushPairingEvent) -> Unit)

    /**
     * Sends Settings' test notification through this server's relay (iOS
     * `HermexPushProvisioner.sendTestNotification`). One call is one request, with no retry:
     * each tap costs relay quota. A session with no stored pairing answers
     * [PushRelayTestOutcome.UnusablePairing] and sends nothing; the screen only offers the
     * tap while this server is paired.
     */
    suspend fun sendTestNotification(): PushRelayTestOutcome

    /**
     * Writes the stored pairing's device preferences at the relay with the durable journal
     * (iOS `HermexPushProvisioner.updatePreferences` → `PushRegistrar.updatePreferences`).
     * The session reflects the stored pairing in [state] afterwards, including a journal
     * marker a failed rollback left behind. A session with nothing stored answers
     * [PushPreferencesOutcome.PairingChanged] and sends nothing.
     */
    suspend fun updatePreferences(preferences: PushPreferences): PushPreferencesOutcome =
        PushPreferencesOutcome.PairingChanged

    /**
     * Finishes a preference write the journal left unconfirmed, with the stored values
     * (iOS `HermexPushProvisioner.reload`: `if pairing.preferencesNeedSync == true { await
     * updatePreferences(pairing.effectivePreferences) }`). Returns null when nothing is
     * pending, so a screen resume with a clear journal sends nothing.
     */
    suspend fun syncPendingPreferences(): PushPreferencesOutcome? = null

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

        override suspend fun sendTestNotification(): PushRelayTestOutcome =
            PushRelayTestOutcome.UnusablePairing
    }

    /**
     * The session over the registrar that ships today (#50): the pairing document that is
     * already on disk in, a confirmed teardown out, and — since #141 and #159 — a real enable
     * run that prepares the host the way iOS `HermexPushProvisioner.setUp` does.
     *
     * The first draw is the document, not a cached copy: a phone that was paired in an
     * earlier launch (or whose pairing survived a reinstall) shows "On" with its relay host
     * instead of offering to pair again. Nothing here writes the document — [registrar] is
     * still its only writer, and it drops the relay device before it removes the keys
     * (ADR-18).
     *
     * Both [tokenProvider] and [host] are needed before an enable run is offered: a run
     * without either would stop halfway. Their absence is not an error — a build with no
     * Firebase config has no token provider, and that must still let a paired phone out
     * ([teardownAvailable] stays true, because a revocation only needs the token the stored
     * document already carries).
     *
     * @param stored the persisted pairing for [serverKey], read on construction only.
     * @param tokenProvider the transport's device token, or null when there is none. Called
     *   once per enable run, after the host is prepared and its keys are read.
     * @param host the dashboard's own plugin, environment and gateway routes for this server,
     *   or null when the server key is not an address this app could reach.
     * @param sharesHostPairing whether another configured server uses this same pairing; true
     *   keeps the host's plugin on during a teardown (iOS #1178).
     * @param afterRestartWaits how long a run keeps re-reading the pairing while a freshly
     *   restarted gateway comes back. Injected so tests never sleep.
     */
    class Registrar(
        private val serverKey: String,
        private val stored: () -> PushPairing?,
        private val registrar: PushDeviceRegistrar,
        private val tokenProvider: (suspend () -> String?)? = null,
        private val host: PushHostPreparing? = null,
        private val sharesHostPairingSource: () -> Boolean = { false },
        private val afterRestartWaits: List<Duration> = listOf(2.seconds, 3.seconds, 5.seconds, 5.seconds),
    ) : HermesPushPairingSession {
        private val _state = MutableStateFlow(restored())

        override val state: StateFlow<PushPairingState> = _state.asStateFlow()

        /** Both halves have to be wired; an enable run that lacks either could not finish. */
        override val deviceRegistrationAvailable: Boolean =
            tokenProvider != null && host != null

        /** A stored pairing can always be revoked with the token it was registered under. */
        override val teardownAvailable: Boolean = true

        override val sharesHostPairing: Boolean
            get() = runCatching { sharesHostPairingSource() }.getOrDefault(false)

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
                HermesPushRun.Disable -> disable(emit)
            }
        }

        /**
         * The test notification for this server (iOS `HermexPushProvisioner.sendTestNotification`):
         * one sealed `reply` through the plugin's own `/notify` route, delegated to the registrar
         * that owns the stored keys. A throw from the store becomes
         * [PushRelayTestOutcome.Unreachable] rather than crashing Settings — the tap is a check,
         * not a run the screen has to recover from.
         */
        override suspend fun sendTestNotification(): PushRelayTestOutcome =
            runCatching { registrar.sendTestNotification(serverKey) }
                .getOrDefault(PushRelayTestOutcome.Unreachable)

        /**
         * Saves the preferences through the registrar that owns the pairing document, then
         * re-reads the document into [state] the way iOS sets `pairing = registrar.pairing(for:)`
         * after a write. A failed store read is reported as [PushPreferencesOutcome.Failed]
         * instead of taking Settings down; the journal on disk is what decides a retry.
         */
        override suspend fun updatePreferences(preferences: PushPreferences): PushPreferencesOutcome {
            val outcome = runCatching { registrar.updatePreferences(serverKey, preferences) }
                .getOrElse { PushPreferencesOutcome.Failed }
            reloadPairing()
            return outcome
        }

        /**
         * iOS `HermexPushProvisioner.reload()`: a pairing whose journal is still pending has
         * its stored preferences confirmed at the relay again. Nothing pending means no
         * relay call at all (the null answer), so a resume is free when the journal is clear.
         */
        override suspend fun syncPendingPreferences(): PushPreferencesOutcome? {
            val pending = stored() ?: return null
            if (!pending.preferencesNeedSync || pending.registeredToken.isNullOrBlank()) return null
            return updatePreferences(pending.preferences)
        }

        /** Refreshes [state] from the stored document after a preference write. */
        private fun reloadPairing() {
            val current = stored()
            _state.value = current
                ?.takeIf { it.registeredToken != null }
                ?.let(PushPairingState::Paired)
                ?: PushPairingState.Unpaired
        }

        /**
         * The enable run in the only order the machine allows: ask the host what it needs,
         * write only that, read the keys, mint the token, register. Each answer is emitted
         * where it lands, so the screen's steps follow the run instead of a spinner.
         *
         * The host read comes first on purpose: a host that is already set up is only paired
         * — no install, no restart interrupting work there — and a host that cannot be
         * reached or refuses the sign-in fails the run before a token is minted or anything
         * is stored (that stays [PushDeviceRegistrar.register]'s rule).
         */
        private suspend fun enable(emit: (PushPairingEvent) -> Unit) {
            val hostClient = host
            val mintToken = tokenProvider
            if (hostClient == null || mintToken == null) {
                emit(PushPairingEvent.DeviceTokenUnavailable)
                return
            }

            // A host that never answers is a refusal with no HTTP status; the screen renders
            // `PushHostState.UNREACHED` as "could not be reached", not as an HTTP code.
            val hostState = readHostState(hostClient)
            emit(PushPairingEvent.HostStateRead(hostState))

            val pairing = when (hostState) {
                // Already set up: the keys are in hand and only pairing is left.
                is PushHostState.Paired -> hostState.pairing

                PushHostState.RelayUnset, PushHostState.NotInstalled -> {
                    val plan = if (hostState == PushHostState.RelayUnset) {
                        PushHostPlan.RelayOnly
                    } else {
                        PushHostPlan.Full
                    }
                    if (!prepareHost(hostClient, plan, emit)) return
                    when (val read = readKeysAfterRestart(hostClient)) {
                        is PushPairingRead.Paired -> {
                            emit(PushPairingEvent.HostKeysRead(read.pairing))
                            read.pairing
                        }
                        else -> {
                            emitHostFailure(read, emit)
                            return
                        }
                    }
                }

                // Every other answer already put the machine in `Failed`; there is nothing
                // this run could do that the screen is not about to explain.
                PushHostState.NeedsDashboardRestart,
                PushHostState.Unusable,
                is PushHostState.Refused,
                -> return
            }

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

        /**
         * The way out (iOS `disable`): stop the host sending first, then drop this phone at
         * the relay and wipe its keys. The host goes first so a failure at either step
         * changes nothing the user has to unpick — they can simply try again.
         *
         * While another configured server shares the pairing, the plugin stays on for it and
         * only this entry's keys go. A build with no host client skips the same write: the
         * phone must still be able to come off.
         */
        private suspend fun disable(emit: (PushPairingEvent) -> Unit) {
            val current = _state.value as? PushPairingState.Disabling ?: return
            val hostClient = host
            if (current.step == PushDisableStep.Plugin) {
                when {
                    sharesHostPairing -> emit(PushPairingEvent.PluginDisableSkipped)
                    hostClient == null -> emit(PushPairingEvent.PluginDisableSkipped)
                    else -> {
                        val status = runCatching { hostClient.setPluginEnabled(false) }
                            .getOrDefault(PushHostState.UNREACHED)
                        if (status in 200..299) {
                            emit(PushPairingEvent.PluginDisabled)
                        } else {
                            emit(PushPairingEvent.HostStepFailed(step = null, status = status))
                            return
                        }
                    }
                }
            }

            when (val outcome = registrar.revoke(serverKey)) {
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

        /**
         * The host's own answer about its plugin, read before anything is written (iOS
         * `hostState`). The hub is read only for a 404 that says the route is not mounted:
         * with the plugin on disk, only restarting the dashboard on the host loads it, which
         * a gateway restart does not do and this phone cannot either (iOS #1178).
         */
        private suspend fun readHostState(hostClient: PushHostPreparing): PushHostState {
            val read = readPairingOnce(hostClient)
            val onDisk = if (read == PushPairingRead.RouteMissing(PushRouteMissing.NotMounted)) {
                runCatching { hostClient.pluginOnDisk() }.getOrNull()
            } else {
                null
            }
            return PushHostState.classify(read, onDisk)
        }

        /**
         * The host writes, in the order it needs them. The relay address goes first because
         * the pairing route answers 409 without one; the gateway restart goes last because
         * only a restart loads an installed plugin. A write that refuses ends the run at its
         * own step; nothing after it is attempted.
         *
         * A host that already names a relay (its env survived the plugin being disabled by a
         * teardown) keeps it: writing Hermex's default over it would send the next pairing to
         * a different relay, which then refuses this phone.
         */
        private suspend fun prepareHost(
            hostClient: PushHostPreparing,
            plan: PushHostPlan,
            emit: (PushPairingEvent) -> Unit,
        ): Boolean {
            val relayOnHost = plan == PushHostPlan.Full &&
                runCatching { hostClient.hasRelayAddress() }.getOrNull() == true
            if (relayOnHost) {
                emit(PushPairingEvent.RelayAddressSet)
            } else if (!write(emit, PushHostStep.RelayAddress, PushPairingEvent.RelayAddressSet) {
                    hostClient.setRelayAddress(PushHostApi.DEFAULT_RELAY_URL)
                }
            ) {
                return false
            }
            if (plan == PushHostPlan.RelayOnly) return true
            if (!write(emit, PushHostStep.Install, PushPairingEvent.PluginInstalled) {
                    hostClient.installPlugin()
                }
            ) {
                return false
            }
            if (!write(emit, PushHostStep.Enable, PushPairingEvent.PluginEnabled) {
                    hostClient.setPluginEnabled(true)
                }
            ) {
                return false
            }
            return write(emit, PushHostStep.Restart, PushPairingEvent.GatewayRestarted) {
                hostClient.restartGateway()
            }
        }

        private suspend fun write(
            emit: (PushPairingEvent) -> Unit,
            step: PushHostStep,
            done: PushPairingEvent,
            call: suspend () -> Int,
        ): Boolean {
            val status = runCatching { call() }.getOrDefault(PushHostState.UNREACHED)
            if (status in 200..299) {
                emit(done)
                return true
            }
            emit(PushPairingEvent.HostStepFailed(step, status))
            return false
        }

        /**
         * Reads the keys after a host restart. The restart drops the plugin's route for a
         * moment and the plugin reads its relay address at startup, so a missing route, a
         * 409 and an unreachable host are all retried (iOS `pairAfterRestart`). A route the
         * dashboard never mounted is not: a gateway restart cannot mount it (iOS #1178).
         */
        private suspend fun readKeysAfterRestart(hostClient: PushHostPreparing): PushPairingRead {
            var read = readPairingOnce(hostClient)
            for (wait in afterRestartWaits) {
                if (!isRestarting(read)) return read
                delay(wait)
                read = readPairingOnce(hostClient)
            }
            return read
        }

        private suspend fun readPairingOnce(hostClient: PushHostPreparing): PushPairingRead =
            runCatching { hostClient.readPairing() }
                .getOrElse { PushPairingRead.Refused(PushHostState.UNREACHED) }

        private fun isRestarting(read: PushPairingRead): Boolean = when (read) {
            // No answer, a proxy in front of a host that is down, or a route not yet mounted.
            is PushPairingRead.Refused ->
                read.status == PushHostState.UNREACHED || read.status == 404 ||
                    read.status == 502 || read.status == 503

            // The plugin is back but has not read its relay address yet.
            PushPairingRead.RelayUrlUnset -> true
            is PushPairingRead.RouteMissing -> read.reason == PushRouteMissing.PluginOff
            is PushPairingRead.Paired, PushPairingRead.Unusable -> false
        }

        private fun emitHostFailure(
            read: PushPairingRead,
            emit: (PushPairingEvent) -> Unit,
        ) {
            when (read) {
                is PushPairingRead.RouteMissing -> emit(PushPairingEvent.HostNotReady(read.reason))
                is PushPairingRead.Refused -> emit(PushPairingEvent.HostRefused(read.status))
                // The plugin is loaded but still names no relay after the write and a restart.
                PushPairingRead.RelayUrlUnset -> emit(PushPairingEvent.HostRefused(409))
                PushPairingRead.Unusable -> emit(PushPairingEvent.HostKeysMalformed)
                // Handled by the caller: a paired read is the run's success.
                is PushPairingRead.Paired -> Unit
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
         * @param host the dashboard's plugin, environment and gateway routes for this server;
         *   null when the server key is not a URL this app could address, so no run is offered.
         */
        fun forServer(
            serverKey: String,
            store: PushPairingStore?,
            registrar: () -> PushDeviceRegistrar,
            tokenProvider: (suspend () -> String?)? = null,
            host: PushHostPreparing? = null,
        ): HermesPushPairingSession {
            if (store == null) return Unavailable()
            return runCatching {
                Registrar(
                    serverKey = serverKey,
                    stored = { store.pairing(serverKey) },
                    registrar = registrar(),
                    tokenProvider = tokenProvider,
                    host = host,
                    sharesHostPairingSource = { store.sharesInstall(serverKey) },
                )
            }.getOrElse { Unavailable() }
        }
    }
}
