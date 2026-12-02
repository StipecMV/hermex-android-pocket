package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.model.ChatMessage
import com.uzairansar.hermex.core.network.HermesJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Tools, model-supplied reasoning, plan progress and notices for a bot's chat
 * (iOS `BotActivity.swift`, commit `6f3abb3a`).
 *
 * The same rules serve both sources, which never overlap: a full resume snapshot's
 * `messages` rows already carry settled tool rows and assistant reasoning
 * ([BotTranscriptProjection]), while the live turn reduces gateway events in
 * [BotTurnActivity]. Everything here is pure, so replay and live delivery share it.
 */

/**
 * The bot's plan from `todo.updated` events and the snapshot's `todo_state`.
 * Revision-monotonic: an older revision never replaces a newer one.
 */
data class BotPlan(
    val items: List<Item>,
    val revision: Int,
) {
    data class Item(
        val id: String,
        val content: String,
        /** `pending`, `in_progress`, `completed` or `cancelled`; anything else reads as pending. */
        val status: String,
    ) {
        val isDone: Boolean get() = status == "completed" || status == "cancelled"
    }

    val completedCount: Int get() = items.count { it.isDone }

    val current: Item?
        get() = items.firstOrNull { it.status == "in_progress" } ?: items.firstOrNull { !it.isDone }

    val isFinished: Boolean get() = items.all { it.isDone }

    /** True when this plan may replace [existing] under the revision-monotonic rule. */
    fun supersedes(existing: BotPlan?): Boolean = existing == null || revision >= existing.revision

    companion object {
        const val ITEM_LIMIT = 50

        /** Null when the payload is malformed or carries no items. */
        fun fromJson(json: JsonElement?): BotPlan? {
            val payload = json as? JsonObject ?: return null
            val rows = payload["todos"] as? JsonArray ?: return null
            val items = rows.take(ITEM_LIMIT).mapIndexedNotNull { index, row ->
                val item = row as? JsonObject ?: return@mapIndexedNotNull null
                val content = item.string("content") ?: return@mapIndexedNotNull null
                Item(
                    id = item.string("id") ?: "plan-$index",
                    content = content,
                    status = item.string("status") ?: "pending",
                )
            }
            if (items.isEmpty()) return null
            return BotPlan(items = items, revision = (payload.int("revision") ?: 0).coerceAtLeast(0))
        }
    }
}

/** A keyed notice from `notification.show`; the same key replaces in place. */
data class BotNotice(
    val id: String,
    val text: String,
    val level: String?,
) {
    val isWarning: Boolean get() = level == "warn" || level == "error"
}

/** How a tool row settled; the row is still running until `tool.complete` arrives. */
enum class BotToolStatus {
    Running,
    Success,
    Failure,
}

/**
 * One tool call as the bot transcript draws it: the same fields the shared
 * `ToolCall` carries, plus the completion state and duration the bot's live events
 * report and the core model does not (yet) keep.
 */
data class BotToolRow(
    val id: String,
    val name: String?,
    /** The result, as the log row's one-line detail reads it. */
    val preview: String?,
    val args: Map<String, JsonElement>?,
    val durationSeconds: Double?,
    val status: BotToolStatus,
) {
    val displayName: String
        get() = name?.trim()?.takeIf { it.isNotEmpty() }
            ?: preview?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()?.take(48)
            ?: id

    val isCompleted: Boolean get() = status != BotToolStatus.Running
}

/**
 * One turn's live work reduced from gateway events: tool rows, model-supplied
 * reasoning, keyed notices and memory review notes. Every collection is bounded
 * and the oldest entries drop first. [reduce] returns null for event types this
 * reducer does not consume, so a caller can tell activity from conversation.
 */
data class BotTurnActivity(
    val toolCalls: List<BotToolRow> = emptyList(),
    val reasoning: String = "",
    val notices: List<BotNotice> = emptyList(),
    val memoryNotes: List<String> = emptyList(),
) {
    val hasTurnWork: Boolean get() = toolCalls.isNotEmpty() || reasoning.isNotEmpty()

    /** Applies one event; null for types this reducer does not consume. */
    fun reduce(type: String, payload: JsonElement?): BotTurnActivity? = when (type) {
        "tool.start" -> reduceToolStart(payload)
        "tool.complete" -> reduceToolComplete(payload)
        "thinking.delta", "reasoning.delta", "reasoning.available" -> reduceReasoning(type, payload)
        "notification.show" -> reduceNotice(payload)
        "notification.clear" -> reduceNoticeClear(payload)
        "review.summary" -> reduceMemoryNote(payload)
        else -> null
    }

    /** Drops the turn's tool rows and reasoning once a settled snapshot carries them. */
    fun clearTurnWork(): BotTurnActivity = copy(toolCalls = emptyList(), reasoning = "")

    private fun reduceToolStart(payload: JsonElement?): BotTurnActivity {
        val objectPayload = payload as? JsonObject
        val id = toolId(objectPayload) ?: "bot-tool-${toolCalls.size}"
        val existing = toolCalls.indexOfFirst { it.id == id }
        val name = objectPayload?.string("name")
        val args = objectPayload?.get("args").arguments()
        if (existing >= 0) {
            val current = toolCalls[existing]
            val updated = current.copy(
                name = name ?: current.name,
                args = args ?: current.args,
            )
            return copy(toolCalls = toolCalls.updated(existing, updated))
        }
        val row = BotToolRow(
            id = id,
            name = name,
            preview = objectPayload?.string("context"),
            args = args,
            durationSeconds = null,
            status = BotToolStatus.Running,
        )
        return copy(toolCalls = (toolCalls + row).takeLast(TOOL_LIMIT))
    }

    private fun reduceToolComplete(payload: JsonElement?): BotTurnActivity {
        val objectPayload = payload as? JsonObject
        val id = toolId(objectPayload)
        val existing = id?.let { wanted -> toolCalls.indexOfFirst { it.id == wanted } } ?: -1
        val current = if (existing >= 0) {
            toolCalls[existing]
        } else {
            BotToolRow(
                id = id ?: "bot-tool-${toolCalls.size}",
                name = null,
                preview = null,
                args = null,
                durationSeconds = null,
                status = BotToolStatus.Running,
            )
        }
        val name = objectPayload?.string("name")
        val failure = objectPayload?.let { it.flag("is_error") } ?: resultFailure(objectPayload?.get("result"))
        val completed = current.copy(
            name = name?.takeIf { it.isNotEmpty() } ?: current.name,
            preview = resultPreview(objectPayload?.get("result")) ?: current.preview,
            args = objectPayload?.get("args").arguments() ?: current.args,
            durationSeconds = objectPayload?.let { it["duration_s"] as? JsonPrimitive }?.doubleOrNull
                ?: current.durationSeconds,
            status = if (failure == true) BotToolStatus.Failure else BotToolStatus.Success,
        )
        return if (existing >= 0) {
            copy(toolCalls = toolCalls.updated(existing, completed))
        } else {
            copy(toolCalls = (toolCalls + completed).takeLast(TOOL_LIMIT))
        }
    }

    private fun reduceReasoning(type: String, payload: JsonElement?): BotTurnActivity {
        val text = (payload as? JsonObject)?.string("text") ?: return this
        var next = reasoning
        // `reasoning.available` is a whole block; keep it off the previous line.
        if (type == "reasoning.available" && next.isNotEmpty() && !next.endsWith("\n")) next += "\n"
        next += text
        if (next.length > REASONING_LIMIT) next = next.takeLast(REASONING_LIMIT)
        return copy(reasoning = next)
    }

    private fun reduceNotice(payload: JsonElement?): BotTurnActivity {
        val objectPayload = payload as? JsonObject ?: return this
        val text = objectPayload.string("text") ?: return this
        val key = objectPayload.string("key") ?: objectPayload.string("id") ?: "notice-${notices.size}"
        val notice = BotNotice(id = key, text = text, level = objectPayload.string("level"))
        val existing = notices.indexOfFirst { it.id == key }
        val next = if (existing >= 0) {
            notices.updated(existing, notice)
        } else {
            (notices + notice).takeLast(NOTICE_LIMIT)
        }
        return copy(notices = next)
    }

    private fun reduceNoticeClear(payload: JsonElement?): BotTurnActivity {
        val key = (payload as? JsonObject)?.string("key") ?: return this
        return copy(notices = notices.filterNot { it.id == key })
    }

    private fun reduceMemoryNote(payload: JsonElement?): BotTurnActivity {
        val text = (payload as? JsonObject)?.string("text") ?: return this
        return copy(memoryNotes = (memoryNotes + text).takeLast(NOTICE_LIMIT))
    }

    companion object {
        const val TOOL_LIMIT = 64
        const val REASONING_LIMIT = 32_768
        const val NOTICE_LIMIT = 8

        /**
         * The result as the log row reads it: a string as is, any other JSON re-encoded
         * so envelope fields such as `error` are read.
         */
        fun resultPreview(result: JsonElement?): String? = when {
            result == null || result is JsonNull -> null
            result is JsonPrimitive && result.isString -> result.contentOrNull?.takeIf { it.isNotEmpty() }
            else -> result.toString()
        }

        private fun toolId(payload: JsonObject?): String? = payload?.string("tool_id")

        /**
         * True when the completed result says the call failed: an error envelope, a
         * non-zero exit code, or error-shaped output. Null when the result carries no
         * verdict either way.
         */
        fun resultFailure(result: JsonElement?): Boolean? {
            val preview = resultPreview(result) ?: return null
            parseEnvelope(preview)?.let { envelope ->
                if (envelope["error"] != null && envelope["error"] !is JsonNull) return true
                exitCodeOf(envelope)?.let { return it != 0 }
                return false
            }
            return looksLikeFailure(preview)
        }

        private fun parseEnvelope(preview: String): JsonObject? =
            runCatching { HermesJson.parseToJsonElement(preview) as? JsonObject }.getOrNull()

        private fun exitCodeOf(envelope: JsonObject): Int? =
            (envelope["exit_code"] ?: envelope["exitCode"])?.let { element ->
                (element as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() }
            }

        private val EXIT_CODE = Regex("""(?i)<exited with exit code (\d+)>\s*$""")

        private val FAILURE_PHRASES = listOf(
            "error:",
            "file not found",
            "no files found",
            "enoent",
            "no such file or directory",
            "no such file",
            "command not found",
            "commandnotfoundexception",
            "is not recognized as the name of a cmdlet",
            "a parameter cannot be found that matches parameter name",
            "cannot find path",
            "because it does not exist",
            "is not recognized",
        )

        private fun looksLikeFailure(text: String): Boolean {
            val stripped = text.trim()
            EXIT_CODE.find(stripped)?.let { match ->
                return (match.groupValues[1].toIntOrNull() ?: 0) != 0
            }
            val firstLine = stripped.lineSequence().firstOrNull { it.isNotBlank() }
                ?.trim()
                ?.lowercase()
                ?: return false
            return FAILURE_PHRASES.any { firstLine.contains(it) }
        }
    }
}

/** Settled tool rows and reasoning from a resume snapshot, placed before the message they precede. */
data class BotSettledActivity(
    val id: String,
    /** Null anchors the block after the last message. */
    val anchorMessageId: String?,
    val toolCalls: List<BotToolRow>,
    val reasoning: String?,
)

/** What the snapshot's `messages` rows project to: text turns and the work that precedes each. */
data class BotTranscript(
    val messages: List<ChatMessage>,
    val activity: List<BotSettledActivity>,
)

/**
 * Projects the snapshot's `messages` rows into text messages plus settled activity.
 * Message identity stays `<root>/<row index>`, so ids are stable across refreshes and
 * unaffected by how many tool rows sit between messages.
 */
object BotTranscriptProjection {
    fun project(history: List<JsonElement>, root: String): BotTranscript {
        val messages = mutableListOf<ChatMessage>()
        val activity = mutableListOf<BotSettledActivity>()
        var pendingTools = mutableListOf<BotToolRow>()
        val pendingReasoning = mutableListOf<String>()
        var pendingStart: Int? = null

        fun flush(anchor: String?) {
            val start = pendingStart ?: return
            if (pendingTools.isEmpty() && pendingReasoning.isEmpty()) return
            activity += BotSettledActivity(
                id = "$root/$start/activity",
                anchorMessageId = anchor,
                toolCalls = pendingTools,
                reasoning = pendingReasoning.takeIf { it.isNotEmpty() }?.joinToString("\n\n"),
            )
            pendingTools = mutableListOf()
            pendingReasoning.clear()
            pendingStart = null
        }

        history.forEachIndexed { index, element ->
            val row = element as? JsonObject ?: return@forEachIndexed
            when (row.string("role")) {
                "tool" -> {
                    if (pendingStart == null) pendingStart = index
                    pendingTools += BotToolRow(
                        id = "$root/$index",
                        name = row.string("name"),
                        preview = row.string("context"),
                        args = row["args"].arguments(),
                        durationSeconds = null,
                        status = BotToolStatus.Success,
                    )
                }

                "assistant", "user" -> {
                    val role = row.string("role").orEmpty()
                    if (role == "assistant") {
                        val reasoning = row.string("reasoning") ?: row.string("reasoning_content")
                        if (reasoning != null) {
                            if (pendingStart == null) pendingStart = index
                            pendingReasoning += reasoning
                        }
                    }
                    val text = row.string("text") ?: return@forEachIndexed
                    val id = "$root/$index"
                    flush(anchor = id)
                    messages += ChatMessage(role = role, content = text, messageId = id)
                }

                else -> Unit
            }
        }
        flush(anchor = null)
        return BotTranscript(messages = messages, activity = activity)
    }
}

/**
 * The activity a bot chat keeps: the live turn, the plan, the working label and the
 * settled blocks. [applyEvent] is the single entry point for gateway events, and mirrors
 * iOS `BotConversation.applyActivity`: plan and status events update local state without a
 * snapshot read, and every other activity type goes to [BotTurnActivity].
 */
data class BotActivityState(
    val live: BotTurnActivity = BotTurnActivity(),
    val plan: BotPlan? = null,
    /** `status.update` text while the bot works (compacting, compressing); null once ready. */
    val workStatus: String? = null,
    val settled: List<BotSettledActivity> = emptyList(),
) {
    /**
     * The new state for one gateway event, or null for events that carry conversation text
     * or turn state instead. [isActivityOnly] true means no snapshot read is needed while
     * the turn is known to be running.
     */
    fun applyEvent(type: String, payload: JsonElement?): BotActivityUpdate? = when (type) {
        "message.start" -> BotActivityUpdate(copy(live = BotTurnActivity(), workStatus = null), isActivityOnly = false)

        "todo.updated" -> {
            val next = BotPlan.fromJson(payload)
            BotActivityUpdate(
                state = if (next != null && next.supersedes(plan)) copy(plan = next) else this,
                isActivityOnly = true,
            )
        }

        "status.update" -> {
            val objectPayload = payload as? JsonObject
            val text = objectPayload?.string("text")
            BotActivityUpdate(
                state = copy(workStatus = if (objectPayload?.string("kind") == "ready" || text == null) null else text),
                isActivityOnly = true,
            )
        }

        else -> live.reduce(type, payload)?.let { BotActivityUpdate(copy(live = it), isActivityOnly = true) }
    }

    /**
     * Applies a read of the resume snapshot. Settled blocks come only from a full read;
     * the live rows wait for it instead of vanishing on the inflight read that first
     * reports idle, because only a full read carries the settled rows.
     */
    fun afterSnapshot(
        transcript: BotTranscript?,
        todoState: JsonElement?,
        isRunning: Boolean,
        isFullSnapshot: Boolean,
    ): BotActivityState {
        var next = this
        if (isFullSnapshot && transcript != null) next = next.copy(settled = transcript.activity)
        BotPlan.fromJson(todoState)?.let { candidate ->
            if (candidate.supersedes(next.plan)) next = next.copy(plan = candidate)
        }
        if (!isRunning) {
            next = next.copy(
                workStatus = null,
                live = if (isFullSnapshot) next.live.clearTurnWork() else next.live,
            )
        }
        return next
    }
}

/** One event's effect on [BotActivityState], and whether it was activity-only. */
data class BotActivityUpdate(
    val state: BotActivityState,
    val isActivityOnly: Boolean,
)

/** One gateway replay event, as the activity layer needs it. */
data class BotActivityEvent(
    val seq: Long,
    val type: String,
    val payload: JsonElement?,
)

/** The events a reconnect still has to apply, and whether the sequence was broken. */
data class BotReplayWindow(
    val events: List<BotActivityEvent>,
    val wasReset: Boolean,
)

/**
 * Replay policy from iOS `BotConversation.refresh`/`apply`: a continuous sequence applies
 * every missed event; a break rebuilds the current turn from the last `message.start` the
 * host's ring still holds, so overlap never duplicates a card. Without one, every live row
 * and notice is dropped rather than shown incomplete or stale, because a notice whose
 * clear fell in the gap has no snapshot state to reconcile it.
 */
object BotActivityReplay {
    fun window(
        events: List<BotActivityEvent>,
        lastSequence: Long,
        latestSequence: Long,
        truncated: Boolean,
        epochChanged: Boolean,
    ): BotReplayWindow {
        var cursor = lastSequence
        var wasReset = truncated || epochChanged
        val missed = mutableListOf<BotActivityEvent>()
        for (event in events) {
            when {
                event.seq <= cursor -> continue
                event.seq > latestSequence -> continue
                else -> {
                    if (event.seq != cursor + 1) wasReset = true
                    cursor = event.seq
                    missed += event
                }
            }
        }
        if (cursor < latestSequence) wasReset = true
        if (!wasReset) return BotReplayWindow(missed, wasReset = false)
        val start = missed.indexOfLast { it.type == "message.start" }
        if (start < 0) return BotReplayWindow(events = emptyList(), wasReset = true)
        return BotReplayWindow(missed.subList(start, missed.size), wasReset = true)
    }

    /** Applies a replay window to the activity state; unhandled events are ignored. */
    fun rebuild(state: BotActivityState, window: BotReplayWindow): BotActivityState {
        var next = state
        window.events.forEach { event ->
            next = next.applyEvent(event.type, event.payload)?.state ?: next
        }
        return next
    }
}

/* ---------------------------------------------------------------- local helpers */

/**
 * The host's string fields are strings, not numbers or booleans rendered as text: iOS's
 * `BotJSON.text` only reads a `.string` case, and a tolerant reader that accepted `true`
 * would put "true" in the transcript.
 */
private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

/**
 * Copy the plan row shows, long-press and all: one marker and the content per item.
 * Pure so the exact text the pasteboard receives is testable.
 */
object BotActivityPresentation {
    /** `[x]`, `[-]`, `[~]` or `[ ]` per item, the same markers iOS copies. */
    fun planMarker(status: String): String = when (status) {
        "completed" -> "[x]"
        "cancelled" -> "[-]"
        "in_progress" -> "[~]"
        else -> "[ ]"
    }

    /** The localization key for an item's state; unknown states read as pending. */
    fun planStatusKey(status: String): String = when (status) {
        "completed" -> "Done"
        "cancelled" -> "Cancelled"
        "in_progress" -> "In progress"
        else -> "Pending"
    }

    fun planCopyText(plan: BotPlan): String =
        plan.items.joinToString("\n") { "${planMarker(it.status)} ${it.content}" }

    /** `status.update` text while the bot works, else the plain working label. */
    fun workLabel(workStatus: String?): String =
        workStatus?.trim()?.takeIf { it.isNotEmpty() } ?: "Working"
}

private fun List<BotToolRow>.updated(index: Int, row: BotToolRow): List<BotToolRow> =
    toMutableList().also { it[index] = row }

private fun List<BotNotice>.updated(index: Int, notice: BotNotice): List<BotNotice> =
    toMutableList().also { it[index] = notice }

/** Tool arguments in the shape the log row renders; null for anything but a non-empty object. */
internal fun JsonElement?.arguments(): Map<String, JsonElement>? {
    val payload = this as? JsonObject ?: return null
    return payload.takeIf { it.isNotEmpty() }
}
