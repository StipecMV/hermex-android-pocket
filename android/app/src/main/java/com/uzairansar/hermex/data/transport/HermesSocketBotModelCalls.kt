package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.data.repository.BotModelHost
import com.uzairansar.hermex.data.repository.BotModelHostReply
import com.uzairansar.hermex.transport.HermesHandshakePolicy
import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesTransportState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * [BotModelHost] over the app's host socket, the same one the chat and Move ride
 * (iOS `BotClient` / `HermesGateway.send`).
 *
 * The bridge owns the socket's lifetime the way iOS `BotProfileEditor` owns its `BotClient`:
 * [open] dials it and waits for `gateway.ready`, [call] writes one request once the host is
 * ready, and [close] ends the socket when the sheet goes away. A socket that cannot be readied
 * or carry the call is [BotModelHostReply.Unsent], never a thrown failure, so an unreachable
 * host reads as "could not reach it" rather than as a host refusal that never happened.
 *
 * One call, one id, the host's answer or its error; nothing is written before the handshake
 * (`HermesSocketClient.send` refuses that state, and a Profile write must never overtake
 * `client.capabilities`, iOS `BotClient.connect()`).
 */
class HermesSocketBotModelCalls(
    private val transport: ChatHostTransport,
) : BotModelHost, ChatHostTransport.Listener {

    private val lock = Any()

    /** The handshake of the socket this bridge opened; null before [open] and after [close]. */
    private var handshake: CompletableDeferred<Boolean>? = null

    /**
     * Dials the socket if it is closed. Idempotent: a bridge that already holds a ready socket,
     * or one still handshaking, does nothing (iOS `BotClient.connect()` on an open client).
     */
    fun open() {
        synchronized(lock) {
            if (HermesHandshakePolicy.maySend(transport.state)) return
            if (handshake?.isActive == true) return
            handshake = CompletableDeferred()
        }
        transport.open(this)
    }

    /** Ends the socket this bridge opened (iOS `BotProfileEditor.close()`). */
    override fun close() {
        val pending = synchronized(lock) { handshake.also { handshake = null } }
        pending?.complete(false)
        transport.close("bot model sheet closed")
    }

    override suspend fun call(request: HermesHostRequest): BotModelHostReply {
        if (!awaitHandshake()) return BotModelHostReply.Unsent
        val settled = AtomicBoolean(false)
        return suspendCancellableCoroutine { continuation ->
            fun settle(reply: BotModelHostReply) {
                if (settled.compareAndSet(false, true)) continuation.resume(reply)
            }
            continuation.invokeOnCancellation { settled.set(true) }
            val sent = transport.send(request.method, request.params) { frame ->
                when (frame) {
                    is HermesServerFrame.Response -> settle(BotModelHostReply.Answered(frame.result))
                    is HermesServerFrame.Failure -> settle(
                        BotModelHostReply.Failed(
                            code = frame.error.at("code"),
                            message = frame.error.text("message"),
                            detail = frame.error.detail(),
                        ),
                    )
                    is HermesServerFrame.Event -> Unit
                    is HermesServerFrame.ServerRequest -> Unit
                }
            }
            if (sent == null) settle(BotModelHostReply.Unsent)
        }
    }

    /**
     * True once the host can take calls: already ready, or opened here and answered
     * `gateway.ready`. A socket that drops, fails its ticket or is closed meanwhile settles the
     * wait as unsent, so the sheet says it could not reach the host.
     */
    private suspend fun awaitHandshake(): Boolean {
        val wait: CompletableDeferred<Boolean>
        var dial = false
        synchronized(lock) {
            if (HermesHandshakePolicy.maySend(transport.state)) return true
            val existing = handshake?.takeIf { it.isActive }
            if (existing != null) {
                wait = existing
            } else {
                wait = CompletableDeferred<Boolean>()
                handshake = wait
                dial = true
            }
        }
        if (dial) transport.open(this)
        return wait.await()
    }

    override fun onState(state: HermesTransportState) {
        when (state) {
            is HermesTransportState.Ready, is HermesTransportState.Attached ->
                synchronized(lock) { handshake }?.complete(true)

            HermesTransportState.Disconnected -> synchronized(lock) { handshake }?.complete(false)
            HermesTransportState.Connecting -> Unit
        }
    }

    override fun onFrame(frame: HermesServerFrame) = Unit

    override fun onFailure(message: String) {
        synchronized(lock) { handshake }?.complete(false)
    }
}

/** The host refusal's wording, preferring the `data.detail` iOS reads. */
private fun JsonObject.detail(): String? {
    val data = get("data")?.let { runCatching { it.jsonObject }.getOrNull() } ?: return null
    return data.text("detail")
}

private fun JsonObject.text(name: String): String? =
    get(name)?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

private fun JsonObject.at(name: String): Int? =
    get(name)?.let { runCatching { it.jsonPrimitive.intOrNull }.getOrNull() }
