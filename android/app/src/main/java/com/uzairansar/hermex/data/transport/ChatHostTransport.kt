package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.transport.HermesCapabilities
import com.uzairansar.hermex.transport.HermesProbeOutcome
import com.uzairansar.hermex.transport.HermesProbePolicy
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesTransportState
import kotlinx.serialization.json.JsonObject

/**
 * The socket half of the chat's host transport, as the repository sees it.
 *
 * The shape is the one `HermesSocketClient` already has (one socket, JSON-RPC both ways,
 * `gateway.ready` as the moment it counts as usable), so the production adapter is a
 * one-to-one bridge and a unit test can supply a scripted host without a socket at all.
 * iOS draws the same line with its `BotSocket` protocol inside `HermesGateway`.
 */
interface ChatHostTransport {
    interface Listener {
        fun onState(state: HermesTransportState)

        /** Every frame the host sent, handshake events included. */
        fun onFrame(frame: HermesServerFrame)

        fun onFailure(message: String)

        /**
         * A failure a reconnect would only repeat, such as a ticket the host refused (#1906) or
         * a relay whose gateway is down (#1907, iOS `BotFailure.gatewayUnavailable`). Defaults
         * to [onFailure] for transports that cannot tell the two apart.
         */
        fun onUnrecoverableFailure(message: String) = onFailure(message)
    }

    /**
     * Binds the socket this transport opens to one Profile (iOS
     * `HermesConnection.gateway(profile:)`): the Profile chooses the ticket route and, on a
     * relayed host, `/api/ws?profile=`. Called by [HostChatSession.open] before dialing; a
     * transport that carries one shared socket ignores it.
     */
    fun bind(profile: String) {}

    val state: HermesTransportState

    /** Whether the host accepted this socket's `client.capabilities` announcement. */
    val capabilities: HermesCapabilities

    /** Opens the socket and reports everything to `listener`; `Ready` only on `gateway.ready`. */
    fun open(listener: Listener)

    /**
     * Writes one request. Returns the id it used, or null when nothing may be sent yet — a
     * caller that gets null must treat the call as unsent, as iOS `send` throws `.stale`.
     */
    fun send(
        method: String,
        params: JsonObject = JsonObject(emptyMap()),
        onResponse: ((HermesServerFrame) -> Unit)? = null,
    ): Long?

    /** Closes the socket; the listener hears `Disconnected` once. */
    fun close(reason: String = "client closing")

    /**
     * Answers the host's server request [requestId] with a bare JSON-RPC response frame (iOS
     * `HermesGateway.respond(toRequest:result:for:)`); a Desktop task's decline and a sudo or
     * secret value both travel this way. False when the socket cannot carry it right now; the
     * stream transport has no server requests, so its default is false.
     */
    fun respond(requestId: String, result: JsonObject): Boolean = false

    /**
     * Writes one `gateway.ping` for the heartbeat (iOS `HermesGateway.heartbeat`). Null when the
     * socket cannot carry it right now, which the liveness driver treats as "nothing sent".
     */
    fun ping(onResponse: ((HermesServerFrame) -> Unit)? = null): Long?

    /**
     * Checks the open socket now, for a network path that just changed (iOS
     * `HermesGateway.probe()`): one `gateway.ping` and `deadlineMillis` of silence before the
     * socket is closed as lost. Blocks the calling thread; call it off the main thread.
     */
    fun probe(deadlineMillis: Long = HermesProbePolicy.DEADLINE_MILLIS): HermesProbeOutcome

    /**
     * When the host last sent a frame on this socket, in epoch millis; 0 before the first one.
     * [HermesHeartbeatPolicy.isSilent] turns it into "the socket is gone".
     */
    val lastFrameAtMillis: Long
}
