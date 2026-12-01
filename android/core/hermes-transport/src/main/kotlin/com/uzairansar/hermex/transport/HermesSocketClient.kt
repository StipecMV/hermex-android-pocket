package com.uzairansar.hermex.transport

import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * The socket half of the Hermes host transport: one WebSocket, JSON-RPC 2.0 in both
 * directions, `gateway.ready` as the moment the connection counts as usable.
 *
 * Kept free of Android types so it can be unit-tested against `MockWebServer`; the app wraps it
 * with its own OkHttp client (cookies, Tailscale hints) the same way the REST client is wrapped.
 */
class HermesSocketClient(
    private val client: OkHttpClient,
    private val url: String,
    private val headers: Map<String, String> = emptyMap(),
    private val listener: Listener,
) {
    interface Listener {
        fun onState(state: HermesTransportState)

        /** Every non-handshake frame, handshake events included. */
        fun onFrame(frame: HermesServerFrame)

        fun onFailure(message: String)
    }

    private val nextId = AtomicLong(0)
    private val pending = ConcurrentHashMap<Long, (HermesServerFrame) -> Unit>()

    @Volatile
    private var socket: WebSocket? = null

    @Volatile
    var state: HermesTransportState = HermesTransportState.Disconnected
        private set

    /**
     * Whether this socket's `client.capabilities` announcement was accepted. `Unknown` until the
     * host answers; every new socket starts over because the answer belongs to the host reached.
     */
    @Volatile
    var capabilities: HermesCapabilities = HermesCapabilities.Unknown
        private set

    /** Opens the socket; the state becomes `Ready` only when `gateway.ready` arrives. */
    fun connect() {
        capabilities = HermesCapabilities.Unknown
        updateState(HermesTransportState.Connecting)
        val request = Request.Builder()
            .url(url)
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()
        socket = client.newWebSocket(request, SocketListener())
    }

    /**
     * Sends one request. Returns the id it used, or null when nothing may be sent yet — a caller
     * that gets null must treat the turn as unsent rather than assume delivery.
     *
     * Before `gateway.ready` the answer is always null: iOS sends `client.capabilities` as the
     * first outbound frame and no screen writes until the handshake returns, so a chat call can
     * never overtake the announcement.
     */
    fun send(
        method: String,
        params: JsonObject = JsonObject(emptyMap()),
        onResponse: ((HermesServerFrame) -> Unit)? = null,
    ): Long? {
        if (!HermesHandshakePolicy.maySend(state)) return null
        return write(method, params, onResponse)
    }

    /** Writes a frame regardless of handshake state; only the handshake's own calls bypass. */
    private fun write(
        method: String,
        params: JsonObject = JsonObject(emptyMap()),
        onResponse: ((HermesServerFrame) -> Unit)? = null,
    ): Long? {
        val webSocket = socket ?: return null
        val id = nextId.incrementAndGet()
        if (onResponse != null) pending[id] = onResponse
        val frame = HermesRequest(id = id, method = method, params = params).encode()
        if (!webSocket.send(frame)) {
            pending.remove(id)
            return null
        }
        return id
    }

    /**
     * Announces server→client request support, the first frame after the handshake. A refusal is
     * recorded as [HermesCapabilities.Unsupported] and the socket keeps working; a failed write
     * means the socket is already gone, which the listener reports.
     */
    private fun announceCapabilities() {
        write(
            method = HermesMethod.ClientCapabilities,
            params = HermesHandshakePolicy.capabilitiesParams(),
        ) { frame ->
            HermesHandshakePolicy.capabilityAnswer(frame)?.let { answer ->
                capabilities = capabilities.after(answer)
            }
        }
    }

    /** Sends a heartbeat; the host answers with a `gateway.ping` result. */
    fun ping(onResponse: ((HermesServerFrame) -> Unit)? = null): Long? =
        send(HermesMethod.GatewayPing, JsonObject(emptyMap()), onResponse)

    fun close(reason: String = "client closing") {
        socket?.close(NORMAL_CLOSURE, reason)
        socket = null
        pending.clear()
        capabilities = HermesCapabilities.Unknown
        updateState(HermesTransportState.Disconnected)
    }

    private fun updateState(next: HermesTransportState) {
        state = next
        listener.onState(next)
    }

    private inner class SocketListener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            listener.onFrame(
                HermesServerFrame.Event(
                    type = "socket.open",
                    payload = JsonObject(emptyMap()),
                ),
            )
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val frame = HermesFrameCodec.decode(text) ?: return
            if (frame is HermesServerFrame.Event) {
                HermesHandshake.ready(frame)?.let { ready ->
                    updateState(ready)
                    announceCapabilities()
                }
            }
            frame.idOrNull()?.let { id -> pending.remove(id)?.invoke(frame) }
            listener.onFrame(frame)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(NORMAL_CLOSURE, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            socket = null
            pending.clear()
            capabilities = HermesCapabilities.Unknown
            updateState(HermesTransportState.Disconnected)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            socket = null
            pending.clear()
            capabilities = HermesCapabilities.Unknown
            updateState(HermesTransportState.Disconnected)
            listener.onFailure(t.message ?: "socket failure")
        }
    }

    private companion object {
        const val NORMAL_CLOSURE = 1000
    }
}

/** Convenience for callers that want a request/response round trip with a timeout. */
fun HermesServerFrame.idOrNull(): Long? = when (this) {
    is HermesServerFrame.Response -> id
    is HermesServerFrame.Failure -> id
    is HermesServerFrame.Event -> null
}

/** Default socket timeouts the app's OkHttp client should carry for host connections. */
fun hermexSocketClient(base: OkHttpClient): OkHttpClient = base.newBuilder()
    .pingInterval(20, TimeUnit.SECONDS)
    .readTimeout(0, TimeUnit.MILLISECONDS)
    .build()
