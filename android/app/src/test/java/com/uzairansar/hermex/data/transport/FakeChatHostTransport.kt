package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.transport.HermesCapabilities
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesProbeOutcome
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesTransportState
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A scripted host: no socket, no OkHttp. Every frame the transport "receives" is delivered by
 * the test, and every frame it writes is recorded, so the attach / stream / detach sequence can
 * be asserted exactly.
 */
internal class FakeChatHostTransport(
    private var current: HermesTransportState = HermesTransportState.Disconnected,
) : ChatHostTransport {

    data class Sent(val id: Long, val method: String, val params: JsonObject)

    val sent = CopyOnWriteArrayList<Sent>()
    val listeners = CopyOnWriteArrayList<ChatHostTransport.Listener>()

    var opened = 0
        private set
    var closed = 0
        private set
    var closeReason: String? = null
        private set

    /** Heartbeats the liveness driver wrote; the fake records the method like any other call. */
    val pings = CopyOnWriteArrayList<Int>()

    /** Probes asked of this transport, and what the fake answers. Read from another thread. */
    @Volatile
    var probes = 0
        private set
    var probeOutcome: HermesProbeOutcome = HermesProbeOutcome.ALIVE

    /** When the fake host last "sent" a frame; a test moves it to fake silence. */
    override var lastFrameAtMillis: Long = System.currentTimeMillis()
        private set

    private val ids = AtomicLong(0)

    /**
     * The host's answer to one request: a frame, or null for silence. The default accepts a
     * canonical `session.resume` with a subscription id, which is what a 0.22.1+ listener does.
     */
    var answer: (method: String, id: Long) -> HermesServerFrame? = { method, id ->
        when (method) {
            HermesMethod.SessionResume -> HermesServerFrame.Response(
                id = id,
                result = buildJsonObject {
                    put("session_id", SESSION_ID)
                    put("subscription_id", SUBSCRIPTION_ID)
                },
            )

            HermesMethod.SubagentList -> HermesServerFrame.Response(
                id = id,
                result = buildJsonObject {
                    put("subagents", kotlinx.serialization.json.JsonArray(emptyList()))
                    put("delegations", kotlinx.serialization.json.JsonArray(emptyList()))
                },
            )

            else -> null
        }
    }

    override val state: HermesTransportState
        get() = current

    override val capabilities: HermesCapabilities
        get() = HermesCapabilities.Unknown

    override fun open(listener: ChatHostTransport.Listener) {
        opened += 1
        listeners += listener
        current = HermesTransportState.Connecting
        listener.onState(current)
    }

    override fun send(
        method: String,
        params: JsonObject,
        onResponse: ((HermesServerFrame) -> Unit)?,
    ): Long? {
        val id = ids.incrementAndGet()
        sent += Sent(id, method, params)
        answer(method, id)?.let { frame -> onResponse?.invoke(frame) }
        return id
    }

    override fun close(reason: String) {
        closed += 1
        closeReason = reason
        current = HermesTransportState.Disconnected
    }

    override fun ping(onResponse: ((HermesServerFrame) -> Unit)?): Long? {
        pings += pings.size + 1
        return send(HermesMethod.GatewayPing, JsonObject(emptyMap()), onResponse)
    }

    /** Server-request answers the chat wrote, as the host would receive them. */
    val responses = CopyOnWriteArrayList<Response>()

    data class Response(val requestId: String, val result: JsonObject)

    override fun respond(requestId: String, result: JsonObject): Boolean {
        responses += Response(requestId, result)
        return true
    }

    override fun probe(deadlineMillis: Long): HermesProbeOutcome {
        probes += 1
        return probeOutcome
    }

    /** Moves the fake host's last frame back in time, so the heartbeat sees a silent socket. */
    fun goSilentFor(millis: Long) {
        lastFrameAtMillis = System.currentTimeMillis() - millis
    }

    /** The host finished its handshake; a canonical host says so with `session_authority`. */
    fun ready(epoch: String = "epoch-1", canonical: Boolean = true) {
        current = HermesTransportState.Ready(epoch, canonical)
        listeners.lastOrNull()?.onState(current)
    }

    fun deliver(frame: HermesServerFrame) {
        listeners.lastOrNull()?.onFrame(frame)
    }

    fun event(type: String, payload: JsonObject = JsonObject(emptyMap()), seq: Int? = null) {
        val raw = buildJsonObject {
            if (seq != null) put("seq", seq)
            put("payload", payload)
        }
        deliver(HermesServerFrame.Event(type = type, payload = payload, raw = raw))
    }

    fun emphasisDelta(text: String, seq: Int? = null) {
        event("message.delta", buildJsonObject { put("text", text) }, seq)
    }

    /** The socket ends under the caller: the transport reports the drop, then `Disconnected`. */
    fun drop(reason: String = "socket failure") {
        current = HermesTransportState.Disconnected
        listeners.lastOrNull()?.onFailure(reason)
        listeners.lastOrNull()?.onState(current)
    }

    fun methods(): List<String> = sent.map { it.method }

    fun sentOf(method: String): Sent? = sent.lastOrNull { it.method == method }

    companion object {
        const val SESSION_ID = "session-1"
        const val SUBSCRIPTION_ID = "sub-1"
    }
}
