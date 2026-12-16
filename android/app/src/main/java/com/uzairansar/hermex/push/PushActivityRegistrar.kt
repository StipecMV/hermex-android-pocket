package com.uzairansar.hermex.push

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Serializes activity PUT/DELETE calls, including retirement during an in-flight PUT
 * (iOS `PushActivityRegistrar` in `Push/PushRegistrar.swift`, 2.2.0). An old owner's
 * cleanup completes before a new owner can register the same session, so a retry of an
 * old DELETE can never revoke the replacement's token.
 *
 * The relay keys an activity route by `(relay, install, device token, session)`. Several
 * configured servers can share that route (#1178 on iOS), which is why cleanup compares
 * the route and not the configured server.
 *
 * Android's token: iOS mints an ActivityKit push token per Live Activity (`pushToken`) and
 * registers that. Android has no per-card push token — the only token the relay can
 * address on FCM is the device's registration token — so [registerCard] takes the card's
 * activity token from the stored pairing's `registeredToken`. The wire shape and the
 * lifecycle are the iOS ones; the token's source is the platform difference.
 */
class PushActivityRegistrar(
    private val relay: PushActivityRelaying,
    private val pairing: (String) -> PushPairing?,
) {
    private data class Desired(val serverKey: String, val sessionID: String, val token: String)

    private data class Route(
        val relayUrl: String,
        val installKey: String,
        val deviceToken: String,
        val sessionID: String,
    ) {
        constructor(pairing: PushPairing, deviceToken: String, sessionID: String) :
            this(pairing.relayUrl, pairing.installKey, deviceToken, sessionID)
    }

    private data class Registered(
        val desired: Desired,
        val pairing: PushPairing,
        val deviceToken: String,
        val confirmed: Boolean = true,
    ) {
        val route: Route get() = Route(pairing, deviceToken, desired.sessionID)
    }

    private val stateLock = Any()
    private val gate = Mutex()
    private val desired = linkedMapOf<String, Desired>()
    private val registered = linkedMapOf<String, Registered>()

    /**
     * Whether [owner]'s route is confirmed at the relay for the pairing it was registered
     * under. False once the pairing changed, the token rotated, or the PUT never succeeded.
     */
    fun isRegistered(owner: String): Boolean {
        val record: Registered
        synchronized(stateLock) {
            record = registered[owner] ?: return false
            if (!record.confirmed || desired[owner] != record.desired) return false
        }
        return storedPairing(record.desired.serverKey)?.hasSameRegistration(record.pairing) == true
    }

    /**
     * Registers [token] for [owner]'s [sessionID] at the relay under [serverKey]'s pairing
     * (iOS `PushActivityRegistrar.register(owner:server:sessionID:token:)`). A token
     * rotation is another call with the same owner: the old route is deleted before the new
     * one is put.
     */
    suspend fun register(owner: String, serverKey: String, sessionID: String, token: String) {
        synchronized(stateLock) { desired[owner] = Desired(serverKey, sessionID, token) }
        gate.withLock { reconcile(owner, republish = false) }
    }

    /**
     * [register] for the foreground-service card. The card's activity token is the stored
     * pairing's FCM registration token, resolved at PUT time (an empty token here means
     * "the pairing's token"); without a registered device nothing is sent and the owner is
     * simply not registered.
     */
    suspend fun registerCard(owner: String, serverKey: String, sessionID: String) {
        register(owner, serverKey, sessionID, token = "")
    }

    /**
     * Ends [owner]'s card and deletes its relay route (iOS
     * `PushActivityRegistrar.retire(owner:server:sessionID:)`). [serverKey] and [sessionID]
     * let an activity the process never saw a token for still delete the route it left
     * behind.
     */
    suspend fun retire(owner: String, serverKey: String? = null, sessionID: String? = null) {
        synchronized(stateLock) {
            desired.remove(owner)
            // A persisted activity may end before this process ever saw its token.
            if (registered[owner] == null && serverKey != null && sessionID != null) {
                val keys = storedPairing(serverKey)
                val device = keys?.registeredToken
                if (keys != null && device != null &&
                    registered.values.none { it.route == Route(keys, device, sessionID) }
                ) {
                    registered[owner] = Registered(
                        desired = Desired(serverKey, sessionID, token = ""),
                        pairing = keys,
                        deviceToken = device,
                    )
                }
            }
        }
        gate.withLock { reconcile(owner, republish = false) }
    }

    /**
     * Drops every card route held under [serverKey] (iOS
     * `PushActivityRegistrar.forget(server:)`): called by the device teardown so a
     * removed connection leaves no activity route behind.
     */
    suspend fun forget(serverKey: String) {
        val owners: List<String>
        synchronized(stateLock) {
            owners = (
                desired.filterValues { it.serverKey == serverKey }.keys +
                    registered.filterValues { it.desired.serverKey == serverKey }.keys
                ).toList()
            owners.forEach { desired.remove(it) }
        }
        owners.forEach { owner -> gate.withLock { reconcile(owner, republish = false) } }
    }

    /**
     * Reconciles every card route with the stored pairings. [republish] re-PUTs a route
     * whose pairing still matches — what a device token refresh needs, since the relay
     * keys the route by that token too (iOS `refresh(republish:)`).
     */
    suspend fun refresh(republish: Boolean = false) {
        val owners: List<String>
        synchronized(stateLock) {
            owners = LinkedHashSet<String>().apply {
                addAll(desired.keys)
                addAll(registered.keys)
            }.toList()
        }
        owners.forEach { owner -> gate.withLock { reconcile(owner, republish = republish) } }
    }

    private fun storedPairing(serverKey: String): PushPairing? =
        runCatching { pairing(serverKey) }.getOrNull()

    private fun nextRoute(owner: String): Triple<Desired, PushPairing, String>? {
        val want = synchronized(stateLock) { desired[owner] } ?: return null
        val keys = storedPairing(want.serverKey) ?: return null
        val device = keys.registeredToken ?: return null
        return Triple(want, keys, device)
    }

    private suspend fun reconcile(owner: String, republish: Boolean) {
        // Failed retirement must block a replacement on that route; otherwise a retry of
        // the old DELETE could revoke the replacement's token.
        val pending = nextRoute(owner)
        if (pending != null) {
            val (want, keys, device) = pending
            val route = Route(keys, device, want.sessionID)
            val stale = synchronized(stateLock) {
                registered.entries
                    .filter { (other, old) -> other != owner && desired[other] == null && old.route == route }
                    .map { it.key to it.value }
            }
            for ((other, old) in stale) {
                val call = relay.deleteActivity(old.desired.sessionID, old.deviceToken, old.pairing)
                if (call !is PushRelayCall.Ok) return
                synchronized(stateLock) { if (registered[other] === old) registered.remove(other) }
            }
        }

        val old = synchronized(stateLock) { registered[owner] }
        if (old != null) {
            val unchanged = synchronized(stateLock) { desired[owner] == old.desired } &&
                storedPairing(old.desired.serverKey)?.hasSameRegistration(old.pairing) == true
            if (unchanged) {
                if (!republish && old.confirmed) return
                synchronized(stateLock) {
                    if (registered[owner] === old) registered[owner] = old.copy(confirmed = false)
                }
            } else {
                val superseded = synchronized(stateLock) {
                    desired[owner] == null &&
                        registered.any { (other, record) -> other != owner && record.route == old.route }
                }
                if (superseded) {
                    // A newer card's PUT, settled while this cleanup waited in line, replaced
                    // the route; a DELETE now would revoke it. A failed PUT leaves no receipt,
                    // so the finished card's route is still deleted.
                    synchronized(stateLock) { if (registered[owner] === old) registered.remove(owner) }
                } else {
                    val call = relay.deleteActivity(old.desired.sessionID, old.deviceToken, old.pairing)
                    if (call !is PushRelayCall.Ok) return // Keep the receipt so a refresh can retry cleanup.
                    synchronized(stateLock) { if (registered[owner] === old) registered.remove(owner) }
                }
            }
        }

        val target = nextRoute(owner) ?: return
        val (want, keys, device) = target
        val token = want.token.ifBlank { device }
        val call = relay.registerActivity(token, want.sessionID, device, keys)
        if (call !is PushRelayCall.Ok) return // No confirmed registration means nothing claims it.
        synchronized(stateLock) {
            registered[owner] = Registered(desired = want, pairing = keys, deviceToken = device)
        }
        val stale = synchronized(stateLock) {
            desired[owner] != want || storedPairing(want.serverKey)?.hasSameRegistration(keys) != true
        }
        if (stale) {
            // No later queued PUT can run until this stale registration is removed.
            if (relay.deleteActivity(want.sessionID, device, keys) is PushRelayCall.Ok) {
                synchronized(stateLock) {
                    if (registered[owner]?.desired == want) registered.remove(owner)
                }
            }
        }
    }
}

/**
 * The activity leg for a registrar built without a transport that can serve it (a test
 * double that only knows device calls, or a build with no relay client): every call is
 * refused without touching the network, so nothing is ever claimed as registered.
 */
internal object DisabledActivityRelay : PushActivityRelaying {
    override suspend fun registerActivity(
        token: String,
        sessionID: String,
        deviceToken: String,
        pairing: PushPairing,
    ): PushRelayCall = PushRelayCall.UnusableRequest

    override suspend fun deleteActivity(
        sessionID: String,
        deviceToken: String,
        pairing: PushPairing,
    ): PushRelayCall = PushRelayCall.UnusableRequest
}
