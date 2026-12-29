package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ChatMessage

/**
 * Retry on a failed Hermes turn's outcome row as iOS 2.2.0 cuts it (#261): the host's raw
 * prompt again, cut at the failed prompt's saved row (`ChatViewModel.swift:6440-6449`,
 * `rewindHermesTranscript` `:6474-6490`).
 *
 * iOS keeps that row as `HermesChatActivity.failedPromptRowID`, from the `session.resume`
 * snapshot's `inflight.started_at` and the newest transcript rows
 * (`HermesChatTurnCoordinator.savedPromptRowID`, `:1667-1691`): the last turn boundary row dated
 * from the failed turn's start, and nil — Retry hidden — when no row is dated so or a later turn
 * saved its prompt too, "so Retry never cuts at another turn's prompt".
 *
 * Android's transcript rows are the host's own `messages.id` (`ChatMessage.id`), so the failed
 * turn's prompt is the newest user row the chat holds, and that row is its id. The same rule
 * makes the cut safe: a chat that holds no user row, or one with no saved id (an optimistic row
 * the host never saved), has no row to cut and Retry stays hidden.
 */
/**
 * What Retry acts on (iOS `HermesChatActivity.retryTarget`): the failed prompt's row and its text.
 */
data class TurnRetryTarget(val rowId: Int, val text: String)

internal object TurnRetryRewind {

    /** The host's row for `message` (`messages.id`), or null while it exists only locally. */
    fun rowId(message: ChatMessage): Int? =
        message.id?.trim()?.toIntOrNull()?.takeIf { it > 0 }

    /** The failed turn's prompt's row: the newest user row the transcript holds. */
    fun failedPromptRowId(messages: List<ChatMessage>): Int? =
        messages.lastOrNull { it.role == "user" }?.let(::rowId)

    /**
     * The transcript a cut at [rowId] leaves (iOS `removeCutRows`): every row above the failed
     * prompt, then [prompt] where the cut began. Null when the chat does not show that row — the
     * cut would take rows the person never saw, so nothing is changed.
     */
    fun cut(messages: List<ChatMessage>, rowId: Int, prompt: ChatMessage): List<ChatMessage>? {
        val start = messages.indexOfFirst { current -> this.rowId(current) == rowId }
        if (start < 0) return null
        return messages.subList(0, start).toList() + prompt
    }

    /**
     * The failure copy for a refused rewind (iOS `hermesHistoryFailure`): a row the host can
     * never cut says so and hides Retry; a session that moved past the fence asks for a reopen;
     * anything else keeps the host's own words.
     */
    fun failureMessage(code: Int?, reason: String?, detail: String?): String = when {
        // #685: a canonical host's structured refusal, aligned with iOS `hermesHistoryFailure`:
        // 4001 `invalid_params` is the row that can never be cut (a message that was summarized
        // when the session was compacted answers `detail: "compacted: …"` — the host's own
        // sentence is not the person's copy), 4001 `session_busy`/4009 ask to wait, 4033 the
        // fence moved.
        code == 4001 && reason == "invalid_params" -> "This message can’t be changed any more."
        code == 4001 && reason == "session_busy" -> "Wait for the current reply to finish."
        code == 4009 -> "Wait for the current reply to finish."
        code == 4018 -> "This message can’t be changed any more."
        code == 4033 -> "This chat changed on the server. Reopen it and try again."
        reason == "session_busy" -> "Wait for the current reply to finish."
        reason in CHANGED_REASONS -> "This chat changed on the server. Reopen it and try again."
        !detail.isNullOrBlank() -> detail.trim()
        else -> "Reconnect to the server to retry messages."
    }

    /** The `session.mutate` refusal reasons that mean the fence is stale (iOS `HermesFenceRefusal`). */
    private val CHANGED_REASONS = setOf("revision_conflict", "stale_generation", "admission_conflict")
}
