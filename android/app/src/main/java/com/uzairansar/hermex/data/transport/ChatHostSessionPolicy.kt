package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.core.model.ServerKind

/**
 * Which chat transport a server gets: the `/api/ws` gateway on a Hermes dashboard, the SSE
 * stream on a hermes-webui (#158).
 *
 * iOS makes the same call from the credential a connection holds — a dashboard signs in and
 * mints a ws-ticket, a webui keeps the older HTTP stream (`HermesConnection.gatewayUpgrade` is
 * only ever reached through the dashboard path). Android only knows the kind once the Add Server
 * probe has run, so [forKind] is the single place that turns that knowledge into a decision:
 * anything that is not a confirmed dashboard stays on SSE, including a host nobody has
 * classified yet.
 */
object ChatHostSessionPolicy {
    /**
     * The socket path is on for this build. Kept as one constant so a release can still turn the
     * whole path off without touching a screen: the per-server decision is [forKind].
     */
    const val ENABLED_BY_DEFAULT = true

    const val DISABLED_REASON = "The host socket is not enabled for this server."

    /** A webui's chat is the SSE stream; it has no `/api/ws` route to open. */
    const val WEBUI_REASON = "This server's chat uses the SSE stream."

    /**
     * The transport [kind] gets, or `null` for an unknown host — which keeps SSE, the behaviour
     * every install already has. A dashboard with the transport switched off in a build also
     * keeps SSE rather than failing the chat.
     */
    fun forKind(kind: ServerKind?, enabled: Boolean = ENABLED_BY_DEFAULT): ChatHostDecision = when {
        !enabled -> ChatHostDecision.Sse(DISABLED_REASON)
        kind == ServerKind.Dashboard -> ChatHostDecision.HostSocket
        else -> ChatHostDecision.Sse(WEBUI_REASON)
    }

    /**
     * Both the decision and a transport are needed; a missing one fails closed. Kept beside
     * [forKind] so a caller that already has a transport can ask the last question.
     */
    fun mayOpen(decision: ChatHostDecision, transport: ChatHostTransport?): Boolean =
        decision == ChatHostDecision.HostSocket && transport != null

    /** The legacy two-argument form: a build flag and a transport, nothing about the server. */
    fun mayOpen(enabled: Boolean, transport: ChatHostTransport?): Boolean = mayOpen(
        decision = if (enabled) ChatHostDecision.HostSocket else ChatHostDecision.Sse(DISABLED_REASON),
        transport = transport,
    )
}

/** The chat transport a server's kind earns (iOS `BotConnection`'s gateway vs. legacy split). */
sealed interface ChatHostDecision {
    /** A Hermes dashboard: `/api/ws` with a minted ticket. */
    data object HostSocket : ChatHostDecision

    /** hermes-webui, or a host this build cannot classify: `/api/chat/stream`. */
    data class Sse(val reason: String) : ChatHostDecision
}
