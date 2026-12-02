package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.data.repository.BotModelHost
import com.uzairansar.hermex.data.repository.BotModelHostReply
import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesServerFrame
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
 * One call, one id, the host's answer or its error; the bridge holds no Profile state, so the
 * sheet can open and close it per edit. A socket that cannot carry the call right now is
 * [BotModelHostReply.Unsent], never a thrown failure, so an unreachable host reads as
 * "could not reach it" rather than as a host refusal that never happened.
 */
class HermesSocketBotModelCalls(
    private val transport: ChatHostTransport,
) : BotModelHost {

    override suspend fun call(request: HermesHostRequest): BotModelHostReply {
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
                }
            }
            if (sent == null) settle(BotModelHostReply.Unsent)
        }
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
