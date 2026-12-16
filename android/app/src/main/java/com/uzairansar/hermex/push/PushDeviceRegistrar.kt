package com.uzairansar.hermex.push

import com.uzairansar.hermex.data.secure.SecretStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient

/** What one `register` produced. Only [Registered] means the pairing was written. */
sealed interface PushRegistrationOutcome {
    /** The relay holds this device under [token] and the pairing was saved with it. */
    data class Registered(val token: String) : PushRegistrationOutcome

    /** The relay answered, but not with success; nothing was stored. */
    data class Refused(val status: Int) : PushRegistrationOutcome

    /** No answer at all; nothing was stored, the next launch or retry tries again. */
    data object Unreachable : PushRegistrationOutcome

    /** The pairing or the identity could not be put in a registration body; nothing was sent. */
    data object Unusable : PushRegistrationOutcome
}

/**
 * What one preference write produced (iOS `PushRegistrarError` cases from
 * `updatePreferences`). Only [Saved] means relay and stored pairing agree on the new values.
 */
sealed interface PushPreferencesOutcome {
    /** The relay accepted the new preferences and the pairing was saved without the marker. */
    data object Saved : PushPreferencesOutcome

    /**
     * The relay refused or could not be reached, and the old preferences were confirmed
     * again at the relay and restored in storage: nothing is pending.
     */
    data object Failed : PushPreferencesOutcome

    /**
     * Neither the change nor the rollback could be confirmed at the relay. The durable
     * `preferencesNeedSync` marker stays set so the next reload or refresh retries.
     */
    data object Unconfirmed : PushPreferencesOutcome

    /** The stored pairing vanished or its keys changed while the write was in flight. */
    data object PairingChanged : PushPreferencesOutcome
}

/** What one `revoke` produced. Only [Revoked] means the keys were removed. */
sealed interface PushRevocationOutcome {
    data object Revoked : PushRevocationOutcome

    /** The relay refused to drop the device, so the keys stay and the user can retry. */
    data class Refused(val status: Int) : PushRevocationOutcome

    /** The relay could not be reached, so the keys stay (iOS `disable` throws and changes nothing). */
    data object Unreachable : PushRevocationOutcome

    /** Nothing could be sent: the pairing has no device the relay could address. */
    data object Unusable : PushRevocationOutcome
}

/**
 * Owns this device's relay registration across every paired server (iOS `PushRegistrar`,
 * `Push/PushRegistrar.swift` in 2.2.0).
 *
 * One phone has one token but may be paired with several servers, each with its own install
 * at (possibly) its own relay, so every token change is reported to all of them. This is the
 * public surface issue #51's connection screen uses:
 *
 *  - [register] — the host just handed out a pairing and the transport has a token;
 *  - [refresh] — at launch, or after a token rotation: re-register everything;
 *  - [revoke] — the user turned push off for one server;
 *  - [forget] — that server is gone, so nothing may be left behind.
 *
 * Registration and teardown are serialized: a delayed refresh must never overwrite a newer
 * accepted token, and a teardown has to see every token before deciding which to keep
 * (iOS `registrationTail`).
 *
 * The relay keys a device by `(install, token)`, so re-registering the same token replaces
 * that device instead of adding one. That is what makes the launch refresh and a repeated
 * `register` call safe, and it is why nothing here de-duplicates before calling: a fresh
 * POST is how the app survives the relay dropping a device on its own.
 *
 * The device token is a parameter, not minted here: FCM lands with F8, and this slice must
 * not pretend a locally-made string is one. Callers pass `FirebaseMessaging.token`, or a
 * token the app received on launch.
 *
 * The foreground-service card's relay route lives in [activities]: the same pairing store
 * and relay, so a device refresh republishes the card's route and a teardown deletes it
 * (iOS `PushRegistrar.activities`, `Push/PushRegistrar.swift:76-78`).
 */
class PushDeviceRegistrar(
    private val store: PushPairingStore,
    private val relay: PushRelayRegistering,
    private val identity: PushDeviceIdentity,
    activityRelay: PushActivityRelaying? = relay as? PushActivityRelaying,
) {
    private val lock = Mutex()

    /**
     * The relay activity-token leg behind the foreground-service card (iOS
     * `PushActivityRegistrar`). [refresh], [revoke], [forget] and [updatePreferences] drive
     * it the way iOS `PushRegistrar` does; `StreamRecoveryService` registers the card's own
     * route here. A relay that cannot address the activity route leaves it inert.
     */
    val activities: PushActivityRegistrar = PushActivityRegistrar(
        relay = activityRelay ?: DisabledActivityRelay,
        pairing = { serverKey -> store.pairing(serverKey) },
    )

    /**
     * Registers [pairing] for [serverKey] under [token], then stores it.
     *
     * The pairing is saved only after the relay accepted, so a failed enable leaves nothing
     * behind (iOS `enable`). If the save itself fails after the relay accepted, the device is
     * dropped again: with no keys on disk nothing could ever revoke it.
     *
     * A token that is not the stored one is registered first and the previous one retired
     * afterwards, so a rotation never leaves the phone addressed by a dead token. A previous
     * token that belongs to a *different* app instance is not ours to revoke and is left.
     */
    suspend fun register(
        serverKey: String,
        pairing: PushPairing,
        token: String,
    ): PushRegistrationOutcome = lock.withLock {
        if (!isAddressable(pairing, token)) return@withLock PushRegistrationOutcome.Unusable
        val call = relay.registerDevice(token, identity, pairing)
        if (call !is PushRelayCall.Ok) return@withLock call.toRegistrationOutcome()

        saveAfterAccepting(serverKey, pairing, token)
        retire(pairing, serverKey, accepted = token)
        PushRegistrationOutcome.Registered(token)
    }

    /**
     * Re-registers every stored pairing under [token] — the launch refresh and the rotated
     * token path. The relay revokes a device on its own when the push provider reports a
     * token invalid, so a stored registration is never assumed to still hold.
     *
     * A server the relay refuses keeps its stored pairing untouched: the next launch tries
     * again, and wiping it would silently unpair a user over a transient error.
     *
     * @return one outcome per configured server, keyed the same way the store is.
     */
    suspend fun refresh(token: String): Map<String, PushRegistrationOutcome> = lock.withLock {
        store.all().mapValues { (serverKey, pairing) ->
            val call = relay.registerDevice(token, identity, pairing)
            if (call !is PushRelayCall.Ok) return@mapValues call.toRegistrationOutcome()

            saveAfterAccepting(serverKey, pairing, token)
            retire(pairing, serverKey, accepted = token)
            // iOS `reregisterAllPairings` (PushRegistrar.swift:392): a device refresh
            // republishes every card route, because the relay keys the route by this token.
            activities.refresh(republish = true)
            PushRegistrationOutcome.Registered(token)
        }
    }

    /**
     * Removes this device from the relay, then wipes the keys (iOS `disable`). The relay call
     * comes first on purpose: dropping the install key while the relay still holds the
     * device would leave a phone that keeps buzzing with no way left to address it.
     *
     * A refusal or an unreachable relay changes nothing, so the caller can retry. A device
     * another entry for this host still holds is left registered (#1178 on iOS).
     */
    suspend fun revoke(serverKey: String): PushRevocationOutcome = lock.withLock {
        val pairing = store.pairing(serverKey) ?: return@withLock PushRevocationOutcome.Revoked
        val token = pairing.registeredToken
        if (!token.isNullOrBlank() && !heldByAnotherEntry(serverKey, pairing, token)) {
            when (val call = relay.deleteDevice(token, pairing)) {
                PushRelayCall.Ok -> Unit
                PushRelayCall.Unreachable -> return@withLock PushRevocationOutcome.Unreachable
                PushRelayCall.UnusableRequest -> {
                    // Nothing the relay could ever address: the keys are the only thing left.
                    store.remove(serverKey)
                    activities.forget(serverKey)
                    return@withLock PushRevocationOutcome.Unusable
                }
                is PushRelayCall.Refused ->
                    if (call.status != 404) return@withLock PushRevocationOutcome.Refused(call.status)
            }
        }
        store.remove(serverKey)
        // iOS `disable` (PushRegistrar.swift:194): the card's relay route goes with the keys.
        activities.forget(serverKey)
        PushRevocationOutcome.Revoked
    }

    /**
     * Teardown for a connection or server the user removed (iOS `forget`). Unlike [revoke]
     * this never fails: the keys go whether or not the relay could be told, because the user
     * has already thrown the connection away and an unreachable relay must not leave
     * credentials behind. A device another entry for the same install still holds stays.
     */
    suspend fun forget(serverKey: String) {
        lock.withLock {
            val pairing = store.pairing(serverKey)
            val token = pairing?.registeredToken
            if (pairing != null && !token.isNullOrBlank() &&
                !heldByAnotherEntry(serverKey, pairing, token)
            ) {
                runCatching { relay.deleteDevice(token, pairing) }
            }
            store.remove(serverKey)
            activities.forget(serverKey)
        }
    }

    /**
     * Changes the stored pairing's preferences at the relay (iOS
     * `PushRegistrar.updatePreferences`, `Push/PushRegistrar.swift:263-309`).
     *
     * The stored pairing is the journal: [PushPreferencesJournal.pending] writes the old
     * values with `preferencesNeedSync` set before the relay is asked, and the marker is
     * cleared only once relay and document agree. A relay that refuses or cannot be reached
     * is rolled back by re-registering the old values; when even that cannot be confirmed
     * the marker stays set ([PushPreferencesOutcome.Unconfirmed]) so the next refresh or
     * settings reload retries, never trusting stale values as confirmed.
     */
    suspend fun updatePreferences(
        serverKey: String,
        preferences: PushPreferences,
    ): PushPreferencesOutcome = lock.withLock {
        val original = store.pairing(serverKey)
            ?: return@withLock PushPreferencesOutcome.PairingChanged
        val token = original.registeredToken?.takeIf { it.isNotBlank() }
            ?: return@withLock PushPreferencesOutcome.PairingChanged

        // Journal uncertainty first. If secure storage is unavailable, do not change the
        // relay; if the process ends later, reload can still reconcile.
        runCatching { store.save(serverKey, PushPreferencesJournal.pending(original)) }
            .getOrElse { return@withLock PushPreferencesOutcome.Failed }

        val accepted = PushPreferencesJournal.accepted(original, preferences)
        val call = relay.registerDevice(token, identity, accepted)
        if (call is PushRelayCall.Ok) {
            if (!isStillPaired(serverKey, original)) {
                retire(token, original, serverKey)
                return@withLock PushPreferencesOutcome.PairingChanged
            }
            if (runCatching { store.save(serverKey, accepted) }.isSuccess) {
                // iOS `updatePreferences` (PushRegistrar.swift:307): preferences do not move
                // a live card's route, but a refresh reconciles anything pending.
                activities.refresh()
                return@withLock PushPreferencesOutcome.Saved
            }
        }

        // Failure: even a transport failure may have reached the relay. Confirm the rollback
        // before clearing the durable marker.
        if (!isStillPaired(serverKey, original)) {
            retire(token, original, serverKey)
            return@withLock PushPreferencesOutcome.PairingChanged
        }
        val restored = PushPreferencesJournal.restored(original)
        val rollbackConfirmed = runCatching {
            val rollback = relay.registerDevice(token, identity, restored)
            if (rollback !is PushRelayCall.Ok) return@runCatching false
            if (!isStillPaired(serverKey, original)) return@runCatching false
            store.save(serverKey, restored)
            true
        }.getOrDefault(false)
        if (!rollbackConfirmed) {
            if (!isStillPaired(serverKey, original)) {
                retire(token, original, serverKey)
                return@withLock PushPreferencesOutcome.PairingChanged
            }
            return@withLock PushPreferencesOutcome.Unconfirmed
        }
        PushPreferencesOutcome.Failed
    }

    /**
     * Sends the Settings test notification for [serverKey]'s stored pairing (iOS
     * `PushRelayClient.sendTestNotification`, reached from `HermexPushProvisioner`). The
     * screen asks the session, the session asks here, and only here are the stored keys used
     * for anything but registration — the relay call carries the install key in its path and
     * nothing is logged. No pairing, or one the relay could not address, is
     * [PushRelayTestOutcome.UnusablePairing]: nothing was sent.
     */
    suspend fun sendTestNotification(serverKey: String): PushRelayTestOutcome = lock.withLock {
        val pairing = store.pairing(serverKey)
            ?: return@withLock PushRelayTestOutcome.UnusablePairing
        if (!pairing.isUsable) return@withLock PushRelayTestOutcome.UnusablePairing
        relay.sendTestNotification(pairing)
    }

    /** Drops the device the relay just accepted if its keys could not be written. */
    private suspend fun saveAfterAccepting(serverKey: String, pairing: PushPairing, token: String) {
        // The relay just accepted this pairing's stored preferences, so a pending journal
        // marker is confirmed and cleared (iOS `reregisterAllPairings`, lines 383-392).
        val accepted = PushPreferencesJournal.confirmed(
            pairing.withRegisteredToken(token, identity.appInstanceId),
        )
        try {
            store.save(serverKey, accepted)
        } catch (error: Throwable) {
            runCatching { relay.deleteDevice(token, pairing) }
            throw error
        }
    }

    /**
     * Deletes the token this installation was registered with before [accepted], if it is
     * still nobody else's: a token another entry for the same install holds would be silenced
     * by deleting it, and one minted under a previous app instance is not this install's to
     * revoke.
     */
    private suspend fun retire(pairing: PushPairing, serverKey: String, accepted: String) {
        val previous = pairing.registeredToken?.takeIf { it != accepted && it.isNotBlank() } ?: return
        if (pairing.registeredInstanceId != null &&
            pairing.registeredInstanceId != identity.appInstanceId
        ) {
            return
        }
        if (heldByAnotherEntry(serverKey, pairing, previous)) return
        runCatching { relay.deleteDevice(previous, pairing) }
    }

    /**
     * Whether the stored pairing is still the one this write started from. A key change made
     * outside the queue (a re-enable after the user removed the server) must not be written
     * over with a snapshot from the old install (iOS `isStillPaired`).
     */
    private fun isStillPaired(serverKey: String, pairing: PushPairing): Boolean {
        val stored = store.pairing(serverKey) ?: return false
        return stored.installKey == pairing.installKey &&
            stored.relayUrl == pairing.relayUrl &&
            stored.previewKey == pairing.previewKey
    }

    /**
     * Undoes a device write whose pairing left [serverKey] while it was in flight, unless
     * another entry for the host still holds that registration (iOS `retire(token:of:removedFrom:)`).
     */
    private suspend fun retire(token: String, pairing: PushPairing, serverKey: String) {
        if (heldByAnotherEntry(serverKey, pairing, token)) return
        runCatching { relay.deleteDevice(token, pairing) }
    }

    /** Whether this pairing and token could become a request the relay can address at all. */
    private fun isAddressable(pairing: PushPairing, token: String): Boolean =
        token.isNotBlank() && identity.isWellFormed && pairing.isUsable &&
            PushRelayDeviceApi.devicesUrl(pairing.relayUrl, pairing.installKey) != null

    /** Whether another stored entry for the same install at the same relay holds [token]. */
    private fun heldByAnotherEntry(serverKey: String, pairing: PushPairing, token: String): Boolean =
        store.all().any { (other, stored) ->
            other != serverKey && stored.sharesInstallWith(pairing) && stored.registeredToken == token
        }

    private fun PushRelayCall.toRegistrationOutcome(): PushRegistrationOutcome = when (this) {
        PushRelayCall.Ok -> error("A successful call is not a failure outcome.")
        PushRelayCall.UnusableRequest -> PushRegistrationOutcome.Unusable
        PushRelayCall.Unreachable -> PushRegistrationOutcome.Unreachable
        is PushRelayCall.Refused -> PushRegistrationOutcome.Refused(status)
    }

    companion object {
        /**
         * The production wiring for issue #51: the same [SecretStore] the pairing uses, so
         * both the app instance id and the install key are Keystore-encrypted, and the app's
         * OkHttp client.
         */
        fun create(secrets: SecretStore, client: OkHttpClient = OkHttpClient()): PushDeviceRegistrar {
            val store = PushPairingStore(secrets)
            val relay = OkHttpPushRelayClient(client)
            return PushDeviceRegistrar(
                store = store,
                relay = relay,
                identity = PushDeviceIdentity.forThisBuild(
                    PushAppInstanceStore(secrets).appInstanceId(),
                ),
                activityRelay = relay,
            )
        }
    }
}
