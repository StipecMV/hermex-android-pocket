package com.uzairansar.hermex.ui.chat

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * A passage the user explicitly selected from a completed response.
 *
 * Quotes stay separate from typed text so pasted Markdown never turns into a quote. The stable
 * id also lets identical passages remain distinct and be removed one at a time.
 *
 * Android port of iOS `ComposerQuote` (`HermesMobile/Features/Chat/ComposerQuote.swift`, v2.2.0,
 * issue #337).
 */
data class ComposerQuote(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
) {
    /** A single-line label for the chip. The full passage remains in [text]. */
    val preview: String
        get() {
            val collapsed = text
                .trim()
                .split(WHITESPACE)
                .filter { it.isNotEmpty() }
                .joinToString(" ")
            if (collapsed.codePointCount(0, collapsed.length) <= MAX_PREVIEW_CHARACTERS) return collapsed
            val end = collapsed.offsetByCodePoints(0, MAX_PREVIEW_CHARACTERS - 1)
            return collapsed.substring(0, end) + "…"
        }

    private companion object {
        const val MAX_PREVIEW_CHARACTERS = 72
        val WHITESPACE = Regex("\\s+")
    }
}

/** The user-editable parts of one persisted composer draft. */
data class ComposerDraftContent(
    val text: String,
    val quotes: List<ComposerQuote>,
) {
    val isEmpty: Boolean
        get() = text.isEmpty() && quotes.isEmpty()

    companion object {
        val empty = ComposerDraftContent(text = "", quotes = emptyList())
    }
}

/**
 * Converts explicit quote metadata into the ordinary Markdown text understood by the existing
 * chat endpoints. Copied 1:1 from iOS `ComposerQuoteMessageFormatter`.
 */
object ComposerQuoteMessageFormatter {
    fun message(text: String, quotes: List<ComposerQuote>): String {
        val quotedPassages = quotes.map { quote ->
            quote.text
                .split('\n')
                .joinToString("\n") { line -> if (line.isEmpty()) ">" else "> $line" }
        }
        val parts = quotedPassages + if (text.isEmpty()) emptyList() else listOf(text)
        return parts.joinToString("\n\n")
    }
}

/**
 * Persists quotes as the same `{id, text}` records iOS `ChatDraftStore` writes.
 *
 * A malformed record is dropped element by element, so one damaged quote never discards the
 * rest of the draft (iOS `ChatDraftStore`'s `FailableQuote`). Pure so the JSON shape is unit
 * tested without Android storage.
 */
object ComposerQuotePersistence {
    fun encode(quotes: List<ComposerQuote>): List<JsonElement> = quotes.map { quote ->
        buildJsonObject {
            put("id", quote.id)
            put("text", quote.text)
        }
    }

    fun decode(records: List<JsonElement>): List<ComposerQuote> = records.mapNotNull { record ->
        val objectValue = record as? JsonObject ?: return@mapNotNull null
        val id = normalizedId(objectValue["id"] as? JsonPrimitive) ?: return@mapNotNull null
        val text = (objectValue["text"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content
            ?.takeIf { it.isNotEmpty() }
            ?: return@mapNotNull null
        ComposerQuote(id = id, text = text)
    }

    private fun normalizedId(value: JsonPrimitive?): String? {
        if (value == null || !value.isString) return null
        val trimmed = value.content.trim()
        if (trimmed.isEmpty()) return null
        return runCatching { UUID.fromString(trimmed).toString() }.getOrNull()
    }
}
