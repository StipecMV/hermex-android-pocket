package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.transport.HermesServerFrame
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * The canonical snapshot's prompts as server-request envelopes (iOS `HermesCanonicalPrompts`,
 * `HermesCanonicalProtocol.swift:152-172`, #379): a canonical host keeps its approval and clarify
 * prompts in `prompts` rather than in `open_requests`, each one a `{prompt_id, kind,
 * execution_generation, …}` object. [projecting] adds each to `open_requests` in the
 * server-request shape the chat's card path reads, leaving a snapshot that holds no prompt
 * untouched.
 */
internal object HermesCanonicalPrompts {
    private val KINDS = setOf("approval", "clarify")

    /**
     * The envelope for one prompt of [sessionId] (iOS `envelope`): its `prompt_id` as the envelope
     * id (and an approval's `request_id`), its generation kept for the answer, and the prompt's own
     * keys under `params` with `kind`/`prompt_id` lifted out. Null for anything else.
     */
    fun envelope(prompt: JsonObject, sessionId: String): JsonObject? {
        val id = (prompt["prompt_id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.takeIf { it.isNotEmpty() } ?: return null
        val kind = (prompt["kind"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        if (kind !in KINDS) return null
        val generation = (prompt["execution_generation"] as? JsonPrimitive)
            ?.takeIf { !it.isString }?.intOrNull ?: return null
        val params = buildJsonObject {
            prompt.forEach { (key, value) -> if (key != "kind" && key != "prompt_id") put(key, value) }
            put("session_id", sessionId)
            if (kind == "approval") put("request_id", id)
        }
        return buildJsonObject {
            put("id", id)
            put("method", kind)
            put("params", params)
        }
    }

    /**
     * [snapshot] with its `prompts` added to its `open_requests`, which a canonical snapshot keeps
     * for server requests only; unchanged when it holds no prompt (iOS `projecting`).
     */
    fun projecting(snapshot: JsonObject, sessionId: String): JsonObject {
        val prompts = (snapshot["prompts"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.let { prompt -> envelope(prompt, sessionId) } }
        if (prompts.isEmpty()) return snapshot
        val existing = snapshot["open_requests"] as? JsonArray
        val merged = JsonArray((existing?.toList() ?: emptyList()) + prompts)
        return JsonObject(snapshot + ("open_requests" to merged))
    }

    /** `params.execution_generation` of a projected or live server-request envelope, or null. */
    fun executionGeneration(params: JsonObject): Int? =
        (params["execution_generation"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

    /** A projected envelope's `{id, method, params}`, or null when the row is not one. */
    fun frame(row: JsonElement): HermesServerFrame.ServerRequest? {
        val envelope = row as? JsonObject ?: return null
        val id = (envelope["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        val method = (envelope["method"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        val params = envelope["params"] as? JsonObject ?: return null
        return HermesServerFrame.ServerRequest(
            id = id,
            method = method,
            params = params,
            executionGeneration = executionGeneration(params),
        )
    }
}
