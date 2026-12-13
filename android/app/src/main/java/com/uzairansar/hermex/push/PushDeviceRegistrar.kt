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
 */
class PushDeviceRegistrar(
    private val store: PushPairingStore,
    private val relay: PushRelayRegistering,
    private val identity: PushDeviceIdentity,
) {
    private val lock = Mutex()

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
                    return@withLock PushRevocationOutcome.Unusable
                }
                is PushRelayCall.Refused ->
                    if (call.status != 404) return@withLock PushRevocationOutcome.Refused(call.status)
            }
        }
        store.remove(serverKey)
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
        }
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
        val accepted = pairing.withRegisteredToken(token, identity.appInstanceId)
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
        fun create(secrets: SecretStore, client: OkHttpClient = OkHttpClient()): PushDeviceRegistrar =
            PushDeviceRegistrar(
                store = PushPairingStore(secrets),
                relay = OkHttpPushRelayClient(client),
                identity = PushDeviceIdentity.forThisBuild(
                    PushAppInstanceStore(secrets).appInstanceId(),
                ),
            )
    }
}
