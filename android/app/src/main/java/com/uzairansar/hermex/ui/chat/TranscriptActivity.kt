package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ChatMessage
import com.uzairansar.hermex.core.model.ToolCall
import com.uzairansar.hermex.core.model.ToolCallFunction
import com.uzairansar.hermex.core.model.ToolCallGroup
import com.uzairansar.hermex.ui.bots.flag
import com.uzairansar.hermex.ui.bots.text
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

/**
 * One round's reasoning, ported from iOS `ReasoningGroup` (v2.5.0, #1877). The `activityOrder`
 * places it beside the turn's tool groups in the order each round happened.
 */
data class ReasoningGroup(
    val id: String,
    val anchorMessageID: String?,
    val text: String,
    val activityOrder: Int? = null,
)

/** One archived activity card: reasoning or a tool group, in its round's order (iOS `TranscriptActivity`). */
sealed interface TranscriptActivity {
    val id: String
    val activityOrder: Int?
    val anchorMessageID: String?

    data class Reasoning(val group: ReasoningGroup) : TranscriptActivity {
        override val id: String get() = group.id
        override val activityOrder: Int? get() = group.activityOrder
        override val anchorMessageID: String? get() = group.anchorMessageID
    }

    data class Tools(val group: ToolCallGroup) : TranscriptActivity {
        override val id: String get() = group.id
        override val activityOrder: Int? get() = group.activityOrder
        override val anchorMessageID: String? get() = group.anchorMessageID
    }

    companion object {
        fun ordered(reasoning: List<ReasoningGroup>, tools: List<ToolCallGroup>): List<TranscriptActivity> =
            (reasoning.map(::Reasoning) + tools.map(::Tools))
                .withIndex()
                .sortedWith(compareBy({ it.value.activityOrder ?: Int.MIN_VALUE }, { it.index }))
                .map { it.value }
    }
}

/**
 * A live activity span inside the streaming reply (iOS `LiveActivitySegment`, #1877). Consecutive
 * spans of the same kind with contiguous ranges merge, so the transcript draws thinking and tools
 * in the order the rounds happened.
 */
data class LiveActivitySegment(
    val id: String,
    val kind: Kind,
    val range: IntRange,
) {
    enum class Kind { Reasoning, Tools }

    companion object {
        fun append(kind: Kind, range: IntRange, to: MutableList<LiveActivitySegment>) {
            if (range.isEmpty()) return
            val last = to.lastOrNull()
            if (last != null && last.kind == kind && last.range.last + 1 == range.first) {
                to[to.lastIndex] = last.copy(range = last.range.first..range.last)
            } else {
                to += LiveActivitySegment(id = "live-activity-${to.size}", kind = kind, range = range)
            }
        }
    }

    fun belongsTo(
        anchorMessageID: String?,
        reasoningAnchorMessageID: String?,
        toolCallAnchorMessageID: String?,
    ): Boolean = when (kind) {
        Kind.Reasoning -> anchorMessageID == reasoningAnchorMessageID
        Kind.Tools -> anchorMessageID == toolCallAnchorMessageID
    }

    fun activity(reasoning: String, tools: List<ToolCall>, anchor: String?, order: Int): TranscriptActivity =
        when (kind) {
            Kind.Reasoning -> {
                val text = reasoning.substring(
                    range.first.coerceIn(0, reasoning.length),
                    (range.last + 1).coerceIn(0, reasoning.length),
                )
                TranscriptActivity.Reasoning(
                    ReasoningGroup(id = id, anchorMessageID = anchor, text = text, activityOrder = order),
                )
            }
            Kind.Tools -> TranscriptActivity.Tools(
                ToolCallGroup(
                    afterMessageIndex = 0,
                    tools = tools.filterIndexed { index, _ -> index in range },
                    id = id,
                    anchorMessageID = anchor,
                    activityOrder = order,
                ),
            )
        }
}

/**
 * Pure transcript projections ported from iOS `HermesTranscriptProjection` (v2.5.0):
 * the running turn's calls with no result yet (#1835) and the unsaved part of the inflight
 * reply after the saved interim rows (#1833).
 */
object HermesTranscriptProjection {

    /** Calls saved for the running turn that have no `role: tool` result yet (#1835). */
    fun unansweredCalls(rows: List<JsonObject>, since: Double?): List<ToolCall> {
        val open = mutableListOf<ToolCall>()
        for (row in rows) {
            if (row.text("id") == null && row.text("message_id") == null) continue
            val stamp = (row["timestamp"] as? JsonPrimitive)?.doubleOrNull
            if (since != null && stamp != null && stamp < since) continue
            when (row.text("role")) {
                "user" -> open.clear()
                "tool" -> {
                    val resultId = row.text("tool_call_id") ?: row.text("call_id") ?: continue
                    open.removeAll { it.id == resultId }
                }
                "assistant" -> {
                    val calls = row["tool_calls"] as? JsonArray ?: continue
                    for (element in calls) {
                        val call = element as? JsonObject ?: continue
                        val id = call.text("id") ?: call.text("call_id") ?: continue
                        val function = call["function"] as? JsonObject
                        val name = function?.text("name") ?: call.text("name") ?: call.text("tool")
                        val arguments = function?.text("arguments")
                        open += ToolCall(
                            id = id,
                            type = call.text("type"),
                            function = name?.let { ToolCallFunction(name = it, arguments = arguments) },
                            name = name,
                        )
                    }
                }
            }
        }
        return open
    }

    /**
     * The same unanswered calls over the transcript this chat already holds. A canonical host's
     * `session.resume` reply omits `messages` when the phone sent `omit_messages` (its local
     * transcript already covers the session), so the saved call with no result is only in these
     * rows (#630, iOS rebuilds from its own history rows).
     */
    fun unansweredCallsIn(messages: List<ChatMessage>, since: Double?): List<ToolCall> {
        val rows = messages.mapNotNull { message ->
            if (message.id == null && message.messageId == null) return@mapNotNull null
            buildJsonObject {
                message.id?.let { put("id", it) }
                message.messageId?.let { put("message_id", it) }
                message.role?.let { put("role", it) }
                message.timestamp?.let { put("timestamp", it) }
                message.toolCallId?.let { put("tool_call_id", it) }
                message.toolUseId?.let { put("call_id", it) }
                message.toolCalls?.takeIf { it.isNotEmpty() }?.let { calls ->
                    put("tool_calls", JsonArray(calls.mapNotNull { call ->
                        val id = call.id ?: return@mapNotNull null
                        buildJsonObject {
                            put("id", id)
                            put("type", call.type)
                            val name = call.name ?: call.function?.name
                            if (name != null || call.function?.arguments != null) {
                                put("function", buildJsonObject {
                                    name?.let { put("name", it) }
                                    call.function?.arguments?.let { put("arguments", it) }
                                })
                            }
                            call.name?.let { put("name", it) }
                        }
                    }))
                }
            }
        }
        return unansweredCalls(rows, since)
    }

    /**
     * The inbound reply without the saved assistant rows the host already holds after the turn's
     * prompt: prefixes are matched in order, whitespace between them ignored, stopping at the first
     * saved reply the text doesn't start with. Blank lines before the new text drop, the first new
     * line's indentation stays (#1833). When nothing matched the reply is returned unchanged.
     */
    fun unsavedReply(reply: String, messages: List<ChatMessage>): String {
        val boundary = messages.indexOfLast { TranscriptTurnClassifier.isTurnBoundary(it) }
        if (boundary < 0) return reply
        var rest = reply
        var consumed = false
        for (message in messages.drop(boundary + 1)) {
            if (message.role != "assistant") continue
            val saved = message.content.orEmpty().trim()
            val remaining = rest.trimStart()
            if (saved.isEmpty() || !remaining.startsWith(saved)) break
            rest = remaining.drop(saved.count())
            consumed = true
        }
        if (!consumed) return reply
        val text = rest.trimStart()
        val newlineIndex = rest.lastIndexOf('\n', startIndex = (rest.length - text.length).coerceAtLeast(0) - 1)
        if (newlineIndex < 0) return text
        // Keep the new text's own indentation, but not preceding blank lines.
        val lineStart = findLineStart(rest, rest.length - text.length)
        return rest.substring(lineStart)
    }

    private fun findLineStart(text: String, textStart: Int): Int {
        if (textStart <= 0) return 0
        val previousNewline = text.lastIndexOf('\n', startIndex = textStart - 1)
        return if (previousNewline < 0) 0 else previousNewline + 1
    }
}

/**
 * Rebuilds a running turn from the host's attach snapshot (`session.resume`'s `inflight` and
 * `messages`, iOS `HermesChatTurnCoordinator.rebuild`, #1833/#1835): shows the turn's prompt if
 * it is not saved yet, keeps only the unsaved part of the inflight reply (each saved interim
 * reply shows once), and turns saved calls with no result into running tool cards.
 *
 * `running` is the snapshot's flag or its `info.running` (iOS `reconcile`, #630). A running
 * snapshot with no `inflight` still starts the run; when the reply omits `messages` (the phone
 * sent `omit_messages`), the saved call with no result is read from the transcript this chat
 * already holds.
 */
internal fun JsonObject.sessionRunning(): Boolean =
    (this["running"] as? JsonPrimitive)?.booleanOrNull
        ?: ((this["info"] as? JsonObject)?.get("running") as? JsonPrimitive)?.booleanOrNull
        ?: false

fun ChatUiState.withInflightTurn(snapshot: JsonObject): ChatUiState {
    // iOS `reconcile`: `running` is the snapshot's own flag, or its `info.running` when the
    // top-level one is absent (#630). A host running a turn with no `inflight` object yet is
    // still a running turn: the composer must show Stop and the working row.
    if (!snapshot.sessionRunning()) return this
    val inflight = snapshot["inflight"] as? JsonObject
    val snapshotRows = (snapshot["messages"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
    val messagesOmitted = snapshot.flag("messages_omitted") == true
    val startedAt = (inflight?.get("started_at") as? JsonPrimitive)?.doubleOrNull
        ?: (snapshot["turn_started_at"] as? JsonPrimitive)?.doubleOrNull
    // A bare `running: true` with no inflight turn, no start and no rows is a host running
    // something outside a turn this chat can show; leave the chat's own state alone. When the
    // snapshot omitted `messages` (the phone sent `omit_messages`), this chat's transcript
    // holds the turn's rows, so it must still rebuild the running state (#638).
    if (inflight == null && startedAt == null && snapshotRows.isEmpty() && !messagesOmitted) return this
    val prompt = inflight?.text("user")?.takeIf { it.isNotEmpty() }
    var nextMessages = messages
    var promptIsSaved = false
    if (prompt != null) {
        promptIsSaved = nextMessages.any { message ->
            message.role == "user" && message.displayText.trim() == prompt.trim()
        }
        if (!promptIsSaved) {
            nextMessages = nextMessages + ChatMessage(
                role = "user",
                content = prompt,
                timestamp = startedAt,
            )
        }
    }
    val reply = inflight?.text("assistant").orEmpty()
    val unsaved = if (promptIsSaved) HermesTranscriptProjection.unsavedReply(reply, nextMessages) else reply
    if (reply.isNotEmpty()) {
        val list = nextMessages.toMutableList()
        val last = list.lastOrNull()
        if (last?.id == "streaming") {
            list[list.lastIndex] = last.copy(content = unsaved)
        } else if (unsaved.isNotEmpty() || reply.isNotEmpty()) {
            list += ChatMessage(id = "streaming", role = "assistant", content = unsaved)
        }
        nextMessages = list
    }
    // A resume reply that omits `messages` (the phone sent `omit_messages`) still has the turn's
    // saved rows in this transcript; the saved call with no result is there (#630).
    val runningTools = if (snapshotRows.isNotEmpty()) {
        HermesTranscriptProjection.unansweredCalls(snapshotRows, startedAt)
    } else {
        HermesTranscriptProjection.unansweredCallsIn(nextMessages, startedAt)
            .ifEmpty { this.runningTools }
    }
    val segments = mutableListOf<LiveActivitySegment>()
    LiveActivitySegment.append(
        LiveActivitySegment.Kind.Tools,
        0 until runningTools.size,
        segments,
    )
    // The working clock must agree with the folded turn's "Worked for" (`max(row.timestamp) −
    // user timestamp`): when the snapshot carries no started_at/inflight, start the run at the
    // transcript's latest user prompt (the turn boundary), falling back to the clock this chat
    // already holds (#638).
    val transcriptStart = nextMessages.lastOrNull { it.role == "user" }
        ?.timestamp
        ?.takeIf { it > 0 }
    val runStartedAt = activeRunStartedAtMillis
        ?: startedAt?.let { (it * 1_000).toLong() }
        ?: transcriptStart?.let { (it * 1_000).toLong() }
    return copy(
        messages = nextMessages,
        isStreaming = true,
        hostTurnRunning = true,
        activeRunStartedAtMillis = runStartedAt,
        runningTools = runningTools,
        liveActivitySegments = if (segments.isNotEmpty() || liveActivitySegments.isEmpty()) {
            segments
        } else {
            liveActivitySegments
        },
        liveToolActivity = runningTools.lastOrNull()?.displayName ?: liveToolActivity,
    )
}
