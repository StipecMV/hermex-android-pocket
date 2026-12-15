package com.uzairansar.hermex.push

import android.content.Context

/**
 * The two callbacks a push transport can make, as one object so the service and its tests
 * agree on the contract. [RelayMessagingIntake] is the only production implementation.
 */
interface RelayMessagingEndpoint {
    /** One relay payload arrived, as the transport's `data` map verbatim. */
    fun onMessageReceived(data: Map<String, String>): RelayPushIntakeDecision

    /** The transport minted a new device token; report it to every paired server. */
    suspend fun onNewToken(token: String): RelayPushTokenDecision
}

/**
 * The seam between a push transport and [RelayPushIntake].
 *
 * [RelayMessagingService] (the `FirebaseMessagingService` in `push/`) is the Android transport
 * that calls this: it hands `RemoteMessage.data` to [onMessageReceived] and the value of
 * `onNewToken(String)` to [onNewToken]. The service adds only the Firebase lifecycle — the
 * decision path stays here, Android-free apart from the [create] wiring, so it can be asserted
 * on the JVM with no Firebase and no device.
 *
 * A build without `google-services.json` never initialises Firebase, so the service returns
 * before calling in; see [RelayMessagingCallbacks] for that guard.
 */
class RelayMessagingIntake(
    private val intake: RelayPushIntake,
    private val tokenRefresh: RelayPushTokenRefresh,
) : RelayMessagingEndpoint {
    /**
     * One relay payload arrived. The map is the relay's `data` map verbatim; [RelayPushIntake]
     * decides whether it becomes a notification, so this method never throws on a malformed
     * payload and posts at most once.
     */
    override fun onMessageReceived(data: Map<String, String>): RelayPushIntakeDecision =
        intake.receive(data)

    /**
     * The transport minted a new device token (first launch, or a rotation). Tokens are never
     * made here: the value comes from the transport and goes straight to the registrar, which
     * reports it to every paired server (the relay revokes a device on its own when the push
     * provider says a token is invalid, so a stored registration is never assumed to still
     * hold).
     */
    override suspend fun onNewToken(token: String): RelayPushTokenDecision {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) return RelayPushTokenDecision.IgnoredBlankToken
        val outcomes = runCatching { tokenRefresh.refresh(trimmed) }.getOrNull()
            ?: return RelayPushTokenDecision.Failed
        return RelayPushTokenDecision.Forwarded(outcomes)
    }

    companion object {
        /**
         * Production wiring for [RelayMessagingService]: the stored pairings, the real
         * Android notification sink, and the shared [PushDeviceRegistrar].
         *
         * The registrar is the same instance the connection screen uses, so a token refresh
         * and a user-initiated enable are serialized by the same lock.
         */
        fun create(
            context: Context,
            store: PushPairingStore,
            registrar: PushDeviceRegistrar,
            activeServerKey: () -> String? = { null },
        ): RelayMessagingIntake {
            val sink = AndroidRelayPushNotificationSink(
                context = context,
                pairings = { store.all() },
                activeServerKey = activeServerKey,
            )
            return RelayMessagingIntake(
                intake = RelayPushIntake(
                    lookup = RelayPushPairingLookup.of({ store.all() }, activeServerKey),
                    sink = RelayPushNotificationSink { data -> sink.post(data) },
                    activeServerKey = activeServerKey,
                    presenceViewer = { PushPresence.shared.viewer },
                ),
                tokenRefresh = registrar.asRelayPushTokenRefresh(),
            )
        }
    }
}

/** What one token refresh produced; nothing here carries a token in its `toString`. */
sealed interface RelayPushTokenDecision {
    /** Every stored pairing was offered the token; the per-server outcomes are the relay's. */
    data class Forwarded(
        val outcomes: Map<String, PushRegistrationOutcome>,
    ) : RelayPushTokenDecision

    /** The transport handed over an empty value; nothing was sent. */
    data object IgnoredBlankToken : RelayPushTokenDecision

    /** The registrar could not be reached or threw; the next launch retries. */
    data object Failed : RelayPushTokenDecision
}

/**
 * The token half of the seam, as an interface so a test can count calls without a network,
 * a keystore or [PushDeviceRegistrar]'s OkHttp client.
 */
fun interface RelayPushTokenRefresh {
    suspend fun refresh(token: String): Map<String, PushRegistrationOutcome>
}

/** The real registrar, adapted: one rotated token is re-registered for every stored pairing. */
fun PushDeviceRegistrar.asRelayPushTokenRefresh(): RelayPushTokenRefresh =
    RelayPushTokenRefresh { token -> refresh(token) }
