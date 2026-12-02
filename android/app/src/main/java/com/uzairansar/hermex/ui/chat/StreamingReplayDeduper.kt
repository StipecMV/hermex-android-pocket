package com.uzairansar.hermex.ui.chat

/**
 * Append-time de-duplication for replayed stream content (iOS 2.2.0
 * `deduplicatedReplayToken` / `deduplicatedReplayText`, commit ebb376bf).
 *
 * A reconnect asks the host to replay what it already sent, so a token that arrives on a replay
 * connection may repeat text that is already on screen — or restart in the middle of it. The
 * matcher walks a monotonically advancing prefix of the content the user can already see and
 * returns only the part of the token that is genuinely new.
 *
 * A normal stream cannot contain replayed content, so [isReplayConnection] false makes every
 * method a pass-through: no full-buffer reconstruction, no message lookup, no allocation. That is
 * the whole point of ebb376bf — the expensive comparison belongs to reconnects only.
 *
 * Not thread safe: the view-model calls it from the single stream collector.
 */
internal class StreamingReplayDeduper(
    val isReplayConnection: Boolean,
) {
    private var matchedAssistantPrefixLength = 0
    private var matchedReasoningPrefixLength = 0

    /**
     * The new part of [token] left after matching [existingContent] — the flushed transcript row
     * plus the pending pace buffer, which together are "everything received so far".
     */
    fun assistantToken(token: String, existingContent: String): String {
        if (!isReplayConnection) return token
        val deduplicated = deduplicated(token, existingContent, matchedAssistantPrefixLength)
        matchedAssistantPrefixLength = deduplicated.matchedPrefixLength
        return deduplicated.text
    }

    /** As [assistantToken], for the thinking row's `reasoning` events. */
    fun reasoningText(text: String, existingContent: String): String {
        if (!isReplayConnection) return text
        val deduplicated = deduplicated(text, existingContent, matchedReasoningPrefixLength)
        matchedReasoningPrefixLength = deduplicated.matchedPrefixLength
        return deduplicated.text
    }

    private fun deduplicated(
        text: String,
        existingContent: String,
        matchedPrefixLength: Int,
    ): Deduplicated {
        if (text.isEmpty()) return Deduplicated("", matchedPrefixLength)
        if (existingContent.isEmpty()) return Deduplicated(text, 0)

        // Still catching up with what the reconnect replayed in order: skip the token whole.
        val matchedLength = matchedPrefixLength.coerceIn(0, existingContent.length)
        val expectedReplayRemainder = existingContent.substring(matchedLength)
        if (expectedReplayRemainder.startsWith(text)) {
            val nextMatchedLength = matchedLength + text.length
            return Deduplicated("", if (nextMatchedLength >= existingContent.length) 0 else nextMatchedLength)
        }

        // The replay jumped past the point we had matched: keep only what is new.
        if (text.startsWith(expectedReplayRemainder)) {
            return Deduplicated(text.substring(expectedReplayRemainder.length), 0)
        }

        if (existingContent.endsWith(text) || existingContent.startsWith(text)) {
            return Deduplicated("", 0)
        }

        if (text.startsWith(existingContent)) {
            return Deduplicated(text.substring(existingContent.length), 0)
        }

        val maximumOverlap = minOf(existingContent.length, text.length)
        if (maximumOverlap <= 0) return Deduplicated(text, 0)
        for (overlapLength in maximumOverlap downTo 1) {
            if (existingContent.endsWith(text.substring(0, overlapLength))) {
                return Deduplicated(text.substring(overlapLength), 0)
            }
        }

        return Deduplicated(text, 0)
    }

    private data class Deduplicated(
        val text: String,
        val matchedPrefixLength: Int,
    )
}
