package com.uzairansar.hermex.transport

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
}

object HermesFrameCodec {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Decodes one text frame. Returns null for anything that is neither a response nor an event
     * — the transport treats unknown frames as noise, mirroring iOS `HermesGateway.handle`.
     */
    fun decode(frame: String): HermesServerFrame? {
        val root = runCatching { json.parseToJsonElement(frame).jsonObject }.getOrNull() ?: return null
        val id = root["id"]?.jsonPrimitive?.longOrNull
        if (id != null) {
            root["error"]?.let { error -> return HermesServerFrame.Failure(id, error.jsonObject) }
            val result = root["result"] ?: return null
            return HermesServerFrame.Response(id, result)
        }
        val method = root["method"]?.jsonPrimitive?.contentOrNullSafe() ?: return null
        if (method != HermesMethod.EventMethod) return null
        val params = root["params"]?.jsonObject ?: JsonObject(emptyMap())
        val type = params["type"]?.jsonPrimitive?.contentOrNullSafe() ?: return null
        val payload = params["payload"]?.let { runCatching { it.jsonObject }.getOrNull() } ?: JsonObject(emptyMap())
        return HermesServerFrame.Event(type = type, payload = payload, raw = params)
    }

    private fun kotlinx.serialization.json.JsonPrimitive.contentOrNullSafe(): String? =
        runCatching { content }.getOrNull()?.takeIf { it.isNotBlank() }
}
