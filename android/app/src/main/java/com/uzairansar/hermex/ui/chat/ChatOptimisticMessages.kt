package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ChatMessage

/**
 * Whether a session reload may keep the optimistic turn it has in memory but has not cached
 * yet (iOS `ChatStreamCoordinator.shouldPreserveLocalOptimisticMessages`, `4fa0b31b` / #315).
 *
 * A reload that belongs to the *same* stream run as the one the transcript was built from only
 * carries server rows the run has already persisted. An optimistic user row the server has not
 * written yet is not missing state — it is the newest state — so the reload must not drop it.
 *
 * Stream identity, not the run generation, is the fence. A same-stream attach (foreground
 * reconnect or replay) restarts the transport without replacing the server run, which bumps a
 * generation on iOS; treating that restart as a new authority would drop the uncached row for
 * no reason. A successor stream, or a run that ended during the load, is a different authority
 * and must reload the transcript as the server reports it.
 */
internal object ChatOptimisticMessagePolicy {
    fun shouldPreserveLocalOptimisticMessages(
        activeStreamIdBeforeLoad: String?,
        activeStreamIdNow: String?,
        loadedActiveStreamId: String?,
    ): Boolean {
        val captured = activeStreamIdBeforeLoad?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        if (activeStreamIdNow?.trim() != captured) return false
        return loadedActiveStreamId?.trim() == captured
    }
}

/**
 * Merge of a reloaded transcript with the optimistic user rows held in memory
 * (iOS `ChatViewModel.mergingLoadedMessages`, `4fa0b31b`).
 *
 * A local row survives only while the reloaded transcript has no equivalent row. Equivalence is
 * the server copy of the very same turn: same role, same normalized text, the local attachments
 * covered by the loaded ones, and a timestamp that is not older than the local row. A row the
 * transcript already showed *before* the optimistic turn was sent cannot be that copy — matching
 * text in a repeated prompt must not swallow the newer row (`knownMessageIdsBeforeLoad`); iOS
 * added exactly that fence in the same commit.
 */
internal object ChatOptimisticMessageMerge {
    /** Local-only row identity for a user turn that has not been confirmed by the server yet. */
    const val OptimisticIdPrefix = "optimistic-"

    /** iOS compares `loadedTimestamp >= localTimestamp - 300` (seconds). */
    private const val TimestampToleranceSeconds = 300.0

    private const val AttachedFilesMarker = "[Attached files:"

    fun isLocalOptimisticUserMessage(message: ChatMessage): Boolean =
        message.role == "user" && message.id.orEmpty().startsWith(OptimisticIdPrefix)

    fun mergingLoadedMessages(
        loadedMessages: List<ChatMessage>,
        candidates: List<ChatMessage>,
        knownMessageIdsBeforeLoad: Set<String>? = null,
    ): List<ChatMessage> {
        val localUserMessages = candidates.filter { candidate ->
            isLocalOptimisticUserMessage(candidate) &&
                !loadedMessagesContainEquivalentUserMessage(
                    loadedMessages = loadedMessages,
                    localMessage = candidate,
                    knownMessageIdsBeforeLoad = knownMessageIdsBeforeLoad,
                )
        }
        if (localUserMessages.isEmpty()) return loadedMessages

        return localUserMessages.fold(loadedMessages) { partialMessages, localMessage ->
            insertLocalOptimisticMessage(localMessage, partialMessages)
        }
    }

    private fun loadedMessagesContainEquivalentUserMessage(
        loadedMessages: List<ChatMessage>,
        localMessage: ChatMessage,
        knownMessageIdsBeforeLoad: Set<String>?,
    ): Boolean {
        val localContent = normalizedUserMessageContent(localMessage)
        val localAttachmentKeys = attachmentKeys(localMessage)
        val localMessageId = localMessage.messageId

        return loadedMessages.any { loadedMessage ->
            if (loadedMessage.role != "user") return@any false
            if (localMessageId != null && loadedMessage.messageId == localMessageId) return@any true

            if (normalizedUserMessageContent(loadedMessage) != localContent) return@any false

            if (localAttachmentKeys.isNotEmpty()) {
                val loadedAttachmentKeys = attachmentKeys(loadedMessage)
                if (loadedAttachmentKeys.isEmpty() || !loadedAttachmentKeys.containsAll(localAttachmentKeys)) {
                    return@any false
                }
            }

            val loadedMessageId = loadedMessage.messageId
            if (loadedMessageId != null && knownMessageIdsBeforeLoad != null && loadedMessageId in knownMessageIdsBeforeLoad) {
                // This row already preceded the optimistic turn. Matching text cannot make it the
                // server-confirmed copy of a repeated prompt.
                return@any false
            }

            val localTimestamp = localMessage.timestamp
            val loadedTimestamp = loadedMessage.timestamp
            if (localTimestamp == null || loadedTimestamp == null) return@any true

            loadedTimestamp >= localTimestamp - TimestampToleranceSeconds
        }
    }

    /**
     * Puts the local row where a timestamp-ordered transcript would hold it: after the loaded
     * user turns it follows and before the first row that is newer. A transcript with no user row
     * at all keeps the local row above its first assistant row.
     */
    private fun insertLocalOptimisticMessage(
        localMessage: ChatMessage,
        messages: List<ChatMessage>,
    ): List<ChatMessage> {
        if (messages.none { it.role == "user" }) {
            val firstAssistantIndex = messages.indexOfFirst { it.role == "assistant" }
            if (firstAssistantIndex >= 0) {
                return messages.toMutableList().apply { add(firstAssistantIndex, localMessage) }
            }
        }

        val localTimestamp = localMessage.timestamp
        if (localTimestamp == null) return messages + localMessage

        val insertionIndex = messages.indexOfFirst { loadedMessage ->
            val loadedTimestamp = loadedMessage.timestamp ?: return@indexOfFirst false
            loadedTimestamp > localTimestamp
        }
        if (insertionIndex < 0) return messages + localMessage
        return messages.toMutableList().apply { add(insertionIndex, localMessage) }
    }

    /** The text without the attachment marker: the marker is display, not message content. */
    private fun normalizedUserMessageContent(message: ChatMessage): String {
        val content = message.displayText
        val markerIndex = content.lastIndexOf(AttachedFilesMarker)
        val withoutMarker = if (markerIndex >= 0) content.substring(0, markerIndex) else content
        return withoutMarker.trim()
    }

    /**
     * Matches on the lowercased basename, like iOS `MessageAttachment.identityKey`: the server
     * returns attachment paths inconsistently on reload, so the basename is the only stable key.
     */
    private fun attachmentKeys(message: ChatMessage): Set<String> = message.attachments
        .orEmpty()
        .mapNotNull { attachment ->
            val raw = listOfNotNull(
                attachment.name?.trim()?.takeIf { it.isNotEmpty() },
                attachment.path?.trim()?.takeIf { it.isNotEmpty() },
            ).firstOrNull() ?: return@mapNotNull null
            raw.replace('\\', '/').trimEnd('/').substringAfterLast('/').lowercase().takeIf { it.isNotEmpty() }
        }
        .toSet()
}
