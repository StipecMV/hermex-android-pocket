package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.data.preferences.StreamingSendBehavior

/** What a Send while the assistant is still responding should do. */
enum class StreamingSendRoute {
    Ignore,
    Send,
    QueueOnly,
    Steer,
    Queue,
    Interrupt,
}

/**
 * A turn is text, attachments, or both (iOS d4201689 / #1423, 8f2044c4 / #407).
 *
 * A file-only draft has nothing to steer and nothing to interrupt for, so mid-run it is
 * always queued — the choice between Steer/Queue/Interrupt only applies to text.
 */
object StreamingSendRouter {
    fun route(
        text: String,
        attachmentCount: Int,
        isStreaming: Boolean,
        behavior: StreamingSendBehavior,
    ): StreamingSendRoute {
        val hasText = text.isNotBlank()
        if (!hasText && attachmentCount == 0) return StreamingSendRoute.Ignore
        if (!isStreaming) return StreamingSendRoute.Send
        if (!hasText) return StreamingSendRoute.QueueOnly
        return when (behavior) {
            StreamingSendBehavior.Steer -> StreamingSendRoute.Steer
            StreamingSendBehavior.Queue -> StreamingSendRoute.Queue
            StreamingSendBehavior.Interrupt -> StreamingSendRoute.Interrupt
        }
    }
}
