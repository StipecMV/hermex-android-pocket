package com.uzairansar.hermex.ui.sessions

/**
 * One content-search excerpt shown under a session row, paired with the query that
 * produced it so the row can bold the matched ranges.
 *
 * [text] is the server's `match_preview` (iOS `SessionSearchExcerpt.swift`): a redacted,
 * whitespace-collapsed window of the matched message, already elided with `...` where it
 * was cut. Hosts older than the commit that added the field omit it, so no excerpt is
 * built at all.
 */
data class SessionSearchExcerpt(
    val text: String,
    val query: String,
) {
    /** [text] split into plain and matched runs, for an underlined/bold rendering. */
    val segments: List<SearchExcerptSegment>
        get() = highlight(text, query)

    companion object {
        /** Builds an excerpt, or null when the reply carried no preview to show. */
        fun from(matchPreview: String?, query: String): SessionSearchExcerpt? {
            val displayText = displayText(matchPreview ?: return null)
            if (displayText.isEmpty()) return null
            return SessionSearchExcerpt(text = displayText, query = query.trim())
        }

        /**
         * The server previews the raw stored message text, so an excerpt taken from a
         * serialized tool result arrives carrying that JSON's escapes
         * (`...0% /\\n---\\nRAM: 8.0 GB", "exit_code": 0,...`). Those two-character
         * escapes become spaces and runs of whitespace collapse, so the one line reads
         * instead of showing its own punctuation (iOS `displayText`).
         */
        fun displayText(raw: String): String {
            var text = raw
            for (escape in listOf("\\r\\n", "\\n", "\\r", "\\t")) {
                text = text.replace(escape, " ")
            }
            return text.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        }

        /**
         * Every occurrence of [query] becomes a matched run. Matching is case-insensitive
         * and literal — the server matched the query literally, so diacritics are not
         * folded and a span it never treated as the hit is never bolded. An empty query
         * yields the plain text.
         */
        fun highlight(text: String, query: String): List<SearchExcerptSegment> {
            if (query.isEmpty()) return listOf(SearchExcerptSegment(text, isMatch = false))
            val segments = mutableListOf<SearchExcerptSegment>()
            var cursor = 0
            while (cursor < text.length) {
                val match = text.indexOf(query, startIndex = cursor, ignoreCase = true)
                if (match < 0 || query.length == 0) break
                if (match > cursor) segments += SearchExcerptSegment(text.substring(cursor, match), isMatch = false)
                segments += SearchExcerptSegment(text.substring(match, match + query.length), isMatch = true)
                cursor = match + query.length
            }
            if (cursor < text.length) segments += SearchExcerptSegment(text.substring(cursor), isMatch = false)
            return segments.ifEmpty { listOf(SearchExcerptSegment(text, isMatch = false)) }
        }
    }
}

/** One run of excerpt text; [isMatch] is the stretch the server matched. */
data class SearchExcerptSegment(
    val text: String,
    val isMatch: Boolean,
)
