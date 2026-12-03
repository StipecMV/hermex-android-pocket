package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.transport.HermesEvent
import com.uzairansar.hermex.transport.HermesReplayWindow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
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

    /** A new session, or a host that rebuilt its stream from zero: forget what was seen. */
    fun reset() {
        window.reset()
        liveText = ""
        admissionId = null
        isTurnOpen = false
    }

    fun apply(event: HermesEvent): List<HostTranscriptChange> {
        val changes = mutableListOf<HostTranscriptChange>()
        when (event) {
            is HermesEvent.MessageStart -> {
                // The same start replayed around a rebuild must not wipe what it already began.
                if (isTurnOpen && event.admissionId != null && event.admissionId == admissionId) {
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
                changes += HostTranscriptChange.Settled(event.outcome(), event.text("text"), event.payload)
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

    private fun HermesEvent.MessageComplete.outcome(): HostTurnOutcome =
        when (payload["status"]?.jsonPrimitive?.contentOrNull) {
            "interrupted" -> HostTurnOutcome.Cancelled
            "error" -> HostTurnOutcome.Failed
            else -> HostTurnOutcome.Completed
        }
}
