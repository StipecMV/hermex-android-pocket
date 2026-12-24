package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ChatMessage
import com.uzairansar.hermex.core.model.PendingClarification
import com.uzairansar.hermex.data.transport.HostCallReply
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #612: a failed Fast switch shows the host's own refusal message when it gave one, and an
 * action error on an empty chat never becomes the full-page "Could Not Load Messages" screen.
 */
class FastModeSwitchPolicyTest {

    @Test
    fun aRefusedFastSwitchShowsTheHostsOwnMessage() {
        val reply = HostCallReply.Refused(code = 4002, message = "fast mode is not available for this model")
        assertEquals(
            "fast mode is not available for this model",
            FastModeSwitchPolicy.failureMessage(reply, enabled = true),
        )
    }

    @Test
    fun aRefusalFallsBackToItsReasonThenTheGenericLine() {
        assertEquals(
            "not available",
            FastModeSwitchPolicy.failureMessage(HostCallReply.Refused(code = 4002, reason = "not available"), enabled = true),
        )
        assertEquals(
            FastModeSwitchPolicy.FALLBACK_MESSAGE,
            FastModeSwitchPolicy.failureMessage(HostCallReply.Refused(code = 4002), enabled = true),
        )
        assertEquals(
            FastModeSwitchPolicy.FALLBACK_MESSAGE,
            FastModeSwitchPolicy.failureMessage(HostCallReply.Uncertain, enabled = true),
        )
    }

    @Test
    fun anAcceptedFastSwitchNamesNoFailure() {
        assertNull(
            FastModeSwitchPolicy.failureMessage(
                HostCallReply.Replied(buildJsonObject { put("key", "fast"); put("value", "fast") }),
                enabled = true,
            ),
        )
        assertNull(
            FastModeSwitchPolicy.failureMessage(
                HostCallReply.Replied(buildJsonObject { put("key", "fast"); put("value", "normal") }),
                enabled = false,
            ),
        )
    }

    @Test
    fun aMismatchedFastReplyIsAGenericFailure() {
        assertEquals(
            FastModeSwitchPolicy.FALLBACK_MESSAGE,
            FastModeSwitchPolicy.failureMessage(
                HostCallReply.Replied(buildJsonObject { put("key", "fast"); put("value", "normal") }),
                enabled = true,
            ),
        )
    }

    @Test
    fun anActionErrorOnAnEmptyChatNeverDrawsTheLoadErrorScreen() {
        val actionError = ChatUiState(
            messages = emptyList(),
            isLoading = false,
            error = "fast mode is not available for this model",
        )
        assertFalse("a refused Fast switch is a banner, not 'Could Not Load Messages'", ChatTranscriptErrorPolicy.shows(actionError))

        val loadFailure = actionError.copy(transcriptLoadFailed = true)
        assertTrue("a failed transcript load still draws the error screen", ChatTranscriptErrorPolicy.shows(loadFailure))

        assertFalse(
            "a chat with rows keeps the error as a banner",
            ChatTranscriptErrorPolicy.shows(loadFailure.copy(messages = listOf(ChatMessage(id = "m1", role = "user", content = "hi")))),
        )
        assertFalse(
            "a refresh failure never replaces the error screen mid-load",
            ChatTranscriptErrorPolicy.shows(loadFailure.copy(isLoading = true)),
        )
        assertFalse(
            "a clarification card owns the empty transcript",
            ChatTranscriptErrorPolicy.shows(loadFailure.copy(pendingClarification = PendingClarification())),
        )
    }
}
