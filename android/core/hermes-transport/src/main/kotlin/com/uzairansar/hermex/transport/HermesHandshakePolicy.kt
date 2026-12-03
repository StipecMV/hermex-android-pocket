package com.uzairansar.hermex.transport

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * What the socket announces right after `gateway.ready`, and what a caller may send before it.
 *
 * iOS `BotClient.connect()` / `HermesGateway.handshake` send `client.capabilities` with
 * `server_requests: true` as the first outbound frame. Without it the host treats the socket
 * as a build from before server→client requests: approvals are withdrawn unsent, clarify is
 * answered empty, and sudo/secret prompts are skipped. An older host that does not know the
 * method refuses it, and that refusal is tolerated — the socket connects as before, because
 * the shared web client ignores the same rejection. Only a lost socket fails the connection.
 *
 * Callers send nothing until the handshake returns, so no chat call can precede it.
 */
sealed interface HermesCapabilityAnswer {
    /** The host accepted the announcement. */
    data object Accepted : HermesCapabilityAnswer

    /** The host refused it; the reason is recorded but never fatal. */
    data class Rejected(val code: Int?) : HermesCapabilityAnswer
}

/**
 * Whether the host speaks server→client requests, from this socket's point of view. Reset for
 * every new socket: the answer is a property of the host the socket reached, not of the app.
 */
enum class HermesCapabilities {
    /** The announcement is still out; request-driven UI must wait rather than guess. */
    Unknown,

    /** The host accepted `server_requests`; approvals, clarify and credential prompts arrive. */
    Supported,

    /** An older host refused it; the socket still carries chat, but server requests never come. */
    Unsupported,
    ;

    fun after(answer: HermesCapabilityAnswer): HermesCapabilities = when (answer) {
        HermesCapabilityAnswer.Accepted -> Supported
        is HermesCapabilityAnswer.Rejected -> Unsupported
    }
}

object HermesHandshakePolicy {
    /**
     * The one capability the 2.2.0 client announces. The flag is the whole payload; the host
     * derives the rest (which request kinds it may raise) from it.
     */
    const val SERVER_REQUESTS = true

    fun capabilitiesParams(): JsonObject = buildJsonObject { put("server_requests", SERVER_REQUESTS) }

    /** True only once `gateway.ready` arrived: before it the socket is not a conversation yet. */
    fun maySend(state: HermesTransportState): Boolean = when (state) {
        is HermesTransportState.Ready, is HermesTransportState.Attached -> true
        HermesTransportState.Connecting, HermesTransportState.Disconnected -> false
    }

    /** Whether this frame is the handshake's `gateway.ready` (epoch present and non-blank). */
    fun isReady(event: HermesServerFrame.Event): Boolean = HermesHandshake.ready(event) != null

    /** Classifies the reply to the capabilities call; null for an event or an unrelated frame. */
    fun capabilityAnswer(frame: HermesServerFrame): HermesCapabilityAnswer? = when (frame) {
        is HermesServerFrame.Response -> HermesCapabilityAnswer.Accepted
        is HermesServerFrame.Failure -> HermesCapabilityAnswer.Rejected(
            frame.error["code"]?.jsonPrimitive?.intOrNull,
        )

        is HermesServerFrame.Event -> null
        /** A server request is not the answer to the capabilities announcement. */
        is HermesServerFrame.ServerRequest -> null
    }
}
