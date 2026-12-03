package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Retry's cut on a Hermes turn (#261), pinned to iOS `HermesChatActivity.retryTarget`
 * (`:191-196`) and `rewindHermesTranscript`'s `removeCutRows` (`ChatViewModel.swift:6474-6490`).
 */
class TurnRetryRewindTest {
    private fun message(id: String?, role: String, text: String) =
        ChatMessage(id = id, role = role, content = text)

    @Test
    fun theFailedPromptsRowIsTheNewestSavedUserRow() {
        val messages = listOf(
            message("41", "user", "first"),
            message("42", "assistant", "answer"),
            message("43", "user", "retry me"),
            message("44", "assistant", "failed"),
        )

        assertEquals(43, TurnRetryRewind.failedPromptRowId(messages))
    }

    @Test
    fun anUnsavedNewestPromptLeavesNoRowToCut() {
        val messages = listOf(
            message("43", "user", "retry me"),
            message("44", "assistant", "failed"),
            message("local-1", "user", "optimistic"),
        )

        assertEquals(null, TurnRetryRewind.failedPromptRowId(messages))
    }

    @Test
    fun aRowTheHostNeverSavedHasNoCut() {
        assertEquals(
            null,
            TurnRetryRewind.failedPromptRowId(listOf(message("local-1", "user", "optimistic"))),
        )
        assertNull(TurnRetryRewind.rowId(message("0", "user", "huh")))
        assertNull(TurnRetryRewind.rowId(message("not-a-number", "user", "huh")))
    }

    @Test
    fun theCutKeepsEveryRowAboveThePromptAndPutsThePromptWhereItBegan() {
        val prompt = message("local-2", "user", "retry me")
        val messages = listOf(
            message("41", "user", "first"),
            message("42", "assistant", "answer"),
            message("43", "user", "retry me"),
            message("44", "assistant", "failed"),
        )

        val cut = TurnRetryRewind.cut(messages, rowId = 43, prompt = prompt)

        assertEquals(listOf("first", "answer", "retry me"), cut?.map { it.displayText })
        assertEquals("local-2", cut?.last()?.id)
    }

    @Test
    fun aCutAtARowTheChatDoesNotShowChangesNothing() {
        assertNull(TurnRetryRewind.cut(listOf(message("41", "user", "first")), rowId = 99, prompt = message(null, "user", "x")))
    }

    @Test
    fun theRefusalCopyNamesTheReason() {
        assertEquals(
            "This message can’t be changed any more.",
            TurnRetryRewind.failureMessage(code = 4018, reason = null, detail = null),
        )
        assertEquals(
            "This chat changed on the server. Reopen it and try again.",
            TurnRetryRewind.failureMessage(code = null, reason = "revision_conflict", detail = null),
        )
        assertEquals(
            "host said no",
            TurnRetryRewind.failureMessage(code = null, reason = null, detail = " host said no "),
        )
        assertEquals(
            "Reconnect to the server to retry messages.",
            TurnRetryRewind.failureMessage(code = null, reason = null, detail = null),
        )
    }
}
