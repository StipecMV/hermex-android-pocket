package com.uzairansar.hermex.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * What fills a Hermes chat's context window (iOS `HermesContextBreakdown`,
 * `ContextWindowSnapshot.swift:135-168`, #1933): the host's `session.context_breakdown` reply.
 *
 * Rows without an `id` or with negative tokens are dropped, a missing category label falls back
 * to its id, and `color`/`path` are ignored. File rows without a label are dropped, a negative
 * `est_tokens` reads as 0 and a missing `loaded` reads as loaded.
 */
data class HermesContextBreakdown(
    val categories: List<Category>,
    val estimatedTotal: Int,
    val files: List<ContextFile>,
    val snapshot: ContextWindowSnapshot?,
    val isEstimated: Boolean,
) {
    data class Category(
        val id: String,
        val label: String,
        val tokens: Int,
    )

    data class ContextFile(
        val id: Int,
        val label: String,
        val tokens: Int,
        val isLoaded: Boolean,
    )

    companion object {
        fun fromReply(reply: JsonObject): HermesContextBreakdown {
            val categories = ((reply["categories"] as? JsonArray) ?: JsonArray(emptyList()))
                .mapNotNull { element ->
                    val row = element as? JsonObject ?: return@mapNotNull null
                    val id = row.stringOrNull("id")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    val tokens = row.intOrNull("tokens")?.takeIf { it >= 0 } ?: return@mapNotNull null
                    val label = row.stringOrNull("label")?.takeIf { it.isNotEmpty() } ?: id
                    Category(id = id, label = label, tokens = tokens)
                }
            val estimatedTotal = reply.intOrNull("estimated_total") ?: categories.sumOf { it.tokens }
            val files = ((reply["context_files"] as? JsonArray) ?: JsonArray(emptyList()))
                .mapNotNull { element ->
                    val row = element as? JsonObject ?: return@mapNotNull null
                    val label = row.stringOrNull("label")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    Triple(
                        label,
                        maxOf(row.intOrNull("est_tokens") ?: 0, 0),
                        row.flagOrNull("loaded") != false,
                    )
                }
                .mapIndexed { index, (label, tokens, isLoaded) ->
                    ContextFile(id = index, label = label, tokens = tokens, isLoaded = isLoaded)
                }
            return HermesContextBreakdown(
                categories = categories,
                estimatedTotal = estimatedTotal,
                files = files,
                snapshot = contextWindow(reply),
                isEstimated = reply.flagOrNull("context_estimated") == true,
            )
        }

        /** The same reply under a more general name, for callers that receive it as JSON. */
        fun fromJson(reply: JsonObject): HermesContextBreakdown = fromReply(reply)

        /**
         * The reply's `context_used`/`context_max` as a window snapshot (iOS
         * `HermesChatTurnCoordinator.contextWindow`, `:1741-1746`): nil when either is missing or
         * the window has no positive length. Input/output counts ride along when present.
         */
        fun contextWindow(reply: JsonObject): ContextWindowSnapshot? {
            val used = reply.intOrNull("context_used") ?: return null
            val length = reply.intOrNull("context_max")?.takeIf { it > 0 } ?: return null
            return ContextWindowSnapshot(
                contextLength = length,
                lastPromptTokens = used,
                inputTokens = reply.intOrNull("input"),
                outputTokens = reply.intOrNull("output"),
            )
        }
    }
}

private fun JsonObject.stringOrNull(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private fun JsonObject.intOrNull(key: String): Int? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (primitive.isString) return null
    primitive.intOrNull?.let { return it }
    // iOS `BotJSON.integer` reads `Int(exactly: Double)`: an integral JSON number such as 7.0
    // still counts, a fractional one does not.
    val number = primitive.content.toDoubleOrNull() ?: return null
    if (!number.isFinite() || number < Int.MIN_VALUE || number > Int.MAX_VALUE) return null
    return number.toInt().takeIf { it.toDouble() == number }
}

private fun JsonObject.flagOrNull(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
