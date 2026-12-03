package com.uzairansar.hermex.ui.sessions

import com.uzairansar.hermex.core.model.SessionSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The archive toast's Undo window, as iOS #865 draws it (`showArchiveUndoToast`,
 * `SessionListView.swift:1341`, and `ActionToastState`'s four-second clock): a confirmed
 * archive offers Undo for four seconds, a newer archive replaces it, and only Undo restores
 * the session — the clock running out commits the archive the server already has.
 */
class SessionArchiveUndoWindowTest {
    private fun session(id: String) = SessionSummary(sessionId = id)

    private fun window(clock: () -> Long) = SessionArchiveUndoWindow(nowMillis = clock)

    @Test
    fun aConfirmedArchiveOffersUndoForFourSeconds() {
        val clock = longArrayOf(1_000L)
        val undo = window({ clock[0] }).open(session("s1"))

        assertEquals(1_000L + 4_000L, undo.expiresAtMillis)
        assertEquals(SessionArchiveUndoLifetimeMillis, 4_000L)
        assertEquals("s1", undo.session.sessionId)
    }

    @Test
    fun theWindowOnScreenIsTheOneItsClockCloses() {
        val held = window({ 0L })
        val shown = held.open(session("s1"))

        assertSame(shown, held.current)
        assertTrue(held.expire(shown))
        assertNull(held.current)
    }

    @Test
    fun anEarlierArchivesClockLeavesANewerToastUp() {
        var now = 0L
        val held = window({ now })

        val first = held.open(session("s1"))
        now = 3_000L
        val second = held.open(session("s2"))

        assertFalse(held.expire(first))
        assertSame(second, held.current)
    }

    @Test
    fun expiryCommitsTheArchiveAndRestoresNothing() {
        val held = window({ 0L })
        val undo = held.open(session("s1"))

        assertTrue(held.expire(undo))
        // The toast is gone, so its action can no longer send a restore.
        assertNull(held.undo(undo))
    }

    @Test
    fun undoRestoresTheSessionOnScreenAndClosesTheToast() {
        val held = window({ 0L })
        val undo = held.open(session("s1"))

        assertEquals("s1", held.undo(undo)?.sessionId)
        assertNull(held.current)
    }

    @Test
    fun aTapOnAReplacedToastRestoresNothing() {
        var now = 0L
        val held = window({ now })

        val first = held.open(session("s1"))
        now = 1_000L
        val second = held.open(session("s2"))

        assertNull(held.undo(first))
        assertSame(second, held.current)
    }
}
