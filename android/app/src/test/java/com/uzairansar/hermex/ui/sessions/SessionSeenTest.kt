package com.uzairansar.hermex.ui.sessions

import com.uzairansar.hermex.core.model.SessionSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The unread rules from iOS `SessionListViewModel.isUnread` / `canToggleUnread` /
 * `toggleUnread` / `markSeen` / `reconcileUnread` (`SessionListViewModel.swift:705,720,
 * 748,758,767`). Pure, so the mark transitions are checked without a host.
 */
class SessionSeenTest {
    private fun session(
        id: String? = "s1",
        lastMessageAt: Double? = 1_700_000_000.0,
        streaming: Boolean = false,
    ) = SessionSummary(
        sessionId = id,
        lastMessageAt = lastMessageAt,
        isStreaming = streaming.takeIf { it },
    )

    @Test
    fun aRowThisDeviceNeverShowedIsRead() {
        assertFalse(SessionSeen.isUnread(session(), emptyMap()))
    }

    @Test
    fun aRowMovedPastItsMarkIsUnreadAndAnEqualTimestampIsRead() {
        val marks = mapOf("s1" to 1_699_999_000.0)
        assertTrue(SessionSeen.isUnread(session(), marks))
        assertFalse(SessionSeen.isUnread(session(), mapOf("s1" to 1_700_000_000.0)))
    }

    @Test
    fun aStreamingRowNeverReadsUnreadAndCannotBeToggled() {
        val streaming = session(streaming = true)
        assertFalse(SessionSeen.isUnread(streaming, mapOf("s1" to 0.0)))
        assertFalse(SessionSeen.canToggle(streaming))
        assertEquals(emptyMap<String, Double>(), SessionSeen.toggle(streaming, emptyMap()))
    }

    @Test
    fun rowsWithoutAServerTimestampOrIdCarryNoMark() {
        assertFalse(SessionSeen.canToggle(session(lastMessageAt = null)))
        assertFalse(SessionSeen.canToggle(session(id = " ")))
        assertEquals(emptyMap<String, Double>(), SessionSeen.toggle(session(lastMessageAt = null), emptyMap()))
    }

    @Test
    fun togglingAReadRowMarksItUnreadAtTheSameVersionAndTogglingBackReadsIt() {
        val row = session()
        val unread = SessionSeen.toggle(row, emptyMap())
        assertEquals(Math.nextDown(1_700_000_000.0), unread.getValue("s1"), 0.0)
        assertTrue(SessionSeen.isUnread(row, unread))

        val read = SessionSeen.toggle(row, unread)
        assertEquals(1_700_000_000.0, read.getValue("s1"), 0.0)
        assertFalse(SessionSeen.isUnread(row, read))
    }

    @Test
    fun viewingAChatStampsItsTimestampAndNeverMovesABiggerMarkBackwards() {
        val row = session()
        assertEquals(1_700_000_000.0, SessionSeen.markSeen(row, emptyMap()).getValue("s1"), 0.0)

        val alreadyAhead = mapOf("s1" to 1_800_000_000.0)
        assertEquals(alreadyAhead, SessionSeen.markSeen(row, alreadyAhead))
    }

    @Test
    fun reconcileSeedsUnseenRowsAndDropsRowsTheServerNoLongerLists() {
        val visible = listOf(session("s1"), session("s2", lastMessageAt = 1_600_000_000.0))
        val reconciled = SessionSeen.reconcile(
            visible = visible,
            all = visible,
            watermarks = mapOf("gone" to 5.0),
            returnedFromIds = emptySet(),
            viewingSessionId = null,
        )

        assertEquals(setOf("s1", "s2"), reconciled.keys)
        assertEquals(1_700_000_000.0, reconciled.getValue("s1"), 0.0)
        assertEquals(1_600_000_000.0, reconciled.getValue("s2"), 0.0)
    }

    @Test
    fun aRowTheUserLeftOrIsLookingAtIsLiftedToItsFreshestTimestamp() {
        val row = session(lastMessageAt = 1_700_000_500.0)
        val current = mapOf("s1" to 1_700_000_000.0)

        val returned = SessionSeen.reconcile(
            visible = listOf(row),
            all = listOf(row),
            watermarks = current,
            returnedFromIds = setOf("s1"),
            viewingSessionId = null,
        )
        assertEquals(1_700_000_500.0, returned.getValue("s1"), 0.0)

        val viewing = SessionSeen.reconcile(
            visible = listOf(row),
            all = listOf(row),
            watermarks = current,
            returnedFromIds = emptySet(),
            viewingSessionId = "s1",
        )
        assertEquals(1_700_000_500.0, viewing.getValue("s1"), 0.0)
    }

    @Test
    fun anArchivedRowKeepsItsMarkWithoutBeingSeeded() {
        val visible = listOf(session("s1"))
        val archived = session("s2").copy(archived = true)
        val reconciled = SessionSeen.reconcile(
            visible = visible,
            all = visible + archived,
            watermarks = mapOf("s2" to 1_600_000_000.0),
            returnedFromIds = emptySet(),
            viewingSessionId = null,
        )

        assertEquals(mapOf("s1" to 1_700_000_000.0, "s2" to 1_600_000_000.0), reconciled)
    }
}
