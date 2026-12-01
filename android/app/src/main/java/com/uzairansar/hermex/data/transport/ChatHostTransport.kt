package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.transport.HermesCapabilities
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
    }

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
}
