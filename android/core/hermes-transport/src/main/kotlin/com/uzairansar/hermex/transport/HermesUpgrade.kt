package com.uzairansar.hermex.transport

/**
 * How the gateway socket authenticates its upgrade (Hermex iOS `HermesREST.gatewayUpgrade`).
 *
 * A host with sign-in mints a single-use ticket and presents it as a subprotocol; an open
 * dashboard passes its page token as `?token=` and offers no subprotocol at all.
 */
sealed interface HermesUpgradePass {
    /** A single-use ticket from `POST /api/auth/ws-ticket` (or the Webapp's socket-ticket). */
    data class Ticket(val ticket: String) : HermesUpgradePass

    /** An open dashboard's page token, presented in the query string. */
    data class PageToken(val token: String) : HermesUpgradePass
}

object HermesUpgrade {
    const val SOCKET_PATH = "/api/ws"
    const val TICKET_PATH = "/api/auth/ws-ticket"
    const val WEBAPP_TICKET_PATH = "/api/webapp/socket-ticket"
    const val SUBPROTOCOL = "hermes-gateway-v1"
    const val TICKET_PREFIX = "hermes-gateway-ticket."

    /** The `ws`/`wss` URL for the gateway socket, carrying a page token when that is the pass. */
    fun gatewayUrl(baseUrl: String, pass: HermesUpgradePass): String {
        val base = baseUrl.trimEnd('/')
        val socket = base + SOCKET_PATH
        val secure = base.startsWith("https://", ignoreCase = true)
        val scheme = if (secure) "wss://" else "ws://"
        val host = socket.removePrefix("https://").removePrefix("http://")
        val url = scheme + host
        return when (pass) {
            is HermesUpgradePass.Ticket -> url
            is HermesUpgradePass.PageToken -> "$url?token=${encode(pass.token)}"
        }
    }

    /** Headers that must accompany the upgrade; empty for a page token. */
    fun gatewayHeaders(pass: HermesUpgradePass): Map<String, String> = when (pass) {
        is HermesUpgradePass.Ticket -> mapOf(
            "Sec-WebSocket-Protocol" to "$SUBPROTOCOL, $TICKET_PREFIX${pass.ticket}",
        )
        is HermesUpgradePass.PageToken -> emptyMap()
    }

    /** Where a signed-in host mints the socket ticket. */
    fun ticketPath(): String = TICKET_PATH

    /** Where a Webapp mints a gateway ticket bound to one profile (#1606). */
    fun webappTicketPath(profile: String): String =
        "$WEBAPP_TICKET_PATH?socket=gateway&profile=${encode(profile)}"

    private fun encode(value: String): String =
        java.net.URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
}
