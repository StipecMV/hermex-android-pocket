package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ChatMessage
import com.uzairansar.hermex.core.model.ReasoningSegment
import com.uzairansar.hermex.core.model.ToolCall
import com.uzairansar.hermex.core.network.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ported expectations from iOS `TranscriptTurnFoldingTests.swift` (v2.2.0). */
class TranscriptTurnFoldingTest {
    private val firstTurnKey = TranscriptTurnClassifier.userTurnKey(0)

    // MARK: - Settled vs active

    @Test
    fun settledTurnFoldsActivityBehindTheFinalReply() {
        val messages = listOf(
            user("u1", timestamp = 100.0),
            assistantWithTools("a1", timestamp = 105.0),
            assistant("a2", text = "Done.", timestamp = 172.7, turnDuration = 72.3),
        )

        val folds = derive(messages, activityAnchorIDs = setOf("a1"))

        assertEquals(1, folds.folds.size)
        val fold = folds.folds[0]
        assertEquals(firstTurnKey, fold.turnKey)
        assertEquals("transcript:1", fold.hostRenderID)
        assertEquals(TranscriptTurnFold.Label.Worked("1m 12s"), fold.label)
        assertEquals("Worked for 1m 12s", fold.label.title)

        assertNull(folds.rowState("transcript:0", expandedTurnKeys = emptySet()))

        val hostState = folds.rowState("transcript:1", expandedTurnKeys = emptySet())
        assertEquals(fold, hostState?.fold)
        assertEquals(true, hostState?.hidesActivity)
        assertEquals(false, hostState?.hidesBubble)
        assertEquals(false, hostState?.isExpanded)

        val replyState = folds.rowState("transcript:2", expandedTurnKeys = emptySet())
        assertNull(replyState?.fold)
        assertEquals(false, replyState?.hidesBubble)
        assertEquals(false, replyState?.hidesActivity)
    }

    @Test
    fun activeTurnNeverFoldsWhileEarlierTurnsDo() {
        val messages = listOf(
            user("u1", timestamp = 100.0),
            assistantWithTools("a1", timestamp = 105.0),
            assistant("a2", text = "Done.", timestamp = 160.0),
            user("u2", timestamp = 200.0),
            assistantWithTools("a3", timestamp = 205.0),
            assistant("a4", text = "Working on it.", timestamp = 210.0),
        )

        val folds = derive(messages, activityAnchorIDs = setOf("a1", "a3"), isStreamActive = true)

        assertEquals(listOf(firstTurnKey), folds.folds.map { it.turnKey })
        assertNull(folds.rowState("transcript:4", expandedTurnKeys = emptySet()))
    }

    @Test
    fun turnHoldingTheStreamingMessageNeverFolds() {
        val messages = listOf(
            user("u1", timestamp = 100.0),
            assistantWithTools("a1", timestamp = 105.0),
            assistant("a2", text = "Partial", timestamp = 110.0),
        )

        val folds = derive(messages, activityAnchorIDs = setOf("a1"), streamingAssistantMessageID = "a2")

        assertTrue(folds.folds.isEmpty())
    }

    // MARK: - Interruption and expansion

    @Test
    fun stoppedTurnReadsYouStoppedAndOpensWhenExpanded() {
        val messages = listOf(
            user("u1", timestamp = null),
            assistantWithTools("a1", timestamp = null),
            assistant("a2", text = "I was about to", timestamp = null),
        )
        val outcome = TranscriptTurnRunOutcome(
            turnKey = firstTurnKey,
            startedAtMillis = 0L,
            endedAtMillis = 8_400L,
            ending = TranscriptTurnRunOutcome.Ending.Cancelled,
        )

        val folds = derive(messages, activityAnchorIDs = setOf("a1"), outcome = outcome)

        assertEquals(TranscriptTurnFold.Label.Stopped("8s"), folds.folds.first().label)
        assertEquals("You stopped after 8s", folds.folds.first().label.title)

        val expanded = folds.rowState("transcript:1", expandedTurnKeys = setOf(firstTurnKey))
        assertEquals(true, expanded?.isExpanded)
        assertEquals(false, expanded?.hidesActivity)
        assertNotNull("The host row keeps its fold row while expanded", expanded?.fold)
    }

    @Test
    fun outcomeForAnotherTurnDoesNotRelabelThisOne() {
        val messages = listOf(
            user("u1", timestamp = 100.0),
            assistantWithTools("a1", timestamp = 105.0),
            assistant("a2", text = "Done.", timestamp = 130.0),
        )
        val outcome = TranscriptTurnRunOutcome(
            turnKey = TranscriptTurnClassifier.userTurnKey(9),
            startedAtMillis = 0L,
            endedAtMillis = 3_000L,
            ending = TranscriptTurnRunOutcome.Ending.Cancelled,
        )

        val folds = derive(messages, activityAnchorIDs = setOf("a1"), outcome = outcome)

        assertEquals(TranscriptTurnFold.Label.Worked("30s"), folds.folds.first().label)
    }

    // MARK: - Elapsed sources

    @Test
    fun missingTimestampsFallBackToPlainWorked() {
        val messages = listOf(
            user("u1", timestamp = null),
            assistantWithTools("a1", timestamp = null),
            assistant("a2", text = "Done.", timestamp = null),
        )

        val folds = derive(messages, activityAnchorIDs = setOf("a1"))

        assertEquals(TranscriptTurnFold.Label.Worked(null), folds.folds.first().label)
        assertEquals("Worked", folds.folds.first().label.title)
    }

    @Test
    fun clientRunSeededFromTheServerStartOutlastsTheUserMessageGap() {
        val messages = listOf(
            user("u1", timestamp = 100.0),
            assistantWithTools("a1", timestamp = 105.0),
            assistant("a2", text = "Done.", timestamp = 160.0),
        )
        val outcome = TranscriptTurnRunOutcome(
            turnKey = firstTurnKey,
            startedAtMillis = 100_000L,
            endedAtMillis = 192_000L,
            ending = TranscriptTurnRunOutcome.Ending.Completed,
        )

        val folds = derive(messages, activityAnchorIDs = setOf("a1"), outcome = outcome)

        assertEquals(TranscriptTurnFold.Label.Worked("1m 32s"), folds.folds.first().label)
    }

    @Test
    fun serverTurnDurationWinsOverTheClientMeasuredRun() {
        val messages = listOf(
            user("u1", timestamp = 100.0),
            assistantWithTools("a1", timestamp = 105.0),
            assistant("a2", text = "Done.", timestamp = 160.0, turnDuration = 45.0),
        )
        val outcome = TranscriptTurnRunOutcome(
            turnKey = firstTurnKey,
            startedAtMillis = 0L,
            endedAtMillis = 20_000L,
            ending = TranscriptTurnRunOutcome.Ending.Completed,
        )

        val folds = derive(messages, activityAnchorIDs = setOf("a1"), outcome = outcome)

        assertEquals(TranscriptTurnFold.Label.Worked("45s"), folds.folds.first().label)
    }

    @Test
    fun turnDurationDecodesFromUnderscoredKey() {
        val json = """{"role":"assistant","content":"Done.","timestamp":172.7,"_turnDuration":72.863}"""
        val message = HermesJson.decodeFromString<ChatMessage>(json)

        assertEquals(72.863, message.turnDuration ?: 0.0, 0.0)
    }

    // MARK: - Shape of the turn

    @Test
    fun singleReplyWithNothingToHideGetsNoFold() {
        val messages = listOf(
            user("u1", timestamp = 100.0),
            assistant("a1", text = "Done.", timestamp = 110.0),
        )

        assertTrue(derive(messages, activityAnchorIDs = emptySet()).folds.isEmpty())
    }

    @Test
    fun singleReplyWithReasoningFoldsOnlyTheReasoning() {
        val messages = listOf(
            user("u1", timestamp = 100.0),
            assistant("a1", text = "Done.", timestamp = 110.0, reasoning = "Thinking it through"),
        )

        val folds = derive(messages, activityAnchorIDs = setOf("a1"))

        assertEquals("transcript:1", folds.folds.first().hostRenderID)
        val state = folds.rowState("transcript:1", expandedTurnKeys = emptySet())
        assertNotNull(state?.fold)
        assertEquals(true, state?.hidesActivity)
        assertEquals(false, state?.hidesBubble)
    }

    @Test
    fun hiddenActivityDoesNotCountWhenCardsAreOff() {
        val messages = listOf(
            user("u1", timestamp = 100.0),
            assistant("a1", text = "Done.", timestamp = 110.0, reasoning = "Thinking it through"),
        )

        assertTrue(derive(messages, activityAnchorIDs = emptySet()).folds.isEmpty())
    }

    @Test
    fun interimRepliesFoldBetweenFirstAndLast() {
        val messages = listOf(
            user("u1", timestamp = 100.0),
            assistant("a1", text = "Looking.", timestamp = 105.0),
            assistant("a2", text = "Still looking.", timestamp = 110.0),
            assistant("a3", text = "Done.", timestamp = 120.0),
        )

        val folds = derive(messages, activityAnchorIDs = emptySet())

        assertEquals("transcript:2", folds.folds.first().hostRenderID)
        assertEquals(false, folds.rowState("transcript:1", expandedTurnKeys = emptySet())?.hidesBubble)
        assertEquals(true, folds.rowState("transcript:2", expandedTurnKeys = emptySet())?.hidesBubble)
        assertEquals(false, folds.rowState("transcript:3", expandedTurnKeys = emptySet())?.hidesBubble)
    }

    @Test
    fun delegationDeliveryEndsThePromptsTurn() {
        val messages = listOf(
            user("u1", timestamp = 100.0),
            assistant("a1", text = "Checking.", timestamp = 105.0),
            assistant("a2", text = "The full guide.", timestamp = 120.0),
            ChatMessage(
                role = "delegation_completion",
                content = "Report",
                timestamp = 200.0,
                messageId = "d1",
            ),
            assistant("a3", text = "One clarification.", timestamp = 210.0),
        )

        val folds = derive(messages, activityAnchorIDs = emptySet())

        assertTrue(folds.rowState("transcript:2", expandedTurnKeys = emptySet())?.hidesBubble != true)
    }

    @Test
    fun turnKeysUseAbsoluteIndicesAcrossPagedOffsets() {
        val messages = listOf(
            user("u1", timestamp = 100.0),
            assistantWithTools("a1", timestamp = 105.0),
            assistant("a2", text = "Done.", timestamp = 130.0),
        )

        val folds = derive(messages, activityAnchorIDs = setOf("a1"), messageOffset = 40)

        assertEquals(TranscriptTurnClassifier.userTurnKey(40), folds.folds.first().turnKey)
        assertEquals("transcript:41", folds.folds.first().hostRenderID)
    }

    // MARK: - Helpers

    private fun derive(
        messages: List<ChatMessage>,
        activityAnchorIDs: Set<String>,
        messageOffset: Int? = null,
        isStreamActive: Boolean = false,
        streamingAssistantMessageID: String? = null,
        outcome: TranscriptTurnRunOutcome? = null,
    ): TranscriptTurnFolds {
        val transcript = transcriptMessages(
            messages = messages,
            messageOffset = messageOffset,
            renderedActivityAnchorIDs = activityAnchorIDs,
        )
        return TranscriptTurnFolds.derive(
            transcriptMessages = transcript,
            messages = messages,
            messageOffset = messageOffset,
            activityAnchorIDs = activityAnchorIDs,
            rendersBubble = { it.displayText.trim().isNotEmpty() },
            isStreamActive = isStreamActive,
            streamingAssistantMessageID = streamingAssistantMessageID,
            latestRunOutcome = outcome,
        )
    }

    private fun user(id: String, timestamp: Double?): ChatMessage =
        ChatMessage(role = "user", content = "Do the thing", timestamp = timestamp, messageId = id)

    private fun assistant(
        id: String,
        text: String?,
        timestamp: Double?,
        reasoning: String? = null,
        turnDuration: Double? = null,
    ): ChatMessage = ChatMessage(
        role = "assistant",
        content = text,
        timestamp = timestamp,
        messageId = id,
        reasoning = reasoning?.let { listOf(ReasoningSegment(text = it)) },
        turnDuration = turnDuration,
    )

    private fun assistantWithTools(id: String, timestamp: Double?): ChatMessage = ChatMessage(
        role = "assistant",
        content = "",
        timestamp = timestamp,
        messageId = id,
        toolCalls = listOf(ToolCall(id = "call-$id", name = "terminal")),
    )
}
