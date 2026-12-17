package com.uzairansar.hermex.transport

/**
 * What a session relay's WebSocket close code means (iOS `BotFailure(closeCode:reason:)`, #1907).
 *
 * A relayed `hermes serve` / `hermes dashboard` accepts `/api/ws` and then closes it:
 *  - 4513 with a lasting reason is `.gatewayUnavailable` (not retried on its own; on a Profile's
 *    socket it can mean the Profile isn't served);
 *  - 4513 with a passing reason (`dial_failed`, `dial_refused`, `ticket_unavailable`,
 *    `gateway_starting`, `gateway_draining`) and every 4514 (the gateway's socket dropped under
 *    the relay) is `.transport`, so chats reconnect like any lost socket.
 */
enum class HermesRelayClose {
    /** A dropped socket the chat retries on its reconnect policy. */
    Transport,

    /** The relay can't reach its gateway; retrying at once would only fail again. */
    GatewayUnavailable,
}

object HermesCloseCodes {
    const val GATEWAY_UNAVAILABLE = 4513
    const val GATEWAY_DROPPED = 4514

    /** The reasons a relay's 4513 names when the gateway is merely starting, dialing or draining. */
    private val transientReasons = setOf(
        "dial_failed",
        "dial_refused",
        "ticket_unavailable",
        "gateway_starting",
        "gateway_draining",
    )

    /** Null for a close code that is not the relay's (a normal close or a proxy's). */
    fun map(code: Int, reason: String): HermesRelayClose? = when (code) {
        GATEWAY_UNAVAILABLE -> {
            // `gateway_unavailable: <reason>[:detail]` — iOS takes the text between the first and
            // second colon; a missing or unreadable reason counts as unavailable.
            val refusal = reason.substringAfter(':', reason).substringBefore(':').trim()
            if (refusal in transientReasons) HermesRelayClose.Transport else HermesRelayClose.GatewayUnavailable
        }

        GATEWAY_DROPPED -> HermesRelayClose.Transport
        else -> null
    }
}
