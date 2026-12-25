package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ToolCall
import com.uzairansar.hermex.core.model.ToolCallFunction
import com.uzairansar.hermex.transport.HermesEvent
import com.uzairansar.hermex.transport.HermesReplayWindow
import com.uzairansar.hermex.ui.bots.text
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/** How a host turn ended, as `message.complete {status}` names it (iOS `Ending`). */
internal enum class HostTurnOutcome { Completed, Cancelled, Failed }

/**
 * What one host event asks the transcript to do. The chat's state machine applies these to
 * the same streaming row the SSE path uses; nothing here touches Compose.
 */
internal sealed interface HostTranscriptChange {
    /** A host turn began: a new live assistant row, the previous one kept as a message. */
    data class Started(val admissionId: String?) : HostTranscriptChange

    /** Text to append to the live row through the streaming pace queue. */
    data class Append(val text: String) : HostTranscriptChange

    /** The whole live row's text, shown at once (`message.interim` arrives already complete). */
    data class ReplaceLiveText(val text: String) : HostTranscriptChange

    /** `reasoning.delta` text for the thinking row. */
    data class Reasoning(val text: String) : HostTranscriptChange

    /** `tool.start`: a running tool's card, keyed by the call id the host names (#1835). */
    data class ToolStarted(val tool: ToolCall) : HostTranscriptChange

    /** `tool.complete`: the call that finished, by its id when the host sent one (#1835). */
    data class ToolCompleted(
        val id: String?,
        val name: String?,
        /** The completed call with its result preview, error and image (iOS `liveToolCalls`, #1934). */
        val tool: ToolCall? = null,
    ) : HostTranscriptChange

    /**
     * `message.complete`: the turn is over, with the host's own reply when it sent one, and the
     * frame's payload so the chat can read how it ended (`HermesTurnOutcome`).
     */
    data class Settled(
        val outcome: HostTurnOutcome,
        val text: String?,
        val payload: JsonObject,
    ) : HostTranscriptChange

    /** `error`: a warning or a refusal. The turn stays open until the host settles it (iOS). */
    data class Failed(val message: String) : HostTranscriptChange
}

/**
 * The host socket's events as transcript steps (iOS 2.2.0 `HermesChatTurnCoordinator.apply(_:live:)`).
 *
 * `message.start` opens a turn, `message.delta` appends to it, `message.interim` replaces what is
 * shown, `reasoning.delta` feeds the thinking row and `message.complete` settles the turn.
 *
 * Reconnects are the reason this class exists: the host answers `session.events.since(last_seen)`
 * by replaying the last events, so every numbered delta goes through a [HermesReplayWindow] and
 * anything at or below the watermark is dropped instead of being appended twice. An unnumbered
 * delta is never dropped — that is the transport's contract for events outside the numbered
 * stream.
 *
 * Tool calls, titles and approval prompts are not transcript text; issue #4 owns those rows.
 */
internal class HostTranscriptStream(
    private val window: HermesReplayWindow = HermesReplayWindow(),
) {
    /** The text the live assistant row should hold, as the host has streamed it so far. */
    var liveText: String = ""
        private set

    /** The watermark a reconnect asks the host to replay after. */
    val lastSeen: Int
        get() = window.lastSeen

    private var admissionId: String? = null
    private var isTurnOpen = false
    private val liveToolIds = mutableSetOf<String>()
    private var localToolSerial = 0

    /** A new session, or a host that rebuilt its stream from zero: forget what was seen. */
    fun reset() {
        window.reset()
        liveText = ""
        admissionId = null
        isTurnOpen = false
        liveToolIds.clear()
    }

    /**
     * A `session.resume` snapshot saying the host is still running a turn (#630, iOS `reconcile`'s
     * `beginTurn`): the turn is already open, with [liveText] the reply so far. The next delta
     * appends to that row instead of starting a second one, the restored running tool cards stay
     * until the host completes them, and `message.complete` settles the turn.
     */
    fun adoptRunningTurn(liveText: String = "") {
        isTurnOpen = true
        admissionId = null
        this.liveText = liveText
    }

    fun apply(event: HermesEvent): List<HostTranscriptChange> {
        val changes = mutableListOf<HostTranscriptChange>()
        when (event) {
            is HermesEvent.MessageStart -> {
                // The same start replayed around a rebuild must not wipe what it already began.
                if (isTurnOpen && event.admissionId != null && event.admissionId == admissionId) {
                    return emptyList()
                }
                // An adopted running turn (#630) has no admission of its own: a start with none
                // is the host repeating the turn already open, not a second one.
                if (isTurnOpen && event.admissionId == null && admissionId == null) {
                    return emptyList()
                }
                liveText = ""
                isTurnOpen = true
                admissionId = event.admissionId
                changes += HostTranscriptChange.Started(event.admissionId)
            }

            is HermesEvent.MessageDelta -> {
                if (window.isDuplicate(event.seq)) return emptyList()
                window.adopt(event.seq)
                if (event.text.isEmpty()) return emptyList()
                openTurnIfNeeded(changes)
                liveText += event.text
                changes += HostTranscriptChange.Append(event.text)
            }

            is HermesEvent.MessageInterim -> {
                val text = event.text?.trim().orEmpty()
                if (event.alreadyStreamed == true || text.isEmpty()) return emptyList()
                openTurnIfNeeded(changes)
                // Already in the row: the host repeats the interim it has streamed.
                if (liveText.trimEnd().endsWith(text)) return emptyList()
                liveText = if (liveText.isBlank()) text else "$liveText\n\n$text"
                changes += HostTranscriptChange.ReplaceLiveText(liveText)
            }

            is HermesEvent.ReasoningDelta -> {
                if (event.text.isEmpty()) return emptyList()
                openTurnIfNeeded(changes)
                changes += HostTranscriptChange.Reasoning(event.text)
            }

            is HermesEvent.MessageComplete -> {
                // A queued admission the host withdrew before it ran: no turn ran, this one goes on.
                if (event.admissionId != null && !event.hasGeneration) return emptyList()
                if (!isTurnOpen) return emptyList()
                isTurnOpen = false
                admissionId = null
                liveToolIds.clear()
                changes += HostTranscriptChange.Settled(event.outcome(), event.text("text"), event.payload)
            }

            is HermesEvent.ToolEvent -> {
                val id = event.payload.text("id")
                    ?: event.payload.text("call_id")
                    ?: event.payload.text("tool_call_id")
                    ?: event.payload.text("tool_id")
                    ?: event.payload.text("tid")
                if (event.completed) {
                    changes += HostTranscriptChange.ToolCompleted(
                        id = id,
                        name = event.name,
                        tool = ToolCall(
                            id = id ?: "live-tool-${++localToolSerial}",
                            type = "function",
                            function = event.name?.let { ToolCallFunction(name = it) },
                            name = event.name,
                            preview = resultPreview(event.payload["result"]),
                            args = event.payload.argumentMap("args"),
                            isError = if (event.payload.flag("is_error") == true) true else null,
                            imagePath = event.payload.text("image_path"),
                        ),
                    )
                } else {
                    // A running tool card is keyed by the host's call id (#1835); a frame with
                    // no id cannot update one later, so it stays a side frame.
                    if (id == null) return emptyList()
                    // A repeated `tool.start` for a call already running updates the same card
                    // instead of adding a second one (#1835).
                    if (liveToolIds.contains(id)) return emptyList()
                    liveToolIds.add(id)
                    val tool = ToolCall(
                        id = id ?: "live-tool-${++localToolSerial}",
                        type = "function",
                        function = event.name?.let { ToolCallFunction(name = it) },
                        name = event.name,
                        args = event.payload.argumentMap("args"),
                    )
                    changes += HostTranscriptChange.ToolStarted(tool)
                }
            }

            is HermesEvent.ErrorEvent -> {
                if (event.message.isBlank()) return emptyList()
                changes += HostTranscriptChange.Failed(event.message)
            }

            else -> Unit
        }
        return changes
    }

    /** iOS `ensureTurn()`: a delta that arrives before the start (a late attach) still renders. */
    private fun openTurnIfNeeded(changes: MutableList<HostTranscriptChange>) {
        if (isTurnOpen) return
        isTurnOpen = true
        admissionId = null
        liveText = ""
        changes += HostTranscriptChange.Started(null)
    }

    private fun HermesEvent.text(key: String): String? =
        payload[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.argumentMap(key: String): Map<String, JsonElement>? =
        (this[key] as? JsonObject)?.takeIf { it.isNotEmpty() }?.toMap()

    private fun JsonObject.flag(key: String): Boolean? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        primitive.booleanOrNull?.let { return it }
        return when (primitive.contentOrNull?.trim()?.lowercase()) {
            "true", "1", "yes" -> true
            "false", "0", "no" -> false
            else -> null
        }
    }

    /** iOS `BotJSON.toolResultPreview`: text as-is, any other value as its JSON encoding. */
    private fun resultPreview(value: JsonElement?): String? = when (value) {
        null, is JsonNull -> null
        is JsonPrimitive -> if (value.isString) value.content.takeIf { it.isNotEmpty() } else value.content
        else -> value.toString()
    }

    private fun HermesEvent.MessageComplete.outcome(): HostTurnOutcome =
        when (payload["status"]?.jsonPrimitive?.contentOrNull) {
            "interrupted" -> HostTurnOutcome.Cancelled
            "error" -> HostTurnOutcome.Failed
            else -> HostTurnOutcome.Completed
        }
}
