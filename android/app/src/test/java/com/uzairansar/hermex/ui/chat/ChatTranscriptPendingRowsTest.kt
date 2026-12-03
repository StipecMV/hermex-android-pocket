package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The triggers of the waiting-send and lost-turn rows (iOS #1407 / #1602). */
class ChatTranscriptPendingRowsTest {
    private fun message(role: String, content: String): ChatMessage =
        ChatMessage(id = "$role-$content", role = role, content = content)

    @Test
    fun `a plain text send waits while the chat shows its offline cache`() {
        assertTrue(
            ChatWaitingSendPolicy.offersWaitingSend(
                isViewingCachedData = true,
                isStreaming = false,
                hasAttachments = false,
                hasWaitingSend = false,
            ),
        )
        assertTrue(
            ChatWaitingSendPolicy.holdsForConnection(
                isViewingCachedData = true,
                isStreaming = false,
                hasAttachments = false,
                hasWaitingSend = false,
                draft = "hello",
                isSlashCommand = false,
            ),
        )
    }

    @Test
    fun `a live chat, a running turn, staged files, or an existing waiting send hold no new waiting send`() {
        assertFalse(
            ChatWaitingSendPolicy.offersWaitingSend(
                isViewingCachedData = false,
                isStreaming = false,
                hasAttachments = false,
                hasWaitingSend = false,
            ),
        )
        assertFalse(
            ChatWaitingSendPolicy.offersWaitingSend(
                isViewingCachedData = true,
                isStreaming = true,
                hasAttachments = false,
                hasWaitingSend = false,
            ),
        )
        assertFalse(
            ChatWaitingSendPolicy.offersWaitingSend(
                isViewingCachedData = true,
                isStreaming = false,
                hasAttachments = true,
                hasWaitingSend = false,
            ),
        )
        assertFalse(
            ChatWaitingSendPolicy.offersWaitingSend(
                isViewingCachedData = true,
                isStreaming = false,
                hasAttachments = false,
                hasWaitingSend = true,
            ),
        )
    }

    @Test
    fun `a slash command or a blank draft is never held for the connection`() {
        assertFalse(
            ChatWaitingSendPolicy.holdsForConnection(
                isViewingCachedData = true,
                isStreaming = false,
                hasAttachments = false,
                hasWaitingSend = false,
                draft = "/compact",
                isSlashCommand = true,
            ),
        )
        assertFalse(
            ChatWaitingSendPolicy.holdsForConnection(
                isViewingCachedData = true,
                isStreaming = false,
                hasAttachments = false,
                hasWaitingSend = false,
                draft = "   ",
                isSlashCommand = false,
            ),
        )
    }

    @Test
    fun `a waiting send goes out only once the chat is live and idle`() {
        assertTrue(
            ChatWaitingSendPolicy.delivers(
                isViewingCachedData = false,
                isStreaming = false,
                hasWaitingSend = true,
            ),
        )
        assertFalse(
            ChatWaitingSendPolicy.delivers(
                isViewingCachedData = true,
                isStreaming = false,
                hasWaitingSend = true,
            ),
        )
        assertFalse(
            ChatWaitingSendPolicy.delivers(
                isViewingCachedData = false,
                isStreaming = true,
                hasWaitingSend = true,
            ),
        )
        assertFalse(
            ChatWaitingSendPolicy.delivers(
                isViewingCachedData = false,
                isStreaming = false,
                hasWaitingSend = false,
            ),
        )
    }

    @Test
    fun `a transcript ending on the lost prompt needs no bubble above it`() {
        assertTrue(
            transcriptEndsOnPrompt(
                listOf(message("user", "Hello"), message("user", "still there?")),
                "still there?",
            ),
        )
        assertFalse(
            transcriptEndsOnPrompt(
                listOf(message("user", "still there?"), message("assistant", "Lost during restart")),
                "still there?",
            ),
        )
    }

    @Test
    fun `a returned send goes ahead of anything typed since`() {
        assertEquals("hello", composerDraftAfterReturnedSend("", "hello"))
        assertEquals("hello", composerDraftAfterReturnedSend("hello", "hello"))
        assertEquals("hello\n\nnew", composerDraftAfterReturnedSend("new", "hello"))
    }
}
