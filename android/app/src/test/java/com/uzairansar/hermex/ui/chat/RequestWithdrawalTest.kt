package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RequestWithdrawalTest {
    @Test
    fun methodsChooseTheFamily() {
        assertEquals(RequestWithdrawal.Family.Approval, RequestWithdrawal.Family.fromMethod("approval"))
        assertEquals(RequestWithdrawal.Family.Question, RequestWithdrawal.Family.fromMethod("clarify"))
        assertEquals(RequestWithdrawal.Family.Other, RequestWithdrawal.Family.fromMethod("sudo"))
        assertEquals(RequestWithdrawal.Family.Other, RequestWithdrawal.Family.fromMethod("secret"))
        assertEquals(RequestWithdrawal.Family.Other, RequestWithdrawal.Family.fromMethod("something.new"))
    }

    @Test
    fun desktopTasksWithdrawSilently() {
        listOf("tour", "terminal.read", "window.read", "preview.read", "preview.act").forEach { method ->
            assertNull(method, RequestWithdrawal.from(method, "timeout"))
        }
    }

    @Test
    fun reasonsAreReadTrimmed() {
        assertEquals(RequestWithdrawal.Reason.Timeout, RequestWithdrawal.Reason.fromWire(" timeout "))
        assertEquals(RequestWithdrawal.Reason.Stopped, RequestWithdrawal.Reason.fromWire("interrupted"))
        assertEquals(RequestWithdrawal.Reason.Stopped, RequestWithdrawal.Reason.fromWire("session_closed"))
        assertEquals(RequestWithdrawal.Reason.Shutdown, RequestWithdrawal.Reason.fromWire("shutdown"))
        assertEquals(RequestWithdrawal.Reason.Other, RequestWithdrawal.Reason.fromWire("approval_expired"))
    }

    @Test
    fun aMissingOrResolvedReasonLeavesNoNote() {
        assertNull(RequestWithdrawal.Reason.fromWire(null))
        assertNull(RequestWithdrawal.Reason.fromWire("   "))
        assertNull(RequestWithdrawal.Reason.fromWire("resolved"))
        assertNull(RequestWithdrawal.from("approval", null))
        assertNull(RequestWithdrawal.from("approval", "resolved"))
    }

    @Test
    fun everyFamilyAndReasonHasItsOwnSentence() {
        val messages = mutableSetOf<String>()
        RequestWithdrawal.Family.entries.forEach { family ->
            RequestWithdrawal.Reason.entries.forEach { reason ->
                val note = RequestWithdrawal(family, reason)
                messages += note.message
                assertEquals(reason == RequestWithdrawal.Reason.Timeout, note.symbol == "\u25f7")
            }
        }

        assertEquals(12, messages.size)
        assertEquals(
            "Approval timed out, so it didn't run.",
            RequestWithdrawal(RequestWithdrawal.Family.Approval, RequestWithdrawal.Reason.Timeout).message,
        )
        assertEquals(
            "Question timed out. The bot carried on without an answer.",
            RequestWithdrawal(RequestWithdrawal.Family.Question, RequestWithdrawal.Reason.Timeout).message,
        )
        assertEquals(
            "Request withdrawn because the work stopped.",
            RequestWithdrawal(RequestWithdrawal.Family.Other, RequestWithdrawal.Reason.Stopped).message,
        )
    }

    @Test
    fun fromBuildsTheNoteTheHostsFrameNames() {
        val note = requireNotNull(RequestWithdrawal.from("approval", "shutdown"))

        assertEquals(RequestWithdrawal.Family.Approval, note.family)
        assertEquals(RequestWithdrawal.Reason.Shutdown, note.reason)
        assertEquals("Approval withdrawn because Hermes shut down.", note.message)
    }
}
