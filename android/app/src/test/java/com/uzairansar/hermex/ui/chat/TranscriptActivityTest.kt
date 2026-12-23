package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ChatMessage
import com.uzairansar.hermex.core.model.ModelSummary
import com.uzairansar.hermex.core.model.ToolCall
import com.uzairansar.hermex.core.model.ToolCallGroup
import com.uzairansar.hermex.core.model.ToolCallFunction
import com.uzairansar.hermex.data.preferences.ModelFavoriteKey
import com.uzairansar.hermex.data.preferences.ModelPreset
import com.uzairansar.hermex.data.preferences.ModelPresetPolicy
import com.uzairansar.hermex.data.preferences.favoriteKeyOrNull
import com.uzairansar.hermex.transport.HermesEvent
import com.uzairansar.hermex.transport.HermesEventParser
import com.uzairansar.hermex.transport.HermesFrameCodec
import com.uzairansar.hermex.transport.HermesServerFrame
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ports the v2.5.0 transcript projections: round-ordered activity (#1877), mid-turn reopen (#1833/#1835). */
class TranscriptActivityTest {
    @Test
    fun activitiesAreOrderedByRoundAndKeepInsertionOrderOnTies() {
        val reasoning = ReasoningGroup(id = "r1", anchorMessageID = "m1", text = "first", activityOrder = 1)
        val tools = ToolCallGroup(
            afterMessageIndex = 0,
            tools = listOf(ToolCall(id = "t1", name = "terminal")),
            id = "g1",
            activityOrder = 0,
        )
        val ordered = TranscriptActivity.ordered(listOf(reasoning), listOf(tools))
        assertEquals(listOf("g1", "r1"), ordered.map { it.id })
    }

    @Test
    fun liveSegmentsMergeContiguousRunsOfTheSameKind() {
        val segments = mutableListOf<LiveActivitySegment>()
        LiveActivitySegment.append(LiveActivitySegment.Kind.Reasoning, 0 until 3, segments)
        LiveActivitySegment.append(LiveActivitySegment.Kind.Reasoning, 3 until 6, segments)
        LiveActivitySegment.append(LiveActivitySegment.Kind.Tools, 0 until 1, segments)
        LiveActivitySegment.append(LiveActivitySegment.Kind.Reasoning, 6 until 8, segments)

        assertEquals(
            listOf(
                LiveActivitySegment.Kind.Reasoning to (0..5),
                LiveActivitySegment.Kind.Tools to (0..0),
                LiveActivitySegment.Kind.Reasoning to (6..7),
            ),
            segments.map { it.kind to it.range },
        )
        val first = segments.first().activity(reasoning = "abcdefgh", tools = emptyList(), anchor = "m", order = 0)
        assertEquals("abcdef", (first as TranscriptActivity.Reasoning).group.text)
    }

    @Test
    fun unansweredCallsSkipEarlierTurnsAndTheHostersOfACallId() {
        val rows = listOf(
            row("user", timestamp = 10.0, id = "1"),
            row("assistant", timestamp = 11.0, id = "2", toolCalls = listOf("call-old")),
            row("user", timestamp = 20.0, id = "3"),
            row("assistant", timestamp = 21.0, id = "4", toolCalls = listOf("call-1")),
            row("assistant", timestamp = 22.0, id = "5", toolCalls = listOf("call-2")),
            row("tool", timestamp = 23.0, id = "6", toolCallId = "call-1"),
        )

        val open = HermesTranscriptProjection.unansweredCalls(rows, since = 20.0)
        assertEquals(listOf("call-2"), open.map { it.id })
        assertEquals("terminal", open.single().name)
    }

    @Test
    fun theInflightReplyDropsSavedInterimRowsAndKeepsIndentationOfNewText() {
        val messages = listOf(
            ChatMessage(role = "user", content = "do it"),
            ChatMessage(role = "assistant", content = "Let me check."),
            ChatMessage(role = "assistant", content = "Running it."),
        )
        val reply = "Let me check.\n\nRunning it.\n\n    indented code\nresult"
        assertEquals("    indented code\nresult", HermesTranscriptProjection.unsavedReply(reply, messages))

        // A mismatch stops stripping, leaving the reply untouched.
        assertEquals("Other text", HermesTranscriptProjection.unsavedReply("Other text", messages))
    }

    @Test
    fun aRunningSnapshotShowsItsPromptAndRunningToolCard() {
        val snapshot = buildJsonObject {
            put("running", true)
            put("turn_started_at", 20.0)
            put("inflight", buildJsonObject {
                put("user", "run the check")
                put("assistant", "Let me check.")
                put("started_at", 20.0)
            })
            put("messages", JsonArray(listOf(
                row("user", timestamp = 19.0, id = "1", content = "earlier"),
                row("assistant", timestamp = 21.0, id = "2", toolCalls = listOf("call-9")),
            )))
        }
        val state = ChatUiState().withInflightTurn(snapshot)

        assertTrue(state.isStreaming)
        assertEquals("run the check", state.messages.last { it.role == "user" }.displayText)
        assertEquals("Let me check.", state.messages.last { it.role == "assistant" }.content)
        assertEquals(listOf("call-9"), state.runningTools.map { it.id })
    }

    @Test
    fun aRepeatedToolStartDoesNotAddASecondRunningCard() {
        val stream = HostTranscriptStream()
        stream.apply(start())
        val started = stream.apply(tool("tool.start", id = "call-1", name = "terminal"))
        val duplicate = stream.apply(tool("tool.start", id = "call-1", name = "terminal"))
        val completed = stream.apply(tool("tool.complete", id = "call-1", name = "terminal"))

        assertEquals(1, started.count { it is HostTranscriptChange.ToolStarted })
        assertTrue(duplicate.isEmpty())
        val done = completed.single() as HostTranscriptChange.ToolCompleted
        assertEquals("call-1", done.id)
    }

    @Test
    fun perModelPresetSkipsEqualUnsupportedAndHiddenValues() {
        val plan = ModelPresetPolicy.plan(
            preset = ModelPreset(effort = "high", fast = true),
            currentEffort = "high",
            currentFast = false,
            effortLevels = listOf("low", "high"),
            showsEffort = true,
            showsFast = false,
        )
        assertNull(plan.effort)
        assertNull(plan.fast)

        val applied = ModelPresetPolicy.plan(
            preset = ModelPreset(effort = "low", fast = true),
            currentEffort = "high",
            currentFast = false,
            effortLevels = listOf("low", "high"),
            showsEffort = true,
            showsFast = true,
        )
        assertEquals("low", applied.effort)
        assertEquals(true, applied.fast)

        val missing = ModelPresetPolicy.plan(
            preset = ModelPreset(effort = "xhigh"),
            currentEffort = "high",
            currentFast = null,
            effortLevels = listOf("low", "high"),
            showsEffort = true,
            showsFast = false,
        )
        assertNull(missing.effort)
    }

    private fun start(): HermesEvent = event("""{"type":"message.start","payload":{}}""")

    @Test
    fun aToolCompletionCarriesItsImagePathAndErrorVerdict() {
        val stream = HostTranscriptStream()
        stream.apply(start())
        stream.apply(tool("tool.start", id = "call-2", name = "vision_analyze"))

        val completed = stream.apply(
            event(
                """{"type":"tool.complete","payload":{"tool_id":"call-2","name":"vision_analyze",""" +
                    """"image_path":"/fixture/workspace/shot.png","result":{"success":true}}}""",
            ),
        ).single() as HostTranscriptChange.ToolCompleted

        assertEquals("call-2", completed.tool?.id)
        assertEquals("/fixture/workspace/shot.png", completed.tool?.imagePath)
        assertEquals("{\"success\":true}", completed.tool?.preview)
        assertNull(completed.tool?.isError)

        val failedStream = HostTranscriptStream()
        failedStream.apply(start())
        failedStream.apply(tool("tool.start", id = "call-3", name = "vision_analyze"))
        val failed = failedStream.apply(
            event(
                """{"type":"tool.complete","payload":{"tool_id":"call-3","name":"vision_analyze",""" +
                    """"is_error":true,"result":{"success":false}}}""",
            ),
        ).single() as HostTranscriptChange.ToolCompleted

        assertEquals(true, failed.tool?.isError)
    }

    private fun tool(type: String, id: String, name: String): HermesEvent = event(
        """{"type":"$type","payload":{"id":"$id","name":"$name"}}""",
    )

    private fun event(params: String): HermesEvent {
        val frame = requireNotNull(
            HermesFrameCodec.decode("""{"jsonrpc":"2.0","method":"event","params":$params}"""),
        )
        return HermesEventParser.parse(frame as HermesServerFrame.Event)
    }

    private fun row(
        role: String,
        timestamp: Double,
        id: String,
        toolCalls: List<String> = emptyList(),
        toolCallId: String? = null,
        content: String? = null,
    ): JsonObject = buildJsonObject {
        put("id", id)
        put("message_id", id)
        put("role", role)
        put("timestamp", timestamp)
        content?.let { put("content", it) }
        toolCallId?.let { put("tool_call_id", it) }
        if (toolCalls.isNotEmpty()) {
            put("tool_calls", JsonArray(toolCalls.map { callId ->
                buildJsonObject {
                    put("id", callId)
                    put("function", buildJsonObject {
                        put("name", "terminal")
                        put("arguments", "{}")
                    })
                }
            }))
        }
    }

    @Test
    fun modelFavoriteKeyNormalizesProvider() {
        val key = ModelSummary(id = "m", provider = null).favoriteKeyOrNull()
        assertEquals(ModelFavoriteKey("m", null), key)
    }
}
