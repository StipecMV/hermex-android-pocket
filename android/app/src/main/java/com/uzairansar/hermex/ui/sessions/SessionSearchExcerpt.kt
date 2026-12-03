package com.uzairansar.hermex.ui.sessions

/**
 * One content-search excerpt to show under a session row, paired with the query that produced
 * it so the row can bold the matched ranges (iOS 2.2.0 `SessionSearchExcerpt.swift`).
 *
 * [text] is the server's `match_preview`: a redacted, whitespace-collapsed window of the
 * matched message, already elided with `...` on either side when it was cut. The host does the
 * cutting, so this file never adds an ellipsis of its own. Servers older than the upstream
 * commit that added `_session_search_preview` omit the field, so no excerpt is built at all.
 */
data class SessionSearchExcerpt(
    val text: String,
    val query: String,
    /** The host's own marked runs, when its snippet carried `>>>`/`<<<` marks. */
    private val marked: List<Span>? = null,
) {
    /** One run of the excerpt as shown: [text] is bolded when [isMatch]. */
    data class Span(val text: String, val isMatch: Boolean)

    /**
     * The excerpt with every occurrence of [query] bolded, or a Hermes snippet's marked matches.
     *
     * Matching is case-insensitive, so a row bolds the same span the server matched. Diacritics
     * are *not* folded: the server matched the query literally, so folding them here would bold
     * a span the server never treated as the hit. When redaction has replaced the match, nothing
     * is bolded and the plain excerpt still shows.
     */
    val highlighted: List<Span> = marked ?: queryMatches(text, query)

    companion object {
        fun fromText(text: String, query: String): SessionSearchExcerpt =
            SessionSearchExcerpt(displayText(text), query)

        /**
         * A Hermes search snippet: the host's FTS `snippet()` text, with `>>>` before and `<<<`
         * after each match. The marked spans are bolded and the marks never show, so [text] is
         * plain. A snippet without marks (the host's substring search, for scripts FTS can't
         * split) bolds the query instead, as a server excerpt does.
         */
        fun fromHermesSnippet(snippet: String, query: String): SessionSearchExcerpt {
            val body = displayText(snippet)
            val spans = mutableListOf<Span>()
            val text = StringBuilder()
            var isMatch = false
            var hasMarks = false
            var cursor = 0

            while (cursor < body.length) {
                val open = body.indexOf(OPEN_MARK, cursor)
                val close = body.indexOf(CLOSE_MARK, cursor)
                val mark = listOf(open, close).filter { it >= 0 }.minOrNull()
                val pieceEnd = mark ?: body.length

                if (pieceEnd > cursor) {
                    val piece = body.substring(cursor, pieceEnd)
                    text.append(piece)
                    spans += Span(piece, isMatch)
                }

                if (mark == null) break

                // A stray mark only ends or starts the bolding; it is never shown either.
                isMatch = mark == open
                hasMarks = true
                cursor = mark + MARK_LENGTH
            }

            return SessionSearchExcerpt(
                text = text.toString(),
                query = query,
                marked = spans.takeIf { hasMarks },
            )
        }

        /**
         * The server previews the raw stored message text, so an excerpt taken from a
         * serialized tool result arrives carrying that JSON's escapes:
         * `...0% /\n---\nRAM: 8.0 GB", "exit_code": 0,...`. Those two-character escapes
         * become spaces and runs of whitespace collapse, so the one line reads instead of
         * showing its own punctuation.
         *
         * A Windows path (`C:\new`) is the false positive this accepts. It is worth it for a
         * truncated preview line that is never used as data, and the alternative — guessing
         * whether the excerpt "is JSON" — misfires in both directions.
         */
        internal fun displayText(raw: String): String {
            var text = raw
            for (escape in listOf("\\r\\n", "\\n", "\\r", "\\t")) {
                text = text.replace(escape, " ")
            }

            return text.splitWhitespaceRuns().joinToString(" ")
        }

        /**
         * `split(whereSeparator: \.isWhitespace)` from the Swift file: runs of whitespace split
         * the line and empty pieces drop, so the result is trimmed and single-spaced.
         */
        private fun String.splitWhitespaceRuns(): List<String> {
            val pieces = mutableListOf<String>()
            val current = StringBuilder()

            for (character in this) {
                if (character.isWhitespace()) {
                    if (current.isNotEmpty()) {
                        pieces += current.toString()
                        current.clear()
                    }
                } else {
                    current.append(character)
                }
            }

            if (current.isNotEmpty()) pieces += current.toString()
            return pieces
        }

        private fun queryMatches(text: String, query: String): List<Span> {
            if (query.isEmpty()) return listOf(Span(text, false))

            val spans = mutableListOf<Span>()
            var cursor = 0

            while (cursor < text.length) {
                val index = text.indexOf(query, cursor, ignoreCase = true)
                if (index < 0) break

                if (index > cursor) {
                    spans += Span(text.substring(cursor, index), false)
                }

                spans += Span(text.substring(index, index + query.length), true)
                cursor = index + query.length
            }

            if (cursor < text.length) {
                spans += Span(text.substring(cursor), false)
            }

            return spans
        }

        private const val OPEN_MARK = ">>>"
        private const val CLOSE_MARK = "<<<"
        private const val MARK_LENGTH = 3
    }
}
