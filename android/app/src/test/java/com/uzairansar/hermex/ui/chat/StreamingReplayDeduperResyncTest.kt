package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The edges of the replay matcher (iOS 2.2.0 ebb376bf, #32): the cursor a reconnect walks
 * must survive an empty token, a transcript that shrank under it, and the moment the replay
 * has caught up — because the token *after* that moment is ordinary content and must never
 * be swallowed by a matcher that is still pointing past the end of the row.
 */
class StreamingReplayDeduperResyncTest {
    @Test
    fun anEmptyTokenNeverMovesTheCursorOrSwallowsTheNextOne() {
        val deduper = StreamingReplayDeduper(isReplayConnection = true)
        val shown = "abc"

        assertEquals("", deduper.assistantToken("ab", shown))
        // A keep-alive or a split that produced nothing must not reset the progress.
        assertEquals("", deduper.assistantToken("", shown))
        assertEquals("", deduper.assistantToken("c", shown))
        assertEquals("d", deduper.assistantToken("d", shown))
    }

    @Test
    fun anEmptyTranscriptDeliversTheTokenWholeAndKeepsTheCursorClear() {
        val deduper = StreamingReplayDeduper(isReplayConnection = true)

        // A reconnect into a session the app has not drawn yet: nothing to match against.
        assertEquals("first words", deduper.assistantToken("first words", existingContent = ""))
        // The cursor was left at zero, so the next token is judged against the new row only.
        assertEquals(" more", deduper.assistantToken(" more", existingContent = "first words"))
    }

    /** Once the replay has caught up the cursor must reset, or the next full replay double-prints. */
    @Test
    fun aReplayThatCaughtUpIsStillDedupedWhenTheHostReplaysItAgain() {
        val deduper = StreamingReplayDeduper(isReplayConnection = true)
        val shown = "abc"

        assertEquals("", deduper.assistantToken("abc", shown))
        // The host re-sends the same run a second time; the row has not changed.
        assertEquals("", deduper.assistantToken("abc", shown))
        assertEquals("", deduper.assistantToken("a", shown))
    }

    /**
     * #32's actual split: the replay connection drops what is already shown, and the *next*
     * stream — a normal one, built with its own identity matcher — appends the very same
     * token verbatim. Deduplication must never leak from one attached stream to the next.
     */
    @Test
    fun theSameTokenAfterAReplayConnectionIsAppendedVerbatimOnANormalStream() {
        val replay = StreamingReplayDeduper(isReplayConnection = true)
        val normal = StreamingReplayDeduper(isReplayConnection = false)
        val shown = "abc"

        assertEquals("", replay.assistantToken("abc", shown))
        // A fresh matcher is what `attachStream` hands a normal stream.
        assertEquals("abc", normal.assistantToken("abc", shown))
        // Even a token the row already ends with is content on a normal stream.
        assertEquals("c", normal.assistantToken("c", shown))
        assertEquals("abc", normal.reasoningText("abc", shown))
    }

    @Test
    fun reasoningAndAssistantCursorsAdvanceIndependently() {
        val deduper = StreamingReplayDeduper(isReplayConnection = true)

        assertEquals("", deduper.assistantToken("ab", "abc"))
        // Reasoning is matched against its own row, from its own cursor.
        assertEquals("xy", deduper.reasoningText("xy", "step one"))
        assertEquals("", deduper.reasoningText("st", "step one"))
        // The assistant cursor is still at 2, untouched by the reasoning walk.
        assertEquals("", deduper.assistantToken("c", "abc"))
        assertEquals("d", deduper.assistantToken("d", "abc"))
    }

    /** Every way a reconnect can split the row it re-sends must end with the row, once. */
    @Test
    fun everySplitOfTheShownRowReplaysToTheSameVisibleText() {
        val shown = "The report is ready."

        for (first in 1 until shown.length) {
            for (second in first until shown.length) {
                val deduper = StreamingReplayDeduper(isReplayConnection = true)
                val appended = buildString {
                    append(deduper.assistantToken(shown.substring(0, first), shown))
                    append(deduper.assistantToken(shown.substring(first, second), shown))
                    append(deduper.assistantToken(shown.substring(second), shown))
                    append(deduper.assistantToken(" Done.", shown))
                }

                assertEquals(
                    "split at $first/$second duplicated replay content",
                    "$shown Done.",
                    shown + appended,
                )
                assertEquals("split at $first/$second kept bytes it should have dropped", " Done.", appended)
            }
        }
    }

    @Test
    fun aReplayThatJumpsPastTheCursorKeepsOnlyTheNewTail() {
        val deduper = StreamingReplayDeduper(isReplayConnection = true)
        val shown = "The report is ready. And so on"

        assertEquals("", deduper.assistantToken("The report ", shown))
        // The host re-sends from further back than the cursor, in one long token.
        assertEquals(" And more", deduper.assistantToken("${shown} And more", shown))
        // The jump reset the cursor, so the following token is appended as it arrives.
        assertEquals("!", deduper.assistantToken("!", shown))
    }

    @Test
    fun aTranscriptThatShrankUnderTheCursorStillDeliversTheToken() {
        val deduper = StreamingReplayDeduper(isReplayConnection = true)

        assertEquals("", deduper.assistantToken("abcdefgh", "abcdefghij"))
        // A re-render replaced the row with something shorter than what was already matched.
        assertEquals("c", deduper.assistantToken("c", "ab"))
        assertEquals("d", deduper.assistantToken("d", "abc"))
    }

    @Test
    fun aTokenThatOverlapsTheEndOfTheRowKeepsOnlyItsNewPart() {
        val deduper = StreamingReplayDeduper(isReplayConnection = true)

        assertEquals(" fox", deduper.assistantToken("brown fox", "The quick brown"))
    }

    /** A token already present in the middle of the row is new content, not a replay. */
    @Test
    fun aTokenMatchingOnlyTheMiddleOfTheRowIsKeptWhole() {
        val deduper = StreamingReplayDeduper(isReplayConnection = true)

        assertEquals("XYZ", deduper.assistantToken("XYZ", "abcXYZdef"))
        assertNotEquals("", deduper.assistantToken("YZf", "abcXYZdef"))
    }

    /** A single space is content: only the row ending in one makes it a repeat. */
    @Test
    fun aWhitespaceTokenIsDedupedLikeAnyOtherText() {
        val deduper = StreamingReplayDeduper(isReplayConnection = true)

        assertEquals(" ", deduper.assistantToken(" ", "a b"))
        assertEquals("", deduper.assistantToken(" ", "a b "))
        assertEquals("b", deduper.assistantToken("b", "a b "))
        assertEquals(" ", StreamingReplayDeduper(isReplayConnection = false).assistantToken(" ", "a b"))
    }
}
