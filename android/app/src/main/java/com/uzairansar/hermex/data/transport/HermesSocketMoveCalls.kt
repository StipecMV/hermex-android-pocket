package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.move.MoveHostCalls
import com.uzairansar.hermex.move.MoveHostReply
import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesServerFrame
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * [MoveHostCalls] over the app's host socket.
 *
 * A Move's folder write is the `session.workspace.move` RPC (#144), and the socket that carries it
 * is the same [ChatHostTransport] the chat uses (iOS `HermesGateway.send`). The bridge holds no
 * state: one call, one id, the host's answer or its error. A socket that cannot carry the call right
 * now is [MoveHostReply.Unsent], never a thrown failure, so the reconcile settles it like any lost
 * reply instead of reporting a refusal that never happened.
 */
class HermesSocketMoveCalls(private val transport: ChatHostTransport) : MoveHostCalls {

    override suspend fun call(request: HermesHostRequest): MoveHostReply {
        val settled = AtomicBoolean(false)
        return suspendCancellableCoroutine { continuation ->
            fun settle(reply: MoveHostReply) {
                if (settled.compareAndSet(false, true)) continuation.resume(reply)
            }
            continuation.invokeOnCancellation { settled.set(true) }
            val sent = transport.send(request.method, request.params) { frame ->
                when (frame) {
                    is HermesServerFrame.Response -> settle(MoveHostReply.Answered(frame.result))
                    is HermesServerFrame.Failure -> settle(
                        MoveHostReply.Failed(
                            code = frame.error.int("code"),
                            message = frame.error.text("message"),
                            detail = frame.error.detail(),
                        ),
                    )
                    is HermesServerFrame.Event -> Unit
                    is HermesServerFrame.ServerRequest -> Unit
                }
            }
            if (sent == null) settle(MoveHostReply.Unsent)
        }
    }

    private companion object {
        /** Host error payloads are the host's own JSON; unknown fields must not break the read. */
        val tolerantJson = Json { ignoreUnknownKeys = true; isLenient = true }

        fun JsonObject.text(name: String): String? =
            get(name)?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
                ?.trim()
                ?.takeIf { it.isNotEmpty() }

        fun JsonObject.int(name: String): Int? =
            get(name)?.let { runCatching { it.jsonPrimitive.intOrNull }.getOrNull() }

        /** The host words some refusals in `data.detail`, which is where iOS reads one. */
        fun JsonObject.detail(): String? {
            val data = get("data")?.let { runCatching { it.jsonObject }.getOrNull() } ?: return null
            return data.text("detail")
        }
    }
}
