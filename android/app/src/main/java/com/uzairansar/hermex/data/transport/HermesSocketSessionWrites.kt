package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.transport.HermesHostCallFailure
import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesTransportState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/** The host's answer to one session write (create, title, delete or branch). */
sealed interface HermesSessionWriteReply {
    /** The host's `result` object; the caller reads the new session id from it. */
    data class Answered(val result: JsonObject) : HermesSessionWriteReply

    /** The host refused the call; nothing was written. */
    data class Refused(val failure: HermesHostCallFailure) : HermesSessionWriteReply

    /** The socket could not carry the frame: not ready, or gone before the write. */
    data object NotConnected : HermesSessionWriteReply
}

/**
 * The session list's write wire over the host's `/api/ws` gateway (iOS
 * `HermesSessionActions` / `HermesGateway.send`). One call per frame, no retries: a write that
 * was not answered is reported so the screen keeps its state instead of showing a change that
 * never happened.
 */
interface HermesSessionWriteWire {
    suspend fun call(request: HermesHostRequest): HermesSessionWriteReply
}

/**
 * [HermesSessionWriteWire] over the app's host socket: one `session.create` / `session.title` /
 * `session.delete` / `session.branch` per call, the host's own answer as `result`.
 *
 * A fresh socket per write is enough (like the session list's other one-shot reads); the write
 * dials, waits for `gateway.ready`, sends the frame and closes, so a host that never becomes
 * ready reports [HermesSessionWriteReply.NotConnected] rather than hanging the list.
 */
class HermesSocketSessionWrites(
    private val openTransport: () -> ChatHostTransport,
    private val timeoutMillis: Long = CALL_TIMEOUT_MILLIS,
) : HermesSessionWriteWire {

    override suspend fun call(request: HermesHostRequest): HermesSessionWriteReply =
        withTimeoutOrNull<HermesSessionWriteReply>(timeoutMillis) {
            val transport = openTransport()
            try {
                val ready = CompletableDeferred<Boolean>()
                transport.open(
                    object : ChatHostTransport.Listener {
                        override fun onState(state: HermesTransportState) {
                            if (state is HermesTransportState.Ready) ready.complete(true)
                        }

                        override fun onFrame(frame: HermesServerFrame) = Unit

                        override fun onFailure(message: String) {
                            ready.complete(false)
                        }
                    },
                )
                val isReady = transport.state is HermesTransportState.Ready || ready.await()
                if (!isReady) return@withTimeoutOrNull HermesSessionWriteReply.NotConnected

                val settled = AtomicBoolean(false)
                suspendCancellableCoroutine { continuation ->
                    fun settle(reply: HermesSessionWriteReply) {
                        if (settled.compareAndSet(false, true)) continuation.resume(reply)
                    }
                    continuation.invokeOnCancellation { settled.set(true) }
                    val sent = transport.send(request.method, request.params) { frame ->
                        when (frame) {
                            is HermesServerFrame.Response -> settle(
                                HermesSessionWriteReply.Answered(frame.result as? JsonObject ?: JsonObject(emptyMap())),
                            )

                            is HermesServerFrame.Failure -> settle(
                                HermesSessionWriteReply.Refused(frame.error.failure()),
                            )

                            is HermesServerFrame.Event -> Unit
                            is HermesServerFrame.ServerRequest -> Unit
                        }
                    }
                    if (sent == null) settle(HermesSessionWriteReply.NotConnected)
                }
            } finally {
                transport.close(CLOSE_REASON)
            }
        } ?: HermesSessionWriteReply.NotConnected

    /**
     * The JSON-RPC error as [HermesHostCallFailure]: `code` from the error object, and the
     * canonical host's `data.reason` / dashboard's `data.detail` (iOS `HermesGateway`'s
     * `BotSettingFailure` reads the same field names, as `HostChatSession.call` does).
     */
    private fun JsonObject.failure(): HermesHostCallFailure {
        val data = this["data"] as? JsonObject
        return HermesHostCallFailure(
            code = (this["code"] as? JsonPrimitive)?.let {
                it.intOrNull ?: it.contentOrNull?.trim()?.toIntOrNull()
            },
            reason = data.text("reason"),
            detail = data.text("detail"),
        )
    }

    private fun JsonObject?.text(name: String): String? =
        (this?.get(name) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }

    private companion object {
        const val CLOSE_REASON = "session write finished"

        /** A gateway that cannot carry one write this soon is not usable for the list. */
        const val CALL_TIMEOUT_MILLIS = 10_000L
    }
}
