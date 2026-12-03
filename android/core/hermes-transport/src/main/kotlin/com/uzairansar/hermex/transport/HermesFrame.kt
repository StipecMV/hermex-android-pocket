package com.uzairansar.hermex.transport

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** A client → host JSON-RPC 2.0 request. */
data class HermesRequest(
    val id: Long,
    val method: String,
    val params: JsonObject = JsonObject(emptyMap()),
) {
    fun encode(): String = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("method", method)
        put("params", params)
    }.toString()
}

/** A frame the host sent us. */
sealed interface HermesServerFrame {
    /** `{"jsonrpc":"2.0","id":n,"result":…}` */
    data class Response(val id: Long, val result: kotlinx.serialization.json.JsonElement) : HermesServerFrame

    /** `{"jsonrpc":"2.0","id":n,"error":{…}}` */
    data class Failure(val id: Long, val error: JsonObject) : HermesServerFrame

    /**
     * `{"jsonrpc":"2.0","method":"event","params":{"type":…,"payload":…}}`
     *
     * `type` is the host's event name (`gateway.ready`, `message.delta`, …); `payload` is the
     * event body, empty when the host sent none.
     */
    data class Event(
        val type: String,
        val payload: JsonObject,
        /** The whole `params` object: events carry `seq`, `admission_id` beside `payload`. */
        val raw: JsonObject = JsonObject(emptyMap()),
    ) : HermesServerFrame

    /**
     * `{"jsonrpc":"2.0","id":"req-1","method":"sudo","params":{…}}`
     *
     * A server→client request: the host is waiting on an answer from this socket, not a reply
     * to a call. iOS `HermesGateway.consume` forwards every frame with a string id and a method
     * untouched ("Server requests have string ids and no replay sequence",
     * `HermesGateway.swift:498-502`); `BotServerRequest` then classifies it.
     */
    data class ServerRequest(
        val id: String,
        val method: String,
        /** The whole `params`: `session_id`, `execution_generation` and the prompt's own keys. */
        val params: JsonObject = JsonObject(emptyMap()),
        /** `params.execution_generation`, kept so a canonical prompt's answer can echo it. */
        val executionGeneration: Int? = null,
    ) : HermesServerFrame
}

/**
 * The bare JSON-RPC response that answers a server request: `{"jsonrpc":"2.0","id":"req-1",
 * "result":{…}}` (iOS `HermesGateway.respond(toRequest:result:for:)`, `:280-297`). No reply
 * comes back; the host settles the request and withdraws the card with `request.cancel`.
 */
data class HermesServerAnswer(
    val requestId: String,
    val result: JsonObject,
) {
    fun encode(): String = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", requestId)
        put("result", result)
    }.toString()
}

object HermesFrameCodec {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Decodes one text frame. Returns null for anything that is neither a response, an event nor
     * a server request — the transport treats unknown frames as noise, mirroring iOS
     * `HermesGateway.consume`.
     *
     * The order is iOS's (`HermesGateway.swift:496-502`): an `event` is an event; a frame with a
     * **string** id and a method is a server→client request forwarded untouched; only then is a
     * numeric id read as the reply to one of our calls.
     */
    fun decode(frame: String): HermesServerFrame? {
        val root = runCatching { json.parseToJsonElement(frame).jsonObject }.getOrNull() ?: return null
        val method = root["method"]?.jsonPrimitive?.contentOrNullSafe()
        if (method == HermesMethod.EventMethod) {
            val params = root["params"]?.jsonObject ?: JsonObject(emptyMap())
            val type = params["type"]?.jsonPrimitive?.contentOrNullSafe() ?: return null
            val payload = params["payload"]?.let { runCatching { it.jsonObject }.getOrNull() } ?: JsonObject(emptyMap())
            return HermesServerFrame.Event(type = type, payload = payload, raw = params)
        }
        val stringId = root["id"]?.let { element ->
            (element as? kotlinx.serialization.json.JsonPrimitive)
                ?.takeIf { it.isString }
                ?.contentOrNullSafe()
        }
        if (stringId != null && method != null) {
            val params = root["params"]?.let { runCatching { it.jsonObject }.getOrNull() } ?: JsonObject(emptyMap())
            return HermesServerFrame.ServerRequest(
                id = stringId,
                method = method,
                params = params,
                executionGeneration = params["execution_generation"]?.jsonPrimitive?.intOrNull,
            )
        }
        val id = root["id"]?.jsonPrimitive?.longOrNull ?: return null
        root["error"]?.let { error -> return HermesServerFrame.Failure(id, error.jsonObject) }
        val result = root["result"] ?: return null
        return HermesServerFrame.Response(id, result)
    }

    private fun kotlinx.serialization.json.JsonPrimitive.contentOrNullSafe(): String? =
        runCatching { content }.getOrNull()?.takeIf { it.isNotBlank() }
}
