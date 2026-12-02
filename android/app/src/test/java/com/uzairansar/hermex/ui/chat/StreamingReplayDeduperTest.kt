package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * iOS 2.2.0 ebb376bf: a normal stream appends its tokens untouched, while a reconnect replays
 * text that is already on screen and must not be shown twice.
 */
class StreamingReplayDeduperTest {
    @Test
    fun normalStreamKeepsEveryByteOfALargeReplyAndItsReasoning() {
        val deduper = StreamingReplayDeduper(isReplayConnection = false)
        val chunks = (0 until 160).map { index ->
            "## Section $index\n\n" +
                "stable markdown text with **formatting** and `code`. ".repeat(10) +
                "\n"
        }
        val reasoningChunks = (0 until 32).map { "reasoning-$it " }

        val assistant = chunks.joinToString("") { chunk ->
            // Even with a transcript already on screen a normal stream is never matched.
            deduper.assistantToken(chunk, existingContent = "unrelated earlier text")
        }
        val reasoning = reasoningChunks.joinToString("") { chunk ->
            deduper.reasoningText(chunk, existingContent = "unrelated earlier reasoning")
        }

        assertEquals(chunks.joinToString(""), assistant)
        assertEquals(reasoningChunks.joinToString(""), reasoning)
        assertEquals(
            chunks.joinToString("").toByteArray().toList(),
            assistant.toByteArray().toList(),
        )
    }

    @Test
    fun replayDropsTokensThatOnlyRepeatWhatIsAlreadyShown() {
        val deduper = StreamingReplayDeduper(isReplayConnection = true)
        val shown = "Hello world"

        assertEquals("", deduper.assistantToken("Hello", shown))
        assertEquals("", deduper.assistantToken(" world", shown))
        assertEquals("!", deduper.assistantToken("!", shown))
    }

    @Test
    fun replayResumesMidTokenWithoutDuplicatingTheOverlap() {
        val deduper = StreamingReplayDeduper(isReplayConnection = true)
        val shown = "The report is ready."

        assertEquals(" And so on", deduper.assistantToken("ready. And so on", shown))
        assertEquals(" And more", deduper.assistantToken(" And more", "$shown And so on"))
    }

    @Test
    fun replayAdvancesThroughTheWholeReplayAndLosesNoByte() {
        val deduper = StreamingReplayDeduper(isReplayConnection = true)
        val shown = "abc"
        val received = "abc".map { character -> deduper.assistantToken(character.toString(), shown) }

        assertEquals(listOf("", "", ""), received)
        val tail = deduper.assistantToken("d", shown)
        assertEquals("d", tail)
        // The replay delivered everything already shown plus the new tail, and nothing twice.
        assertEquals("abcd", shown + received.joinToString("") + tail)
        assertEquals("de", deduper.assistantToken("abcde", shown))
    }

    @Test
    fun replayDedupesReasoningAgainstTheThinkingRow() {
        val deduper = StreamingReplayDeduper(isReplayConnection = true)
        val shown = "step one two"

        assertEquals("", deduper.reasoningText("step ", shown))
        assertEquals("", deduper.reasoningText("one ", shown))
        assertTrue(deduper.reasoningText("two", shown).isEmpty())
        assertEquals("three", deduper.reasoningText("three", shown))
    }
}
