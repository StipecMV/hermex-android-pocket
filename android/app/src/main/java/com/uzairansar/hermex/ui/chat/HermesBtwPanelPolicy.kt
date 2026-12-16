package com.uzairansar.hermex.ui.chat

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * One `/btw` side question in a Hermes session (iOS `HermesBtw` and its `State`,
 * `HermesChatSideTasks.swift:7-23`): answered from a snapshot of the chat with tools off,
 * beside the running turn, and never written into the transcript.
 */
sealed interface HermesBtwState {
    /** Asked; waiting for its `btw.complete`. */
    data object Waiting : HermesBtwState

    /** The host's answer. Empty when it produced none. */
    data class Answered(val text: String) : HermesBtwState

    /** A reconnect lost the answer, or the host never confirmed the question. */
    data object Unavailable : HermesBtwState
}

data class HermesBtw(
    /** This ask, so a reply never lands on a later one. */
    val id: String,
    val question: String,
    /** The host's `btw_…` id, once the ask is confirmed. */
    val taskId: String? = null,
    val state: HermesBtwState = HermesBtwState.Waiting,
)

/** A `btw.complete` payload's task id and text (iOS `HermesChatSideTasks.receive`). */
internal data class HermesBtwCompletion(val taskId: String, val text: String)

/** Pure parsing and copy rules for the `/btw` panel. */
internal object HermesBtwPolicy {
    const val UsageError = "Usage: /btw <question>"
    const val AskingError = "Wait for the current /btw answer to finish first."
    const val ReconnectError = "Reconnect to the server to ask a side question."
    const val RefusedError = "Hermes did not accept this side question."

    /** The question `/btw` asks: trimmed, or null when it is blank. */
    fun question(args: String): String? = args.trim().takeIf { it.isNotEmpty() }

    /** A `btw.complete` frame, or null when it names no task. */
    fun complete(payload: JsonObject): HermesBtwCompletion? {
        val taskId = payload.text("task_id")?.takeIf { it.isNotBlank() } ?: return null
        return HermesBtwCompletion(taskId = taskId, text = payload.text("text").orEmpty())
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull
}

/**
 * The `/btw` panel of one Hermes session: one question at a time, its completion matched by
 * task id, and an early completion kept until the ask's reply names its task. Mirrors
 * `HermesChatSideTasks`'s `btw` half (`HermesChatSideTasks.swift:81-283`) without any Android
 * or coroutine dependency, so the transitions are unit-tested directly.
 */
internal class HermesBtwPanel {
    /** The question the panel shows; nil once closed. */
    var btw: HermesBtw? = null
        private set

    /** A question is out and unanswered; only one at a time. */
    val isAsking: Boolean get() = btw?.state == HermesBtwState.Waiting

    /** Completions whose task id this chat has not learned yet: the host can finish a task
     * before its reply to the ask is read. Kept only while an ask is in flight. */
    private var startsInFlight = 0
    private val unclaimed = mutableMapOf<String, String>()

    /** Opens the panel on a new question, replacing whatever it showed. */
    fun ask(id: String, question: String): HermesBtw {
        val asked = HermesBtw(id = id, question = question)
        btw = asked
        return asked
    }

    /** One `prompt.btw` write is in flight. */
    fun beginStart() {
        startsInFlight += 1
    }

    /** The ask settled (or failed); unclaimed completions are dropped with it. */
    fun endStart() {
        startsInFlight = (startsInFlight - 1).coerceAtLeast(0)
        if (startsInFlight == 0) unclaimed.clear()
    }

    /** The host confirmed the question: record its task id, or mark the answer unavailable. */
    fun acceptTaskId(id: String, taskId: String?) {
        val current = btw ?: return
        if (current.id != id) return
        val clean = taskId?.takeIf { it.isNotBlank() }
        if (clean == null) {
            setState(id, HermesBtwState.Unavailable)
            return
        }
        btw = current.copy(taskId = clean)
        unclaimed.remove(clean)?.let { text -> setState(id, HermesBtwState.Answered(text)) }
    }

    /** A `btw.complete` frame. Unknown ids are ignored unless a start is in flight. */
    fun receiveComplete(taskId: String?, text: String) {
        val clean = taskId?.takeIf { it.isNotBlank() } ?: return
        val current = btw
        if (current != null && current.taskId == clean) {
            setState(current.id, HermesBtwState.Answered(text))
        } else if (startsInFlight > 0) {
            unclaimed[clean] = text
        }
    }

    /** The host never confirmed the question: the panel says the answer is unavailable. */
    fun markUnavailable(id: String) {
        setState(id, HermesBtwState.Unavailable)
    }

    /** The ask was refused or never sent: the panel closes. */
    fun dismiss(id: String) {
        if (btw?.id == id) btw = null
    }

    /** Closes the panel. The host still answers; the answer is ignored. */
    fun close() {
        btw = null
    }

    /** An attach's replay lost frames: a waiting question can no longer get its answer. */
    fun didReplayLostFrames() {
        val current = btw ?: return
        if (current.state == HermesBtwState.Waiting) {
            btw = current.copy(state = HermesBtwState.Unavailable)
        }
    }

    /** The host replaced the chat: its question and completions stay with it. */
    fun forgetChat() {
        btw = null
        unclaimed.clear()
        startsInFlight = 0
    }

    private fun setState(id: String, state: HermesBtwState) {
        val current = btw ?: return
        if (current.id == id) btw = current.copy(state = state)
    }
}
