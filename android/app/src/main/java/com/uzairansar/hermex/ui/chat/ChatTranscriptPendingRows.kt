package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ChatMessage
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
 * A turn the host lost across its restart (iOS `ChatLostTurn`). [prompt] is its bubble, nil when
 * the transcript already ends on that prompt.
 */
data class LostTurn(val prompt: String?) {
    companion object {
        /** The row's id in the transcript (iOS `ChatLostTurn.rowID`). */
        const val ROW_ID = "hermes-lost-turn"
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
    ): Boolean = draft.isNotBlank() && !isSlashCommand && offersWaitingSend(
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
 * The lost turn's trigger (iOS `HermesChatTurnCoordinator.applyPending`'s `.unknown` admission,
 * which the webui transport has no pending row for): a run the app followed ended without a reply
 * and the host's live transcript still has none after the last prompt. A transcript that ends on
 * its prompt needs no bubble; one that ends elsewhere shows the prompt above the notice.
 */
object ChatLostTurnPolicy {
    fun lostTurn(
        messages: List<ChatMessage>,
        isViewingCachedData: Boolean,
        isStreaming: Boolean,
    ): LostTurn? {
        if (isViewingCachedData || isStreaming) return null
        val promptIndex = messages.indexOfLast { it.role == "user" }
        if (promptIndex < 0) return null
        val answered = messages.drop(promptIndex + 1).any { message ->
            message.role == "assistant" && message.displayText.isNotBlank()
        }
        if (answered) return null
        val prompt = messages[promptIndex].displayText.trim().takeIf { it.isNotBlank() }
        return LostTurn(prompt = if (promptIndex == messages.lastIndex) null else prompt)
    }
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
