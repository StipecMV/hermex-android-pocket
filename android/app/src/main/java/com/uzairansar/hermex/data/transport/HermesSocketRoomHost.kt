package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.data.repository.BotRoomHost
import com.uzairansar.hermex.data.repository.BotRoomHostReply
import com.uzairansar.hermex.transport.HermesHandshakePolicy
import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesTransportState
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * [BotRoomHost] over a room screen's own host socket: [open] dials it and waits for
 * `gateway.ready`, [call] writes one request once the host is ready, [close] ends the socket
 * when the room goes away (iOS `BotClient` / `BotProfileEditor.close()`).
 *
 * One call, one answer — exactly `HermesSocketBotModelCalls`' bridge shape — because a room
 * reader writes one command at a time under its `busy` lock (`BotRoomReader.command`). A socket
 * that cannot be readied or carry the call is [BotRoomHostReply.Unsent], never a thrown refusal,
 * so the reader never mistakes "nothing left" for "the host said no".
 */
class HermesSocketRoomHost(
    private val transport: ChatHostTransport,
) : BotRoomHost, ChatHostTransport.Listener {

    private val lock = Any()

    /** The handshake of the socket this bridge opened; null before [open] and after [close]. */
    private var handshake: CompletableDeferred<Boolean>? = null

    /** Dials the socket if it is closed; idempotent once ready or still handshaking. */
    override suspend fun open() {
        awaitHandshake()
    }

    override suspend fun call(request: HermesHostRequest): BotRoomHostReply {
        if (!awaitHandshake()) return BotRoomHostReply.Unsent
        val settled = AtomicBoolean(false)
        return suspendCancellableCoroutine { continuation ->
            fun settle(reply: BotRoomHostReply) {
                if (settled.compareAndSet(false, true)) continuation.resume(reply)
            }
            continuation.invokeOnCancellation { settled.set(true) }
            val sent = transport.send(request.method, request.params) { frame ->
                when (frame) {
                    is HermesServerFrame.Response -> settle(BotRoomHostReply.Answered(frame.result))
                    is HermesServerFrame.Failure -> settle(
                        BotRoomHostReply.Failed(
                            code = frame.error.at("code"),
                            // A room's refusals keep their room reason (`HermesGateway.swift:529`).
                            reason = frame.error.data()?.text("reason"),
                            message = frame.error.text("message") ?: frame.error.data()?.text("detail"),
                        ),
                    )
                    is HermesServerFrame.Event -> Unit
                    is HermesServerFrame.ServerRequest -> Unit
                }
            }
            if (sent == null) settle(BotRoomHostReply.Unsent)
        }
    }

    /** Ends the socket this bridge opened; pending handshakes settle as unsent. */
    override fun close() {
        val pending = synchronized(lock) { handshake.also { handshake = null } }
        pending?.complete(false)
        transport.close("bot room closed")
    }

    /** True once the host can take calls: already ready, or opened here and answered `gateway.ready`. */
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

    private fun JsonObject.data(): JsonObject? =
        get("data")?.let { runCatching { it.jsonObject }.getOrNull() }

    private fun JsonObject.text(name: String): String? =
        get(name)?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
            ?.trim()?.takeIf { it.isNotEmpty() && it != "null" }

    private fun JsonObject.at(name: String): Int? =
        get(name)?.let { runCatching { it.jsonPrimitive.intOrNull }.getOrNull() }
}
