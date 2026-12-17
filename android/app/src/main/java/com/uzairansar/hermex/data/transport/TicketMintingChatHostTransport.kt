package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.core.network.HostSocketTicketRefused
import com.uzairansar.hermex.transport.HermesCapabilities
import com.uzairansar.hermex.transport.HermesProbeOutcome
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesTransportState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/**
 * The host socket a signed-in dashboard needs: mint one single-use ticket, then upgrade with it
 * (iOS `HermesConnection.gatewayUpgrade` → `HermesREST.gatewayUpgrade(pass: .ticket(t))`).
 *
 * iOS mints a fresh ticket before **every** attempt, because a ticket is single-use: a reconnect
 * after a dropped socket with the old one is refused. [ChatHostTransport.open] is synchronous
 * while minting is a REST call, so this wrapper answers `Connecting` at once, mints on [scope],
 * and only then hands the listener to the real [ChatHostTransport] built from the ticket. A mint
 * that fails (a 404 from a host without the route, a dead network) is reported as
 * [NO_TICKET_REASON] through `onFailure`, which is what the session's reconnect policy retries.
 *
 * Nothing is written while the ticket is on its way: [send] answers null, exactly as
 * `HermesSocketClient` does before `gateway.ready`.
 */
class TicketMintingChatHostTransport(
    private val scope: CoroutineScope,
    private val mintTicket: suspend () -> String?,
    private val build: (String) -> ChatHostTransport,
    /** Open dashboard (#1314): mint its page token and build the `?token=` transport instead. */
    private val mintPageToken: (suspend () -> String?)? = null,
    private val buildPageToken: ((String) -> ChatHostTransport)? = null,
) : ChatHostTransport {

    private val lock = Any()

    /** The socket the last successful mint opened; null while none is open or a mint runs. */
    private var delegate: ChatHostTransport? = null
    private var minting = false
    private var mintJob: Job? = null

    /** How many tickets this transport has asked for; the chat's reconnect asks again. */
    var minted: Int = 0
        private set

    override val state: HermesTransportState
        get() = synchronized(lock) {
            delegate?.state ?: if (minting) HermesTransportState.Connecting else HermesTransportState.Disconnected
        }

    override val capabilities: HermesCapabilities
        get() = synchronized(lock) { delegate?.capabilities } ?: HermesCapabilities.Unknown

    override fun open(listener: ChatHostTransport.Listener) {
        val previousDelegate: ChatHostTransport?
        synchronized(lock) {
            mintJob?.cancel()
            previousDelegate = delegate
            delegate = null
            minting = true
            minted += 1
        }
        previousDelegate?.close("replacing the socket")

        mintJob = scope.launch {
            val pass = try {
                if (mintPageToken != null && buildPageToken != null) mintPageToken.invoke() else mintTicket()
            } catch (error: CancellationException) {
                throw error
            } catch (refused: HostSocketTicketRefused) {
                // A refused ticket (Hermes 1.0.0 reading a non-empty batch body, #1906) is the
                // host's own words, not "no socket here", and a retry would only refuse again.
                synchronized(lock) { minting = false }
                listener.onUnrecoverableFailure(refused.message ?: refused.detail.orEmpty())
                listener.onState(HermesTransportState.Disconnected)
                return@launch
            } catch (_: Throwable) {
                // A 404 from a webui-shaped host, a 401, a timeout: no socket on this address.
                null
            }?.takeIf { it.isNotBlank() }
            if (pass == null) {
                synchronized(lock) { minting = false }
                listener.onFailure(NO_TICKET_REASON)
                listener.onState(HermesTransportState.Disconnected)
                return@launch
            }
            val transport = if (mintPageToken != null && buildPageToken != null) buildPageToken.invoke(pass) else build(pass)
            synchronized(lock) {
                minting = false
                delegate = transport
            }
            transport.open(Forwarder(transport, listener))
        }
    }

    override fun send(
        method: String,
        params: JsonObject,
        onResponse: ((HermesServerFrame) -> Unit)?,
    ): Long? = synchronized(lock) { delegate }?.send(method, params, onResponse)

    override fun ping(onResponse: ((HermesServerFrame) -> Unit)?): Long? =
        synchronized(lock) { delegate }?.ping(onResponse)

    override fun respond(requestId: String, result: JsonObject): Boolean =
        synchronized(lock) { delegate }?.respond(requestId, result) ?: false

    override fun probe(deadlineMillis: Long): HermesProbeOutcome =
        synchronized(lock) { delegate }?.probe(deadlineMillis) ?: HermesProbeOutcome.NOT_OPEN

    override val lastFrameAtMillis: Long
        get() = synchronized(lock) { delegate }?.lastFrameAtMillis ?: 0L

    override fun close(reason: String) {
        val open: ChatHostTransport?
        synchronized(lock) {
            mintJob?.cancel()
            mintJob = null
            minting = false
            open = delegate
            delegate = null
        }
        open?.close(reason)
    }

    /** Forwards a socket's reports, dropping a closed socket's late callbacks. */
    private inner class Forwarder(
        private val transport: ChatHostTransport,
        private val listener: ChatHostTransport.Listener,
    ) : ChatHostTransport.Listener {
        private fun isCurrent(): Boolean = synchronized(lock) { delegate === transport }

        override fun onState(state: HermesTransportState) {
            if (isCurrent()) listener.onState(state)
        }

        override fun onFrame(frame: HermesServerFrame) {
            if (isCurrent()) listener.onFrame(frame)
        }

        override fun onFailure(message: String) {
            if (isCurrent()) listener.onFailure(message)
        }
    }

    companion object {
        /** A host that would not hand out a ticket has no `/api/ws` for this client. */
        const val NO_TICKET_REASON = "The server did not hand out a socket ticket."
    }
}
