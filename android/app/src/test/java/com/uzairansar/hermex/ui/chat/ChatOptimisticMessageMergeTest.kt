package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ChatMessage
import com.uzairansar.hermex.core.model.MessageAttachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * iOS `ChatViewModelMergeDedupTests` and `ChatStreamCoordinatorTests` for `4fa0b31b` (#315):
 * the reload gate for uncached optimistic rows and the merge that decides whether a reloaded
 * transcript already contains the server copy of one.
 */
class ChatOptimisticMessageMergeTest {
    @Test
    fun aSameStreamReloadMayKeepTheUncachedOptimisticRow() {
        assertTrue(
            ChatOptimisticMessagePolicy.shouldPreserveLocalOptimisticMessages(
                activeStreamIdBeforeLoad = "stream-old",
                activeStreamIdNow = "stream-old",
                loadedActiveStreamId = "stream-old",
            ),
        )
    }

    @Test
    fun aReloadOfAnotherAuthorityDoesNotPreserveTheOptimisticRow() {
        // No stream before the load: an ordinary inactive reload is not the turn's own reload.
        assertFalse(
            ChatOptimisticMessagePolicy.shouldPreserveLocalOptimisticMessages(
                activeStreamIdBeforeLoad = null,
                activeStreamIdNow = "stream-old",
                loadedActiveStreamId = "stream-old",
            ),
        )
        // The session no longer reports the run.
        assertFalse(
            ChatOptimisticMessagePolicy.shouldPreserveLocalOptimisticMessages(
                activeStreamIdBeforeLoad = "stream-old",
                activeStreamIdNow = "stream-old",
                loadedActiveStreamId = null,
            ),
        )
        // A successor stream took over while the load was in flight.
        assertFalse(
            ChatOptimisticMessagePolicy.shouldPreserveLocalOptimisticMessages(
                activeStreamIdBeforeLoad = "stream-old",
                activeStreamIdNow = "stream-new",
                loadedActiveStreamId = "stream-old",
            ),
        )
        // A same-stream reload is trimmed before it is compared.
        assertTrue(
            ChatOptimisticMessagePolicy.shouldPreserveLocalOptimisticMessages(
                activeStreamIdBeforeLoad = " stream-old ",
                activeStreamIdNow = "stream-old",
                loadedActiveStreamId = "stream-old\n",
            ),
        )
    }

    @Test
    fun aNewServerRowWithTheSameTextNeedsANearbyTimestamp() {
        // iOS `testMatchingNewServerIDStillRequiresNearbyTimestamp`.
        val optimistic = ChatMessage(role = "user", content = "Repeat", id = "optimistic-1", timestamp = 2_000.0)
        val olderReloaded = ChatMessage(
            role = "user",
            content = "Repeat",
            id = "newly-loaded-old-user",
            messageId = "newly-loaded-old-user",
            timestamp = 1_000.0,
        )

        val merged = ChatOptimisticMessageMerge.mergingLoadedMessages(
            loadedMessages = listOf(olderReloaded),
            candidates = listOf(optimistic),
            knownMessageIdsBeforeLoad = emptySet(),
        )

        assertEquals(2, merged.count { it.role == "user" })
    }

    @Test
    fun aRowTheTranscriptAlreadyShowedCannotConfirmARepeatedPrompt() {
        val olderRow = ChatMessage(
            role = "user",
            content = "Repeat",
            id = "older-user",
            messageId = "older-user",
        )
        val optimistic = ChatMessage(role = "user", content = "Repeat", id = "optimistic-2")

        val merged = ChatOptimisticMessageMerge.mergingLoadedMessages(
            loadedMessages = listOf(olderRow),
            candidates = listOf(olderRow, optimistic),
            knownMessageIdsBeforeLoad = setOf("older-user"),
        )

        assertEquals(listOf("older-user", "optimistic-2"), merged.map { it.id })
    }

    @Test
    fun theServerCopyOfTheOptimisticTurnReplacesIt() {
        val optimistic = ChatMessage(role = "user", content = "Keep working", id = "optimistic-3")
        val serverCopy = ChatMessage(
            role = "user",
            content = "Keep working",
            id = "server-user",
            messageId = "server-user",
        )

        val merged = ChatOptimisticMessageMerge.mergingLoadedMessages(
            loadedMessages = listOf(serverCopy),
            candidates = listOf(optimistic),
            knownMessageIdsBeforeLoad = setOf("earlier-user"),
        )

        assertEquals(listOf("server-user"), merged.map { it.id })
    }

    @Test
    fun anAttachmentRowMatchesOnTheBasenameTheServerRewrites() {
        val optimistic = ChatMessage(
            role = "user",
            content = "Summarize it",
            id = "optimistic-4",
            attachments = listOf(MessageAttachment(name = "photo.png", path = "/tmp/workspace/photo.png")),
        )
        val serverCopy = ChatMessage(
            role = "user",
            content = "Summarize it\n\n[Attached files: /srv/uploads/photo.png]",
            id = "server-attachment-user",
            messageId = "server-attachment-user",
            attachments = listOf(MessageAttachment(name = "photo.png", path = "/srv/uploads/photo.png")),
        )

        val merged = ChatOptimisticMessageMerge.mergingLoadedMessages(
            loadedMessages = listOf(serverCopy),
            candidates = listOf(optimistic),
            knownMessageIdsBeforeLoad = emptySet(),
        )

        assertEquals(1, merged.count { it.role == "user" })
        assertEquals("server-attachment-user", merged.single().id)
    }

    @Test
    fun differentAttachmentFilenamesAreDistinctMessages() {
        // iOS `test...DifferentAttachmentFilenamesAreDistinctMessages`.
        val optimistic = ChatMessage(
            role = "user",
            content = "Listen",
            id = "optimistic-5",
            attachments = listOf(MessageAttachment(name = "alpha.m4a")),
        )
        val reloaded = ChatMessage(
            role = "user",
            content = "Listen",
            id = "server-row",
            messageId = "server-row",
            attachments = listOf(MessageAttachment(name = "beta.m4a")),
        )

        val merged = ChatOptimisticMessageMerge.mergingLoadedMessages(
            loadedMessages = listOf(reloaded),
            candidates = listOf(optimistic),
            knownMessageIdsBeforeLoad = emptySet(),
        )

        assertEquals(2, merged.count { it.role == "user" })
    }

    @Test
    fun theOptimisticRowLandsWhereItsTimestampBelongs() {
        val optimistic = ChatMessage(role = "user", content = "newest", id = "optimistic-6", timestamp = 3_000.0)
        val olderUser = ChatMessage(role = "user", content = "older", id = "user-1", timestamp = 1_000.0)
        val newerAssistant = ChatMessage(role = "assistant", content = "answer", id = "assistant-1", timestamp = 9_000.0)

        val merged = ChatOptimisticMessageMerge.mergingLoadedMessages(
            loadedMessages = listOf(olderUser, newerAssistant),
            candidates = listOf(optimistic),
            knownMessageIdsBeforeLoad = emptySet(),
        )

        assertEquals(listOf("user-1", "optimistic-6", "assistant-1"), merged.map { it.id })
    }

    @Test
    fun aTranscriptWithNoUserRowKeepsTheOptimisticRowAboveTheFirstAnswer() {
        val optimistic = ChatMessage(role = "user", content = "go", id = "optimistic-7")
        val assistant = ChatMessage(role = "assistant", content = "answer", id = "assistant-1")

        val merged = ChatOptimisticMessageMerge.mergingLoadedMessages(
            loadedMessages = listOf(assistant),
            candidates = listOf(optimistic),
            knownMessageIdsBeforeLoad = emptySet(),
        )

        assertEquals(listOf("optimistic-7", "assistant-1"), merged.map { it.id })
    }

    @Test
    fun aLocalAssistantRowIsNeverTreatedAsAnOptimisticUserTurn() {
        val localAssistant = ChatMessage(role = "assistant", content = "Local help", id = "local-1699999999")
        val loaded = ChatMessage(role = "assistant", content = "Server answer", id = "assistant-1")

        val merged = ChatOptimisticMessageMerge.mergingLoadedMessages(
            loadedMessages = listOf(loaded),
            candidates = listOf(localAssistant),
            knownMessageIdsBeforeLoad = emptySet(),
        )

        assertEquals(listOf("assistant-1"), merged.map { it.id })
    }

    @Test
    fun anOptimisticRowAlreadyConfirmedByItsOwnIdIsNotDuplicated() {
        val optimistic = ChatMessage(
            role = "user",
            content = "Keep working",
            id = "optimistic-8",
            messageId = "server-8",
        )
        val sameRow = ChatMessage(role = "user", content = "Keep working", id = "server-8", messageId = "server-8")

        val merged = ChatOptimisticMessageMerge.mergingLoadedMessages(
            loadedMessages = listOf(sameRow),
            candidates = listOf(optimistic),
            knownMessageIdsBeforeLoad = setOf("server-8"),
        )

        assertEquals(listOf("server-8"), merged.map { it.id })
    }
}
