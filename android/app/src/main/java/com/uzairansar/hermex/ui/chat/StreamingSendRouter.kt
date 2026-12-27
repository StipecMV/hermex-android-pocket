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
 * How a Hermes-host slash command runs in a Hermes chat (iOS `submitHermesStreamingMessage`
 * mode pick, `ChatViewModel.swift:3685-3689`, and the `/workspace` / `/interrupt` guards in
 * `a6c2535c`): a Hermes chat never falls through to the SSE `cancel + send` path.
 */
enum class HermesSlashRoute {
    /** Idle: submit as a normal send. */
    Send,

    /** Mid-run Steer: `session.steer` answers; attachments keep the text queued instead. */
    Steer,

    /** Mid-run Queue: `prompt.submit` queued. */
    Queue,

    /** Mid-run Interrupt: `session.redirect` with the text; attachments stay staged. */
    Redirect,

    /** Mid-run `/workspace`: refused — wait for the response, keep the draft. */
    WaitForResponse,
}

/**
 * A turn is text, attachments, or both (iOS d4201689 / #1423, 8f2044c4 / #407).
 *
 * A file-only draft has nothing to steer and nothing to interrupt for, so mid-run it is
 * always queued — the choice between Steer/Queue/Interrupt only applies to text.
 */
object StreamingSendRouter {
    /**
     * [stagedFilesDropSteer] is [ChatSendChoicePolicy.stagedFilesDropSteer] (#665): on a canonical
     * host with staged files a Steer queues instead — `session.steer` carries no attachments, so
     * the files ride with the queued prompt rather than being left behind (iOS
     * `submitHermesStreamingMessage`: `behavior == .steer && !pendingAttachments.isEmpty ? .queue`).
     */
    fun route(
        text: String,
        attachmentCount: Int,
        isStreaming: Boolean,
        behavior: StreamingSendBehavior,
        stagedFilesDropSteer: Boolean = false,
    ): StreamingSendRoute {
        val hasText = text.isNotBlank()
        if (!hasText && attachmentCount == 0) return StreamingSendRoute.Ignore
        if (!isStreaming) return StreamingSendRoute.Send
        if (!hasText) return StreamingSendRoute.QueueOnly
        return when (behavior) {
            StreamingSendBehavior.Steer -> if (stagedFilesDropSteer) StreamingSendRoute.Queue else StreamingSendRoute.Steer
            StreamingSendBehavior.Queue -> StreamingSendRoute.Queue
            StreamingSendBehavior.Interrupt -> StreamingSendRoute.Interrupt
        }
    }

    /**
     * The Hermes-chat route for a slash command that carries a message (`/interrupt`), the
     * pure twin of iOS's mode pick: Steer with staged attachments queues instead (only a
     * fresh turn carries files), Interrupt mid-run redirects, Queue mid-run queues.
     */
    fun hermesSlashRoute(
        hasAttachments: Boolean,
        isStreaming: Boolean,
        behavior: StreamingSendBehavior,
    ): HermesSlashRoute {
        if (!isStreaming) return HermesSlashRoute.Send
        return when (behavior) {
            StreamingSendBehavior.Steer ->
                if (hasAttachments) HermesSlashRoute.Queue else HermesSlashRoute.Steer

            StreamingSendBehavior.Queue -> HermesSlashRoute.Queue
            StreamingSendBehavior.Interrupt -> HermesSlashRoute.Redirect
        }
    }

    /** Whether `/workspace` may move the folder now (iOS refuses mid-run, keeping the draft). */
    fun hermesWorkspaceRoute(isStreaming: Boolean): HermesSlashRoute =
        if (isStreaming) HermesSlashRoute.WaitForResponse else HermesSlashRoute.Send
}
