package com.uzairansar.hermex.transport

import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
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
    /**
     * How long the first frame (`gateway.ready`) may take (iOS `HermesGateway.handshake`'s
     * `silenceDeadline`, or `relaySettleDeadline` on a relayed host, #1907). A socket that
     * stays silent past it is closed as lost instead of hanging the open forever.
     */
    private val readyDeadlineMillis: Long = HermesUpgrade.SILENCE_DEADLINE_MILLIS,
) {
    interface Listener {
        fun onState(state: HermesTransportState)

        /** Every non-handshake frame, handshake events included. */
        fun onFrame(frame: HermesServerFrame)

        fun onFailure(message: String)

        /** A failure a reconnect would only repeat (iOS `BotFailure.gatewayUnavailable`). */
        fun onUnrecoverableFailure(message: String) = onFailure(message)
    }

    private val nextId = AtomicLong(0)
    private val pending = ConcurrentHashMap<Long, (HermesServerFrame) -> Unit>()

    /** Frames this socket has received; the probe's proof of life. */
    private val activity = AtomicLong(0)

    /**
     * When this socket last heard from the host, for the heartbeat's silence rule
     * (`HermesHeartbeatPolicy.isSilent`). A new socket starts at its `connect()` time, so the
     * first 45 s are measured from the dial and never from a socket that preceded this one.
     */
    @Volatile
    var lastFrameAtMillis: Long = 0L
        private set

    @Volatile
    private var socket: WebSocket? = null

    /**
     * Numbers sockets. A frame, failure or close from an older one is ignored, so a socket
     * closed by the probe (or by a reconnect) cannot report over its replacement. iOS
     * `HermesGateway.generation` does the same.
     */
    @Volatile
    private var generation = 0

    /**
     * The close code and reason a peer's close frame named (`onClosing`), kept so `onClosed`
     * can map the relay's 4513/4514 (OkHttp reports the code we echoed on `onClosed`).
     */
    @Volatile
    private var remoteCloseCode: Int? = null

    @Volatile
    private var remoteCloseReason: String = ""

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

    private val probeLock = Any()

    /** The probe in flight, if any; every `probe()` call made meanwhile waits on it. */
    private var probeInFlight: ProbeWaiter? = null

    private class ProbeWaiter {
        private val done = CountDownLatch(1)

        @Volatile
        var outcome: HermesProbeOutcome = HermesProbeOutcome.NOT_OPEN
            private set

        fun await(): HermesProbeOutcome {
            done.await()
            return outcome
        }

        fun finish(result: HermesProbeOutcome) {
            outcome = result
            done.countDown()
        }
    }

    /** Opens the socket; the state becomes `Ready` only when `gateway.ready` arrives. */
    fun connect() {
        capabilities = HermesCapabilities.Unknown
        lastFrameAtMillis = System.currentTimeMillis()
        remoteCloseCode = null
        remoteCloseReason = ""
        updateState(HermesTransportState.Connecting)
        val request = Request.Builder()
            .url(url)
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()
        val owner = ++generation
        socket = client.newWebSocket(request, SocketListener(owner))
        armReadyDeadline(owner)
    }

    /**
     * Closes a socket that has not reached `gateway.ready` within [readyDeadlineMillis]. The
     * listener hears it as a lost socket, so a chat reconnects from a fresh dial rather than
     * waiting forever (iOS `HermesGateway.receive(_:within:)`).
     */
    private fun armReadyDeadline(owner: Int) {
        Thread({
            try {
                Thread.sleep(readyDeadlineMillis)
            } catch (_: InterruptedException) {
                return@Thread
            }
            val expired = owner == generation && state == HermesTransportState.Connecting
            if (expired) {
                loseSocket("no frame for $readyDeadlineMillis ms; closing")
            }
        }, "hermes-ready-deadline").apply { isDaemon = true }.start()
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

    /**
     * Answers the host's server request [requestId] with a bare JSON-RPC response frame (iOS
     * `HermesGateway.respond(toRequest:result:for:)`, `:280-297`). No reply comes back: the host
     * settles the request and withdraws the card with `request.cancel`.
     *
     * False when nothing may be written yet: before `gateway.ready`, or on a socket that is
     * already gone — the caller must treat that as an answer that did not go out.
     */
    fun respondToServerRequest(requestId: String, result: JsonObject): Boolean {
        if (!HermesHandshakePolicy.maySend(state)) return false
        val webSocket = socket ?: return false
        return webSocket.send(HermesServerAnswer(requestId = requestId, result = result).encode())
    }

    /**
     * Checks the open socket after the network path changed (#1372): writes one `gateway.ping`
     * and counts any frame from this socket within `deadlineMillis` as proof of life. Silence
     * closes it as lost and tells the listener, so reconnects start from a fresh socket instead
     * of waiting out the heartbeat.
     *
     * Blocks the calling thread until the probe settles (at most `deadlineMillis`); call it from
     * a background thread. Concurrent calls share one ping and one answer, like iOS
     * `HermesGateway.probe()`. Nothing is sent while no socket is open or while it connects.
     */
    fun probe(deadlineMillis: Long = HermesProbePolicy.DEADLINE_MILLIS): HermesProbeOutcome {
        val waiter: ProbeWaiter
        val owner: Boolean
        synchronized(probeLock) {
            val existing = probeInFlight
            if (existing != null) {
                waiter = existing
                owner = false
            } else {
                if (socket == null || !HermesProbePolicy.mayProbe(state)) return HermesProbeOutcome.NOT_OPEN
                waiter = ProbeWaiter()
                probeInFlight = waiter
                owner = true
            }
        }
        // Waited on outside the lock: the owner clears `probeInFlight` under it.
        if (!owner) return waiter.await()
        return runProbe(waiter, deadlineMillis)
    }

    private fun runProbe(waiter: ProbeWaiter, deadlineMillis: Long): HermesProbeOutcome {
        val owned = socket
        val startedAt = activity.get()
        // Sent beside the deadline rather than before it, so a blocked send cannot hold it off.
        val sendFailed = AtomicBoolean(false)
        Thread({
            if (owned == null || !owned.send(HermesProbePolicy.probeFrame())) {
                sendFailed.set(true)
            }
        }, "hermes-probe-send").apply { isDaemon = true }.start()

        val deadline = System.currentTimeMillis() + deadlineMillis
        var outcome = HermesProbeOutcome.LOST
        while (System.currentTimeMillis() < deadline) {
            if (activity.get() != startedAt) {
                outcome = HermesProbeOutcome.ALIVE
                break
            }
            // The socket ended for another reason: its listeners were already told once.
            if (socket !== owned) {
                outcome = HermesProbeOutcome.ALIVE
                break
            }
            if (sendFailed.get()) {
                outcome = HermesProbeOutcome.LOST
                break
            }
            try {
                Thread.sleep(POLL_INTERVAL_MILLIS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                outcome = HermesProbeOutcome.ALIVE
                break
            }
        }
        synchronized(probeLock) { probeInFlight = null }
        if (outcome == HermesProbeOutcome.LOST) {
            loseSocket("no frame within $deadlineMillis ms after the network changed; closing")
        }
        waiter.finish(outcome)
        return outcome
    }

    /**
     * Ends the socket as lost: the state is `Disconnected` once and the listener hears it once.
     * Anything later from this socket is dropped by its generation.
     */
    private fun loseSocket(reason: String) {
        val lost = socket ?: return
        socket = null
        generation += 1
        pending.clear()
        capabilities = HermesCapabilities.Unknown
        updateState(HermesTransportState.Disconnected)
        lost.close(NORMAL_CLOSURE, "no frame after the network changed")
        listener.onFailure(reason)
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
        val open = socket
        socket = null
        generation += 1
        pending.clear()
        capabilities = HermesCapabilities.Unknown
        open?.close(NORMAL_CLOSURE, reason)
        updateState(HermesTransportState.Disconnected)
    }

    private fun updateState(next: HermesTransportState) {
        state = next
        listener.onState(next)
    }

    private inner class SocketListener(private val owner: Int) : WebSocketListener() {
        private fun isCurrent(): Boolean = owner == generation

        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (!isCurrent()) return
            listener.onFrame(
                HermesServerFrame.Event(
                    type = "socket.open",
                    payload = JsonObject(emptyMap()),
                ),
            )
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (!isCurrent()) return
            activity.incrementAndGet()
            lastFrameAtMillis = System.currentTimeMillis()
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
            if (!isCurrent()) return
            remoteCloseCode = code
            remoteCloseReason = reason
            webSocket.close(NORMAL_CLOSURE, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (!isCurrent()) return
            val peerCode = remoteCloseCode ?: code
            val peerReason = if (remoteCloseCode != null) remoteCloseReason else reason
            remoteCloseCode = null
            remoteCloseReason = ""
            socket = null
            pending.clear()
            capabilities = HermesCapabilities.Unknown
            when (HermesCloseCodes.map(peerCode, peerReason)) {
                HermesRelayClose.GatewayUnavailable -> {
                    // A lastingly unavailable gateway: tell the consumer before the disconnect so
                    // it does not schedule a reconnect (iOS `BotFailure.gatewayUnavailable`).
                    listener.onUnrecoverableFailure(GATEWAY_UNAVAILABLE_REASON)
                    updateState(HermesTransportState.Disconnected)
                }

                HermesRelayClose.Transport -> {
                    updateState(HermesTransportState.Disconnected)
                    listener.onFailure(RELAY_DROPPED_REASON)
                }

                null -> updateState(HermesTransportState.Disconnected)
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (!isCurrent()) return
            socket = null
            pending.clear()
            capabilities = HermesCapabilities.Unknown
            updateState(HermesTransportState.Disconnected)
            listener.onFailure(t.message ?: "socket failure")
        }
    }

    private companion object {
        const val NORMAL_CLOSURE = 1000

        /** How often the probe re-reads activity; 8 s of quiet costs ~800 cheap reads. */
        const val POLL_INTERVAL_MILLIS = 10L

        /** iOS `BotFailure.gatewayUnavailable`'s words for the chat's failure row. */
        const val GATEWAY_UNAVAILABLE_REASON =
            "Hermes couldn’t reach its gateway on the host, so chats can’t open. " +
                "On the host, hermes gateway status says why."

        /** iOS maps 4514 (the gateway's socket dropped under the relay) to `.transport`. */
        const val RELAY_DROPPED_REASON = "The host gateway closed its socket."
    }
}

/** Convenience for callers that want a request/response round trip with a timeout. */
fun HermesServerFrame.idOrNull(): Long? = when (this) {
    is HermesServerFrame.Response -> id
    is HermesServerFrame.Failure -> id
    is HermesServerFrame.Event -> null
    /** Its id is a string that addresses the host's request, not one of our calls. */
    is HermesServerFrame.ServerRequest -> null
}

/** Default socket timeouts the app's OkHttp client should carry for host connections. */
fun hermexSocketClient(base: OkHttpClient): OkHttpClient = base.newBuilder()
    .pingInterval(20, TimeUnit.SECONDS)
    .readTimeout(0, TimeUnit.MILLISECONDS)
    .build()
