package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.ui.bots.BotProfileReply
import com.uzairansar.hermex.ui.bots.BotProfileWire
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * [BotProfileWire] over the app's host socket: one `profiles.describe` or `profiles.configure`
 * per call, the host's own answer as `result`.
 *
 * The bridge holds no state and retries nothing: a socket that cannot carry the frame right now
 * answers [BotProfileReply.Refused], so the editor keeps the draft and says so instead of showing
 * a write that never happened (iOS `BotProfileEditor` cancels rather than retries).
 */
class HermesSocketProfileCalls(private val transport: ChatHostTransport) : BotProfileWire {

    override suspend fun call(request: HermesHostRequest): BotProfileReply {
        val settled = AtomicBoolean(false)
        return suspendCancellableCoroutine { continuation ->
            fun settle(reply: BotProfileReply) {
                if (settled.compareAndSet(false, true)) continuation.resume(reply)
            }
            continuation.invokeOnCancellation { settled.set(true) }
            val sent = transport.send(request.method, request.params) { frame ->
                when (frame) {
                    is HermesServerFrame.Response -> settle(BotProfileReply.Answered(frame.result))
                    is HermesServerFrame.Failure -> settle(BotProfileReply.Refused(frame.error.refusal()))
                    is HermesServerFrame.Event -> Unit
                    is HermesServerFrame.ServerRequest -> Unit
                }
            }
            if (sent == null) settle(BotProfileReply.Refused(NOT_CONNECTED))
        }
    }

    /** The host's `error.message`, else `error.data.detail`, else a plain sentence. */
    private fun JsonObject.refusal(): String =
        text("message")
            ?: (this["data"] as? JsonObject)?.text("detail")
            ?: FAILED

    private fun JsonObject.text(name: String): String? =
        (this[name] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }

    private companion object {
        const val NOT_CONNECTED = "Not connected to the host."
        const val FAILED = "The host refused that change."
    }
}
