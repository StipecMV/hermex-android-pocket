package com.uzairansar.hermex.push

/**
 * What one transport callback did. Every callback reports one of these instead of returning
 * nothing, so the service can be read as "ask, then ignore the answer" and a test can assert
 * that a config-less build did nothing rather than guessing from silence.
 */
sealed interface RelayMessagingCallbackOutcome {
    /** A payload reached the intake; [decision] says whether a banner was drawn. */
    data class MessageReceived(val decision: RelayPushIntakeDecision) : RelayMessagingCallbackOutcome

    /** A token reached the registrar; [decision] says which pairings were offered it. */
    data class TokenReceived(val decision: RelayPushTokenDecision) : RelayMessagingCallbackOutcome

    /**
     * This build has no Firebase app (no `google-services.json`) or no container to read the
     * pairings from. The callback did nothing — no notification, no network, no crash.
     */
    data object TransportUnavailable : RelayMessagingCallbackOutcome

    /** The callback threw somewhere the intake's own guards do not cover. Nothing is claimed. */
    data object Failed : RelayMessagingCallbackOutcome
}

/**
 * The body of [RelayMessagingService]: the two guards a messaging callback needs, kept off the
 * vendor class so they can be asserted on the JVM.
 *
 * A Firebase build without `google-services.json` (every clone that has not materialised the
 * CI secret, and every local test run) has no default `FirebaseApp`. FCM may still bind the
 * service in that state, and reading the container or the secure store from a service that
 * cannot do anything useful would risk a crash in a process the user did not open. So both
 * callbacks first ask [ready]; a false answer ends the callback with
 * [RelayMessagingCallbackOutcome.TransportUnavailable].
 *
 * The intake is built per callback from [endpoint], never retained: the container owns the one
 * secure store (ADR-18), and a service may be the first thing to run after a process restart,
 * so a cached object could be older than the pairing document it reads.
 */
class RelayMessagingCallbacks(
    private val ready: () -> Boolean,
    private val endpoint: () -> RelayMessagingEndpoint?,
) {
    /** One FCM `data` message. Never throws; a throw becomes [RelayMessagingCallbackOutcome.Failed]. */
    fun onMessageReceived(data: Map<String, String>): RelayMessagingCallbackOutcome {
        val messaging = messagingOrNull() ?: return RelayMessagingCallbackOutcome.TransportUnavailable
        val decision = runCatching { messaging.onMessageReceived(data) }.getOrNull()
            ?: return RelayMessagingCallbackOutcome.Failed
        return RelayMessagingCallbackOutcome.MessageReceived(decision)
    }

    /** One minted token. Never throws; a throw becomes [RelayMessagingCallbackOutcome.Failed]. */
    suspend fun onNewToken(token: String): RelayMessagingCallbackOutcome {
        val messaging = messagingOrNull() ?: return RelayMessagingCallbackOutcome.TransportUnavailable
        val decision = runCatching { messaging.onNewToken(token) }.getOrNull()
            ?: return RelayMessagingCallbackOutcome.Failed
        return RelayMessagingCallbackOutcome.TokenReceived(decision)
    }

    /**
     * The transport and the app container, or null. [ready] itself is guarded: a build whose
     * Firebase classes are on the classpath but whose initialisation failed must not turn that
     * failure into a crash on the FCM thread.
     */
    private fun messagingOrNull(): RelayMessagingEndpoint? {
        if (runCatching { ready() }.getOrDefault(false).not()) return null
        return runCatching { endpoint() }.getOrNull()
    }
}
