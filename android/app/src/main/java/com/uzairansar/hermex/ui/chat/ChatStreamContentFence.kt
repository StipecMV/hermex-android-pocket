package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.network.SseEvent

/**
 * Terminal-content fence — mirrors iOS `ChatStreamCoordinator` fix ce911562 (#288).
 *
 * When a response completes, the transport can still deliver content that was already
 * queued (tokens, interim text, reasoning, tool cards) before `stream_end` arrives.
 * That content belongs to a finished turn and must not reach the transcript a second
 * time. Metadata events (title, approvals, clarify prompts, steering leftovers) stay
 * allowed so the post-`done` metadata path keeps working.
 *
 * The fence is per stream attachment: [ChatViewModel.attachStream] creates a fresh
 * instance for every run, so a new send starts unfenced.
 */
class ChatStreamContentFence {
    var isActive: Boolean = false
        private set

    /** Closes the fence once a terminal event has been observed. */
    fun observe(event: SseEvent) {
        when (event) {
            is SseEvent.Done,
            SseEvent.StreamEnd,
            is SseEvent.Cancelled,
            is SseEvent.Error,
            -> isActive = true

            else -> Unit
        }
    }

    /** Returns true when the event may still reach the UI. */
    fun allows(event: SseEvent): Boolean {
        if (!isActive) return true
        return when (event) {
            is SseEvent.Token,
            is SseEvent.InterimAssistant,
            is SseEvent.Reasoning,
            is SseEvent.ToolStarted,
            is SseEvent.ToolCompleted,
            -> false

            else -> true
        }
    }
}
