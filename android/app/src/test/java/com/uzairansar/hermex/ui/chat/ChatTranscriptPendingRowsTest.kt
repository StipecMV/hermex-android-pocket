package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    fun `a transcript ending on its unanswered prompt shows no lost-turn bubble`() {
        val lost = ChatLostTurnPolicy.lostTurn(
            messages = listOf(message("assistant", "hi"), message("user", "still there?")),
            isViewingCachedData = false,
            isStreaming = false,
        )
        assertEquals(LostTurn(prompt = null), lost)
    }

    @Test
    fun `a transcript that moved past the prompt carries it into the lost-turn row`() {
        val lost = ChatLostTurnPolicy.lostTurn(
            messages = listOf(
                message("user", "still there?"),
                message("assistant", ""),
            ),
            isViewingCachedData = false,
            isStreaming = false,
        )
        assertEquals(LostTurn(prompt = "still there?"), lost)
    }

    @Test
    fun `an answered prompt, a running turn, the offline cache and an empty chat lose no turn`() {
        assertNull(
            ChatLostTurnPolicy.lostTurn(
                messages = listOf(message("user", "hello"), message("assistant", "hi")),
                isViewingCachedData = false,
                isStreaming = false,
            ),
        )
        assertNull(
            ChatLostTurnPolicy.lostTurn(
                messages = listOf(message("user", "hello")),
                isViewingCachedData = false,
                isStreaming = true,
            ),
        )
        assertNull(
            ChatLostTurnPolicy.lostTurn(
                messages = listOf(message("user", "hello")),
                isViewingCachedData = true,
                isStreaming = false,
            ),
        )
        assertNull(
            ChatLostTurnPolicy.lostTurn(
                messages = emptyList(),
                isViewingCachedData = false,
                isStreaming = false,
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
