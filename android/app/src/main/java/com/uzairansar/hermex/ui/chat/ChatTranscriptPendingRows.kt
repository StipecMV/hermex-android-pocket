package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ChatMessage
import com.uzairansar.hermex.core.model.MessageAttachment
import kotlinx.serialization.Serializable

/**
 * A Hermes chat's send waiting for the reconnect (iOS `HermesWaitingSend`, #1407). The transcript
 * draws it as `ChatWaitingSendRow`: the queued prompt's dimmed bubble, "Waiting for connection" in
 * place of a time, and Cancel, which puts the text back in the composer.
 *
 * Held outside `messages` like iOS's `waitingSend`, and kept on disk until it goes out or is
 * cancelled, so a restart of the app never loses the message the user meant to send.
 */
@Serializable
data class WaitingSend(val text: String) {
    /** The row's id in the transcript; iOS `ChatWaitingSendRow` uses the same literal. */
    val id: String get() = ROW_ID

    companion object {
        const val ROW_ID = "hermes-waiting-send"
    }
}

/**
 * One prompt the host holds for a later turn, from a canonical `pending` row (iOS
 * `HermesQueuedPrompt`, #1602). The row's admission is what the host runs it as; [text] is
 * what its dimmed bubble shows and [rawText] is the row's own text, which Edit starts from
 * (#1935). [controls] are the actions the host's Webapp listed for that row (`replace`,
 * `steer`); missing or unknown values add nothing beyond Delete. [images] are this phone's
 * photos the prompt carried as attachments (#1644): the host's `pending` lists text only, so
 * the chip lives in memory by admission until the turn starts.
 */
data class QueuedPrompt(
    val admissionId: String,
    val text: String,
    val rawText: String = text,
    val controls: Set<String> = emptySet(),
    val images: List<MessageAttachment> = emptyList(),
) {
    /** What a Webapp host lets the user do with one queued prompt (iOS `HermesQueuedPrompt.Action`). */
    enum class Action {
        Edit,
        SteerNow,
        Delete,
    }

    companion object {
        /** A dashboard's single merged queue slot; it never offers per-prompt actions. */
        const val DASHBOARD_SLOT = "queued"
    }
}

/**
 * A turn the host lost across its restart (iOS `ChatLostTurn`, from `pending` status
 * `unknown`, #1602). [prompt] is its bubble, nil when the transcript already ends on that
 * prompt. [admissionId] and [generation] are what Discard acknowledges it with; both are
 * always present when the row came from the host.
 */
data class LostTurn(
    val prompt: String?,
    val admissionId: String,
    val generation: Int,
) {
    companion object {
        /** The row's id in the transcript (iOS `ChatLostTurn.rowID`). */
        const val ROW_ID = "hermes-lost-turn"
    }
}

/**
 * A chat whose queue Stop held (iOS `ChatQueuePause`, `ChatTranscriptView.swift:934-937`,
 * #1909): the transcript shows a "Paused / Resume" row above the still-listed queued prompts.
 * Tapping Resume sends `prompt.resume_queue`; the row goes once the host reports
 * `queue_held: false`.
 */
data class QueuePause(val isResuming: Boolean) {
    /** The row's id in the transcript (iOS `ChatQueuePause.rowID`). */
    val id: String get() = ROW_ID

    companion object {
        const val ROW_ID = "hermes-queue-pause"
    }
}

/**
 * When a plain-text Send waits for the reconnect instead of being refused (iOS
 * `ChatViewModel.offersWaitingSend` / `ChatComposerAccess.holdsSendOffline`): a chat showing its
 * offline cache, idle, with no files staged and nothing already waiting. Every other Send is held
 * while offline, and while one waits every Send is held.
 */
object ChatWaitingSendPolicy {
    fun offersWaitingSend(
        isViewingCachedData: Boolean,
        isStreaming: Boolean,
        hasAttachments: Boolean,
        hasWaitingSend: Boolean,
    ): Boolean = isViewingCachedData && !isStreaming && !hasAttachments && !hasWaitingSend

    /** Whether this draft waits for the connection rather than sending: plain text, offline. */
    fun holdsForConnection(
        isViewingCachedData: Boolean,
        isStreaming: Boolean,
        hasAttachments: Boolean,
        hasWaitingSend: Boolean,
        draft: String,
        isSlashCommand: Boolean,
        hasQuotes: Boolean = false,
    ): Boolean = !hasQuotes && draft.isNotBlank() && !isSlashCommand && offersWaitingSend(
        isViewingCachedData = isViewingCachedData,
        isStreaming = isStreaming,
        hasAttachments = hasAttachments,
        hasWaitingSend = hasWaitingSend,
    )

    /**
     * A waiting send goes out once its chat is live again and idle (iOS
     * `deliverWaitingSendIfReady`).
     */
    fun delivers(
        isViewingCachedData: Boolean,
        isStreaming: Boolean,
        hasWaitingSend: Boolean,
    ): Boolean = hasWaitingSend && !isViewingCachedData && !isStreaming
}

/**
 * The composer's draft once a send is returned to it (iOS `returnWaitingSend` / a failed send's
 * restore): the text ahead of anything typed since, unchanged when it is the draft already.
 */
internal fun composerDraftAfterReturnedSend(current: String, text: String): String = when {
    current.isBlank() -> text
    current == text -> current
    else -> "$text\n\n$current"
}

/**
 * The transcript's id for a host queued prompt's row (iOS keys the row by the admission).
 */
internal fun queuedPromptRowId(admissionId: String): String = "hermes-queued-prompt-$admissionId"

/**
 * Whether the transcript ends on [prompt], so the lost-turn row must not repeat its bubble
 * (iOS `ChatViewModel.lostTurn`: only the last message counts, and only when it is the user's).
 */
internal fun transcriptEndsOnPrompt(messages: List<ChatMessage>, prompt: String): Boolean {
    val last = messages.lastOrNull() ?: return false
    return last.role == "user" &&
        last.content?.trim() == prompt.trim()
}

/**
 * Whether the newest user bubble of the transcript already shows [prompt] — the optimistic send,
 * the running turn's inflight prompt, or the saved user row: a queued prompt with that text is
 * not drawn a second time (#630).
 */
internal fun transcriptEndsOnLatestPrompt(messages: List<ChatMessage>, prompt: String): Boolean {
    val lastUser = messages.lastOrNull { it.role == "user" } ?: return false
    return prompt.isNotBlank() && lastUser.displayText.trim() == prompt.trim()
}
