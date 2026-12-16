package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ChatMessage

/**
 * Ported 1:1 from iOS `TranscriptMessageMetaPolicy` (`ChatMessageMeta.swift`, v2.2.0): the
 * render IDs of the last bubble-bearing reply of each settled assistant turn.
 */
internal object TranscriptMessageMetaPolicy {
    fun terminalReplyRenderIDs(
        transcriptMessages: List<TranscriptMessage>,
        messages: List<ChatMessage>,
        messageOffset: Int?,
        rendersBubble: (ChatMessage) -> Boolean,
        isStreamActive: Boolean,
        streamingAssistantMessageID: String?,
    ): Set<String> {
        val turnKeyByAnchorID = TranscriptTurnClassifier.assistantTurnKeysByAnchorID(
            messages,
            messageOffset,
        )
        val unsettledTurnKey = if (isStreamActive) {
            TranscriptTurnClassifier.latestTurnKey(messages, messageOffset)
        } else {
            null
        }
        val streamingTurnKey = streamingAssistantMessageID?.let { turnKeyByAnchorID[it] }

        val lastReplyByTurnKey = linkedMapOf<String, String>()
        for (transcriptMessage in transcriptMessages) {
            val message = transcriptMessage.message
            if (message.role != "assistant" || !rendersBubble(message)) continue
            val turnKey = turnKeyByAnchorID[transcriptMessage.anchorID] ?: continue
            if (turnKey == unsettledTurnKey || turnKey == streamingTurnKey) continue
            lastReplyByTurnKey[turnKey] = transcriptMessage.renderID
        }

        return lastReplyByTurnKey.values.toSet()
    }
}

/**
 * Ported 1:1 from iOS `ChatCompletionScrollPolicy` (`ChatScrollPolicy.swift:371-414`, v2.2.0).
 *
 * A run keeps reader ownership even after an explicit latest/send re-arms follow. Only an
 * owned successful completion can consume this one-shot permission, and then the viewport
 * moves to the beginning of the completed response when the setting asks for it.
 */
internal class ChatCompletionScrollPolicy {
    private var streamID: String? = null
    private var readerTookOwnership = false
    private var consumed = false

    fun begin(streamID: String, isFollowing: Boolean) {
        if (this.streamID == streamID) return
        this.streamID = streamID
        readerTookOwnership = !isFollowing
        consumed = false
    }

    fun observe(event: TranscriptFollowEvent) {
        when (event) {
            TranscriptFollowEvent.UserScrollBegin -> readerTookOwnership = true
            is TranscriptFollowEvent.ContentScrolled -> {
                if (event.isUserScrolling || event.movedAwayFromBottom) readerTookOwnership = true
            }
            is TranscriptFollowEvent.UserScrollEnd,
            TranscriptFollowEvent.Reset,
            -> Unit
        }
    }

    fun readerDidInteract() {
        readerTookOwnership = true
    }

    fun consumeCompletion(
        streamID: String,
        enabled: Boolean,
        sceneIsActive: Boolean = true,
    ): Boolean {
        if (!sceneIsActive || this.streamID != streamID || consumed) return false
        consumed = true
        return enabled && !readerTookOwnership
    }

    companion object {
        /**
         * Use the final visible row of the current turn, never an older reply or an interim
         * bubble. Render identity remains stable through hydration.
         */
        fun finalResponseRenderID(
            transcriptMessages: List<TranscriptMessage>,
            terminalReplyRenderIDs: Set<String>,
        ): String? {
            val lastUserIndex = transcriptMessages.lastOrNull { transcriptMessage ->
                val message = transcriptMessage.message
                message.role == "user" && !TranscriptTurnClassifier.isSteerMessage(message)
            }?.loadedIndex ?: -1
            return transcriptMessages.lastOrNull { transcriptMessage ->
                transcriptMessage.loadedIndex > lastUserIndex &&
                    transcriptMessage.message.role == "assistant" &&
                    terminalReplyRenderIDs.contains(transcriptMessage.renderID)
            }?.renderID
        }

        /** Lazy-list item index of a rendered transcript row, after any leading items. */
        fun transcriptItemIndex(
            renderedMessageIndices: List<Int>,
            targetMessageIndex: Int,
            leadingItemCount: Int = 0,
        ): Int? {
            val position = renderedMessageIndices.indexOf(targetMessageIndex)
            return if (position < 0) null else leadingItemCount + position
        }
    }
}
