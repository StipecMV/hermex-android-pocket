package com.uzairansar.hermex.data.settings

import com.uzairansar.hermex.data.transport.ChatHostTransport
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesTransportState
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

/**
 * A refusal the host sent as a JSON-RPC failure frame. [code] is the host's `error.code`, which is
 * what iOS matches on (`BotFailure.rejected(code)`): -32601 means the method is missing, 4031 and
 * 4032 name Connected Apps' dead ends, 5026 a plugin refusal. [message] is the host's own sentence.
 */
class HostCallRefusal(val code: Int?, message: String) : Exception(message)

/**
 * A REST refusal the host explained, carrying its own `detail` sentence, as iOS
 * `HermesCronClient.accepted` throws its refusal (the settings screens show the host's words).
 */
class SettingsRefusal(message: String, val statusCode: Int? = null) : Exception(message)

/**
 * The settings pages' REST failure as the host worded it: a 4xx `{detail}` becomes a
 * [SettingsRefusal], anything else stays the [com.uzairansar.hermex.core.network.ApiError] so the
 * network and HTTP copy stays unchanged.
 */
fun settingsFailure(error: Throwable): Throwable {
    val http = error as? com.uzairansar.hermex.core.network.ApiError.Http ?: return error
    if (http.statusCode !in 400..499) return error
    val body = http.body.orEmpty()
    val detail = runCatching {
        val root = com.uzairansar.hermex.core.network.HermesJson.parseToJsonElement(body) as? JsonObject
        root?.text("detail")?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()
    return if (detail != null) SettingsRefusal(detail, http.statusCode) else error
}

/** One JSON-RPC call to the Hermes host, the iOS `BotClient` call as the settings pages use it. */
interface HermesHostRpc {
    suspend fun call(method: String, params: JsonObject, timeoutMillis: Long = DEFAULT_CALL_TIMEOUT_MILLIS): JsonObject

    companion object {
        const val DEFAULT_CALL_TIMEOUT_MILLIS = 30_000L
    }
}

/**
 * [HermesHostRpc] over the app's gateway socket, minted for each call the way iOS `BotClient`
 * dials before every call: open, wait for `gateway.ready`, send one call, close. A host that never
 * becomes ready or doesn't answer in time is an [IOException]; a refusal frame is a
 * [HostCallRefusal].
 */
class HermesSocketHostRpc(
    private val openTransport: () -> ChatHostTransport,
    private val readyTimeoutMillis: Long = READY_TIMEOUT_MILLIS,
) : HermesHostRpc {

    override suspend fun call(method: String, params: JsonObject, timeoutMillis: Long): JsonObject {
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
            val isReady = if (transport.state is HermesTransportState.Ready) {
                true
            } else {
                withTimeoutOrNull(readyTimeoutMillis) { ready.await() } == true
            }
            if (!isReady) throw IOException("The host socket is not ready.")

            val reply = CompletableDeferred<JsonObject>()
            val sent = transport.send(method, params) { frame ->
                when (frame) {
                    is HermesServerFrame.Response -> reply.complete(frame.result as? JsonObject ?: JsonObject(emptyMap()))
                    is HermesServerFrame.Failure -> reply.completeExceptionally(frame.error.toRefusal())
                    is HermesServerFrame.Event, is HermesServerFrame.ServerRequest -> Unit
                }
            }
            if (sent == null) throw IOException("The host socket cannot carry $method.")
            return withTimeoutOrNull(timeoutMillis) { reply.await() }
                ?: throw IOException("The host did not answer $method.")
        } finally {
            transport.close(CLOSE_REASON)
        }
    }

    private fun JsonObject.toRefusal(): HostCallRefusal {
        val code = integer("code")
        val message = text("message")?.trim()?.takeIf { it.isNotEmpty() }
            ?: fields("data")?.text("detail")?.trim()?.takeIf { it.isNotEmpty() }
            ?: "The host refused the request."
        return HostCallRefusal(code, message)
    }

    private companion object {
        const val READY_TIMEOUT_MILLIS = 8_000L
        const val CLOSE_REASON = "settings call finished"
    }
}
