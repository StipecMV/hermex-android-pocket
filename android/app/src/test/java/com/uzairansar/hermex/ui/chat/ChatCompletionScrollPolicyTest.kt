package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ported expectations from iOS `ChatCompletionScrollPolicy` / `TranscriptMessageMetaPolicy`
 * (`ChatScrollPolicy.swift:371-414`, `ChatMessageMeta.swift`, v2.2.0): "Show beginning of
 * completed response" moves to the final reply of the current turn, once per successful run,
 * and only while the reader has not taken ownership.
 */
class ChatCompletionScrollPolicyTest {
    @Test
    fun finalResponseRenderIDUsesTheLastTerminalReplyOfTheCurrentTurn() {
        val messages = listOf(
            user("u1"),
            assistant("a1", "Looking."),
            assistant("a2", "First answer."),
            user("u2"),
            assistant("a3", "Still looking."),
            assistant("a4", "Final answer."),
        )
        val rows = transcriptMessages(messages = messages)
        val terminal = TranscriptMessageMetaPolicy.terminalReplyRenderIDs(
            transcriptMessages = rows,
            messages = messages,
            messageOffset = null,
            rendersBubble = { it.displayText.trim().isNotEmpty() },
            isStreamActive = false,
            streamingAssistantMessageID = null,
        )

        assertEquals(setOf("transcript:2", "transcript:5"), terminal)
        assertEquals(
            "transcript:5",
            ChatCompletionScrollPolicy.finalResponseRenderID(rows, terminal),
        )
    }

    @Test
    fun activeTurnHasNoTerminalReplyToScrollTo() {
        val messages = listOf(
            user("u1"),
            assistant("a1", "Older answer."),
            user("u2"),
            assistant("a2", "Still streaming."),
        )
        val rows = transcriptMessages(messages = messages)
        val terminal = TranscriptMessageMetaPolicy.terminalReplyRenderIDs(
            transcriptMessages = rows,
            messages = messages,
            messageOffset = null,
            rendersBubble = { it.displayText.trim().isNotEmpty() },
            isStreamActive = true,
            streamingAssistantMessageID = null,
        )

        assertEquals(setOf("transcript:1"), terminal)
        assertNull(ChatCompletionScrollPolicy.finalResponseRenderID(rows, terminal))
    }

    @Test
    fun completionIsConsumedOncePerRunWhenEnabledAndReaderStayedPassive() {
        val policy = ChatCompletionScrollPolicy()
        policy.begin("run-1", isFollowing = true)

        assertTrue(policy.consumeCompletion("run-1", enabled = true))
        assertFalse(policy.consumeCompletion("run-1", enabled = true))

        // Beginning a new run re-arms it.
        policy.begin("run-2", isFollowing = true)
        assertTrue(policy.consumeCompletion("run-2", enabled = true))
    }

    @Test
    fun completionDoesNothingWhenTheSettingIsOff() {
        val policy = ChatCompletionScrollPolicy()
        policy.begin("run-1", isFollowing = true)

        assertFalse(policy.consumeCompletion("run-1", enabled = false))
        // The one-shot is still spent, matching iOS setting consumed = true first.
        assertFalse(policy.consumeCompletion("run-1", enabled = true))
    }

    @Test
    fun readerOwnershipBlocksTheJump() {
        val scrolled = ChatCompletionScrollPolicy()
        scrolled.begin("run-1", isFollowing = true)
        scrolled.readerDidInteract()
        assertFalse(scrolled.consumeCompletion("run-1", enabled = true))

        val startedAway = ChatCompletionScrollPolicy()
        startedAway.begin("run-2", isFollowing = false)
        assertFalse(startedAway.consumeCompletion("run-2", enabled = true))

        val dragged = ChatCompletionScrollPolicy()
        dragged.begin("run-3", isFollowing = true)
        dragged.observe(TranscriptFollowEvent.UserScrollBegin)
        assertFalse(dragged.consumeCompletion("run-3", enabled = true))

        val scrolledContent = ChatCompletionScrollPolicy()
        scrolledContent.begin("run-4", isFollowing = true)
        scrolledContent.observe(
            TranscriptFollowEvent.ContentScrolled(isAtBottom = false, isUserScrolling = true),
        )
        assertFalse(scrolledContent.consumeCompletion("run-4", enabled = true))
    }

    @Test
    fun inactiveSceneLeavesTheCompletionUnconsumed() {
        val policy = ChatCompletionScrollPolicy()
        policy.begin("run-1", isFollowing = true)

        assertFalse(policy.consumeCompletion("run-1", enabled = true, sceneIsActive = false))
        assertTrue(policy.consumeCompletion("run-1", enabled = true, sceneIsActive = true))
    }

    @Test
    fun transcriptItemIndexAddsLeadingItems() {
        assertEquals(
            5,
            ChatCompletionScrollPolicy.transcriptItemIndex(
                renderedMessageIndices = listOf(0, 2, 4),
                targetMessageIndex = 4,
                leadingItemCount = 3,
            ),
        )
        assertNull(
            ChatCompletionScrollPolicy.transcriptItemIndex(
                renderedMessageIndices = listOf(0, 2),
                targetMessageIndex = 4,
            ),
        )
    }

    private fun user(id: String): ChatMessage =
        ChatMessage(role = "user", content = "Prompt $id", messageId = id)

    private fun assistant(id: String, text: String): ChatMessage =
        ChatMessage(role = "assistant", content = text, messageId = id)
}
