package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.transport.HermesCapabilities
import com.uzairansar.hermex.transport.HermesProbeOutcome
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesSocketClient
import com.uzairansar.hermex.transport.HermesTransportState
import com.uzairansar.hermex.transport.HermesUpgrade
import com.uzairansar.hermex.transport.HermesUpgradePass
import com.uzairansar.hermex.transport.hermexSocketClient
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient

/**
 * [ChatHostTransport] over `:core:hermes-transport`'s `HermesSocketClient`.
 *
 * The bridge is deliberately thin: the socket owns the handshake, the capability
 * announcement and the send gate, and this class only hands it the app's OkHttp client
 * (cookies, Tailscale DNS, custom headers) and the upgrade pass.
 *
 * The upgrade itself is iOS `HermesConnection.gatewayUpgrade`: a single-use ticket from
 * `POST /api/auth/ws-ticket` presented as a subprotocol, or an open dashboard's page token in
 * the query string. Minting that pass is a REST call this class does not make — a caller that
 * has one builds the transport with [forTicket] or [forPageToken], so no endpoint is invented
 * here.
 */
class HermesSocketHostTransport private constructor(
    private val client: OkHttpClient,
    private val url: String,
    private val headers: Map<String, String>,
    private val readyDeadlineMillis: Long,
) : ChatHostTransport {

    private var socket: HermesSocketClient? = null

    override val state: HermesTransportState
        get() = socket?.state ?: HermesTransportState.Disconnected

    override val capabilities: HermesCapabilities
        get() = socket?.capabilities ?: HermesCapabilities.Unknown

    override fun open(listener: ChatHostTransport.Listener) {
        val bridge = Bridge(listener)
        val created = HermesSocketClient(
            client = hermexSocketClient(client),
            url = url,
            headers = headers,
            listener = bridge,
            readyDeadlineMillis = readyDeadlineMillis,
        )
        socket = created
        created.connect()
    }

    override fun send(
        method: String,
        params: JsonObject,
        onResponse: ((HermesServerFrame) -> Unit)?,
    ): Long? = socket?.send(method, params, onResponse)

    override fun ping(onResponse: ((HermesServerFrame) -> Unit)?): Long? =
        socket?.ping(onResponse)

    override fun respond(requestId: String, result: JsonObject): Boolean =
        socket?.respondToServerRequest(requestId, result) ?: false

    override fun probe(deadlineMillis: Long): HermesProbeOutcome =
        socket?.probe(deadlineMillis) ?: HermesProbeOutcome.NOT_OPEN

    override val lastFrameAtMillis: Long
        get() = socket?.lastFrameAtMillis ?: 0L

    override fun close(reason: String) {
        socket?.close(reason)
        socket = null
    }

    private class Bridge(private val listener: ChatHostTransport.Listener) : HermesSocketClient.Listener {
        override fun onState(state: HermesTransportState) = listener.onState(state)

        override fun onFrame(frame: HermesServerFrame) = listener.onFrame(frame)

        override fun onFailure(message: String) = listener.onFailure(message)

        override fun onUnrecoverableFailure(message: String) = listener.onUnrecoverableFailure(message)
    }

    companion object {
        /** A socket upgraded with a single-use ticket (`POST /api/auth/ws-ticket`). */
        fun forTicket(
            baseUrl: String,
            client: OkHttpClient,
            ticket: String,
            profile: String? = null,
            readyDeadlineMillis: Long = HermesUpgrade.SILENCE_DEADLINE_MILLIS,
        ): ChatHostTransport = build(baseUrl, client, HermesUpgradePass.Ticket(ticket), profile, readyDeadlineMillis)

        /** A socket upgraded with an open dashboard's page token, offered in the query string. */
        fun forPageToken(
            baseUrl: String,
            client: OkHttpClient,
            token: String,
            profile: String? = null,
            readyDeadlineMillis: Long = HermesUpgrade.SILENCE_DEADLINE_MILLIS,
        ): ChatHostTransport = build(baseUrl, client, HermesUpgradePass.PageToken(token), profile, readyDeadlineMillis)

        fun build(
            baseUrl: String,
            client: OkHttpClient,
            pass: HermesUpgradePass,
            profile: String? = null,
            readyDeadlineMillis: Long = HermesUpgrade.SILENCE_DEADLINE_MILLIS,
        ): ChatHostTransport =
            HermesSocketHostTransport(
                client = client,
                url = HermesUpgrade.gatewayUrl(baseUrl, pass, profile),
                headers = HermesUpgrade.gatewayHeaders(pass),
                readyDeadlineMillis = readyDeadlineMillis,
            )
    }
}
