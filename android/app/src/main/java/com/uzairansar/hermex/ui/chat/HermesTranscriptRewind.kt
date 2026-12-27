package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ChatMessage

/**
 * Edit and Regenerate on a canonical Hermes host (#666, iOS `ChatViewModel.hermesRewindPrompt`,
 * `ChatViewModel.swift:5929-5935`): both cut the transcript at the **user** prompt row that opens
 * the turn the tapped message belongs to — the nearest user row at or before it, skipping steer
 * rows (iOS `opensHermesTurn`: `role == "user" && !isSteerMessage`). A canonical
 * `session.mutate {operation: "rewind", payload: {target_message_id}}` only accepts a user row
 * (`persistence/sqlite/conversation/_store/mutation_transcript.py:25`).
 */
internal object HermesTranscriptRewind {

    /** The copy for a message whose prompt row the host transcript no longer carries. */
    const val UNCUTTABLE_MESSAGE = "This message can’t be changed any more."

    /**
     * The host's row id (`messages.id`) of the user prompt that opens the turn around
     * [visibleIndex], or null when no row above it is a saved user prompt (an optimistic row the
     * host never stored, or a chat that loaded no user row at all).
     */
    fun promptRowId(messages: List<ChatMessage>, visibleIndex: Int): Int? {
        if (messages.isEmpty()) return null
        val start = visibleIndex.coerceIn(0, messages.lastIndex)
        for (index in start downTo 0) {
            val message = messages[index]
            if (message.role != "user") continue
            if (message.displayKind?.lowercase() == "steer") continue
            return TurnRetryRewind.rowId(message)
        }
        return null
    }
}
