package com.uzairansar.hermex.ui.chat

/**
 * A successfully completed Hermes reply captured when `message.complete` settles the turn,
 * before a queued next turn can replace the streaming row (iOS
 * `ChatViewModel.CompletedReply`, #1936).
 */
data class ChatCompletedReply(
    val runId: String,
    val text: String,
)

/**
 * Port of iOS `ChatView.watchedRunIDs` + `announceCompletedReply` (#1936).
 *
 * A reply is read aloud only when the chat watched its run on screen in the active scene until
 * completion arrived live. Leaving the chat, locking the phone or switching apps clears the
 * watched runs, so a reply recovered on return is never read. The view checks the screen reader
 * again just before posting; a watched run is spent even when that check says no.
 */
internal class TranscriptReplyReadAloudTracker {
    private val watchedRunIds = mutableSetOf<String>()

    fun onActiveRunChanged(
        previousRunId: String?,
        runId: String?,
        isOnScreen: Boolean,
        isSceneActive: Boolean,
    ) {
        if (previousRunId != null) watchedRunIds.remove(previousRunId)
        if (runId != null && isOnScreen && isSceneActive) watchedRunIds.add(runId)
    }

    fun forgetWatchedRuns() {
        watchedRunIds.clear()
    }

    fun replyToRead(
        reply: ChatCompletedReply?,
        screenReaderRunning: Boolean,
        isOnScreen: Boolean,
        isSceneActive: Boolean,
    ): String? {
        if (reply == null) return null
        if (!watchedRunIds.remove(reply.runId)) return null
        if (!screenReaderRunning || !isOnScreen || !isSceneActive) return null
        return reply.text
    }
}
