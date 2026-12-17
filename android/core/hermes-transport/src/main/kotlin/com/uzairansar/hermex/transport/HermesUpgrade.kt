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

    /** iOS `HermesGateway.silenceDeadline`: the first frame of a shared or Webapp socket gets 45 s. */
    const val SILENCE_DEADLINE_MILLIS = 45_000L

    /** iOS `HermesGateway.relaySettleDeadline`: a relayed host may spend 60 s + 10 s dial before `gateway.ready`. */
    const val RELAY_SETTLE_DEADLINE_MILLIS = 75_000L

    /**
     * Whether a Profile's ticket names the Profile (iOS `HermesConnection.gatewayUpgrade(profile:)`):
     * a Webapp binds its ticket to the Profile (`/api/webapp/socket-ticket`); a relayed host
     * (`session_relay`) has no such route and takes the plain `/api/auth/ws-ticket` instead. A
     * shared socket (no Profile) always takes the plain ticket.
     */
    fun usesProfileTicket(profile: String?, relaysSessions: Boolean): Boolean =
        profile != null && !relaysSessions

    /**
     * The Profile a relayed host's `/api/ws?profile=` carries (`SessionRelay._home_for`); nil for a
     * Webapp socket, whose ticket already names the Profile (iOS `relayedProfile`).
     */
    fun relayedProfile(profile: String?, relaysSessions: Boolean): String? =
        if (relaysSessions) profile else null

    /** The ticket route a Profile's socket mints (iOS `HermesREST.profileTicket` vs `.ticket`). */
    fun ticketRoute(profile: String?, relaysSessions: Boolean): HermesTicketRoute =
        if (usesProfileTicket(profile, relaysSessions)) HermesTicketRoute.WebappTicket(profile!!)
        else HermesTicketRoute.WsTicket

    /** The first-frame deadline a host's socket gets (iOS `relaySettleDeadline` vs `silenceDeadline`). */
    fun readyDeadlineMillis(relaysSessions: Boolean): Long =
        if (relaysSessions) RELAY_SETTLE_DEADLINE_MILLIS else SILENCE_DEADLINE_MILLIS

    /** A bot's own desktop stream (iOS `HermesREST.screenUpgrade`, `HermesREST.swift:861-869`). */
    const val SCREEN_PATH = "/api/display/ws"

    /** hermex-screen's stream (iOS `HermesREST.screenPluginUpgrade`, `HermesREST.swift:872-882`). */
    const val SCREEN_PLUGIN_PATH = "/api/plugins/hermex-screen/stream"

    /** The query key a bot's stream ticket rides as (iOS `display_ticket`, not `ticket`). */
    const val SCREEN_TICKET_PARAM = "display_ticket"

    /** The plugin's stream ticket, which names the viewer (iOS `stream_ticket`). */
    const val SCREEN_STREAM_TICKET_PARAM = "stream_ticket"

    /** The page-token key a plugin socket rides as, as for a Kanban socket (iOS `token`). */
    const val PAGE_TOKEN_PARAM = "token"

    /** The single-use ticket key a plugin socket rides as, as for a Kanban socket (iOS `ticket`). */
    const val PLUGIN_TICKET_PARAM = "ticket"

    /** The `ws`/`wss` URL for a bot desktop's stream, carrying its single-use ticket. */
    fun screenUrl(baseUrl: String, ticket: String): String =
        websocketUrl(baseUrl.trimEnd('/') + SCREEN_PATH) + "?" + SCREEN_TICKET_PARAM + "=" + encode(ticket)

    /**
     * The `ws`/`wss` URL for hermex-screen's stream: the dashboard's own pass as `?ticket=` or
     * `?token=`, and the plugin's ticket as `?stream_ticket=`, in that order — the same pair a
     * Kanban socket presents, as iOS builds it (`HermesREST.swift:874-880`).
     */
    fun screenPluginUrl(baseUrl: String, pass: HermesUpgradePass, streamTicket: String): String {
        val credential = when (pass) {
            is HermesUpgradePass.Ticket -> PLUGIN_TICKET_PARAM + "=" + encode(pass.ticket)
            is HermesUpgradePass.PageToken -> PAGE_TOKEN_PARAM + "=" + encode(pass.token)
        }
        return websocketUrl(baseUrl.trimEnd('/') + SCREEN_PLUGIN_PATH) +
            "?" + credential + "&" + SCREEN_STREAM_TICKET_PARAM + "=" + encode(streamTicket)
    }

    private fun websocketUrl(httpUrl: String): String {
        val secure = httpUrl.startsWith("https://", ignoreCase = true)
        return (if (secure) "wss://" else "ws://") +
            httpUrl.removePrefix("https://").removePrefix("http://")
    }

    /**
     * The `ws`/`wss` URL for the gateway socket, carrying a page token when that is the pass and
     * the Profile when a relayed host binds the socket by URL (iOS `HermesREST.gatewayUpgrade`,
     * #1907): `/api/ws?profile=<p>`, or `?token=<t>&profile=<p>` for an open dashboard.
     */
    fun gatewayUrl(baseUrl: String, pass: HermesUpgradePass, profile: String? = null): String {
        val base = baseUrl.trimEnd('/')
        val socket = base + SOCKET_PATH
        val secure = base.startsWith("https://", ignoreCase = true)
        val scheme = if (secure) "wss://" else "ws://"
        val host = socket.removePrefix("https://").removePrefix("http://")
        val url = scheme + host
        val query = buildList {
            if (pass is HermesUpgradePass.PageToken) add("token=${encode(pass.token)}")
            if (profile != null) add("profile=${encode(profile)}")
        }
        return if (query.isEmpty()) url else "$url?${query.joinToString("&")}"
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
