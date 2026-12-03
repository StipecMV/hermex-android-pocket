package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesTransportState
import com.uzairansar.hermex.ui.bots.BotProfileReply
import com.uzairansar.hermex.ui.bots.BotProfileWire
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The persona editor's hold on the host socket: dial once, wait for `gateway.ready`, then one
 * `profiles.describe` / `profiles.configure` per call over [HermesSocketProfileCalls] — the same
 * gateway the chat uses, exactly as iOS `BotProfileEditor` sends through `HermesGateway` on the
 * connection its bot inbox already holds.
 *
 * Android's roster reads the host over REST and holds no socket, so this session opens one for
 * the editor's lifetime and [close]s it when the sheet goes away. Nothing is written before the
 * handshake: a host that never becomes ready answers [BotProfileReply.Refused], so the editor
 * keeps its draft rather than showing a save that never left.
 *
 * Threading: the transport reports on its own threads, so the fields below are read and written
 * under [lock]; the socket calls themselves are made outside it.
 */
class HostProfileSession(
    private val transport: ChatHostTransport,
    private val readyTimeoutMillis: Long = READY_TIMEOUT_MILLIS,
) : BotProfileWire, ChatHostTransport.Listener {

    private val lock = Any()

    /** The call the transport writes once the handshake is ready; holds no state of its own. */
    private val calls = HermesSocketProfileCalls(transport)

    /** Why the socket cannot carry a call; null inside [Handshake] once the host is ready. */
    private data class Handshake(val refusal: String?)

    /**
     * The handshake in flight, or null when none is. It completes once for every caller waiting
     * on it, ready or refused, so a second call joins the dial instead of starting another.
     */
    private var opening: CompletableDeferred<Handshake>? = null
    private var isReady = false
    private var closed = false

    override suspend fun call(request: HermesHostRequest): BotProfileReply {
        awaitHost()?.let { refusal -> return BotProfileReply.Refused(refusal) }
        return calls.call(request)
    }

    /**
     * Dials the socket when it is not open and returns why it could not carry the call, or
     * null once `gateway.ready` arrived. A second call joins the handshake already in flight
     * instead of dialling again (a ws-ticket is single-use).
     */
    private suspend fun awaitHost(): String? {
        val gate: CompletableDeferred<Handshake>
        val dial: Boolean
        synchronized(lock) {
            if (closed) return CLOSED
            if (isReady) return null
            val inFlight = opening
            if (inFlight != null) {
                gate = inFlight
                dial = false
            } else {
                gate = CompletableDeferred()
                opening = gate
                dial = true
            }
        }
        if (dial) transport.open(this)
        val settled = withTimeoutOrNull(readyTimeoutMillis) { gate.await() }
        if (settled != null) return settled.refusal
        // Nothing heard in time: the socket is no good to this session, so the next call dials
        // again instead of awaiting a handshake that will never settle.
        synchronized(lock) {
            if (opening === gate) opening = null
            isReady = false
        }
        transport.close(TIMEOUT)
        return TIMEOUT
    }

    override fun onState(state: HermesTransportState) {
        when (state) {
            is HermesTransportState.Ready -> settle(ready = true, refusal = null)
            HermesTransportState.Disconnected -> settle(ready = false, refusal = LOST)
            HermesTransportState.Connecting, is HermesTransportState.Attached -> Unit
        }
    }

    override fun onFrame(frame: HermesServerFrame) = Unit

    override fun onFailure(message: String) {
        settle(ready = false, refusal = message.ifBlank { LOST })
    }

    /** Records the handshake's outcome and wakes whoever is waiting for it. */
    private fun settle(ready: Boolean, refusal: String?) {
        val gate = synchronized(lock) {
            if (closed) return
            isReady = ready
            opening.also { opening = null }
        }
        gate?.complete(Handshake(refusal))
    }

    /** The editor is gone: settle anything waiting and close the socket the roster opened. */
    fun close() {
        val gate = synchronized(lock) {
            closed = true
            isReady = false
            opening.also { opening = null }
        }
        gate?.complete(Handshake(CLOSED))
        transport.close("editor closed")
    }

    private companion object {
        const val READY_TIMEOUT_MILLIS = 15_000L
        const val CLOSED = "The persona editor was closed."
        const val LOST = "Not connected to the host."
        const val TIMEOUT = "The host did not answer the socket in time."
    }
}
