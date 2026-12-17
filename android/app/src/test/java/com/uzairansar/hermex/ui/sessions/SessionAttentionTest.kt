package com.uzairansar.hermex.ui.sessions

import com.uzairansar.hermex.core.model.SessionSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * iOS 2.2.0 attention rules (`SessionRowView.swift:459`, `SessionListViewModel.swift:803`,
 * `SessionListComponents.swift:1234`): the row's badge precedence, the probe merge that never
 * forgets a pending approval on a failed read, and the "Needs you" split above the list.
 */
class SessionAttentionTest {

    @Test
    fun `approval outranks input which outranks working`() {
        assertEquals(
            SessionRowAttentionState.Approval,
            resolveAttentionState(isStreaming = true, hasPendingApproval = true, hasPendingClarification = true),
        )
        assertEquals(
            SessionRowAttentionState.Input,
            resolveAttentionState(isStreaming = true, hasPendingApproval = false, hasPendingClarification = true),
        )
        assertEquals(
            SessionRowAttentionState.Working,
            resolveAttentionState(isStreaming = true, hasPendingApproval = false, hasPendingClarification = false),
        )
        assertNull(resolveAttentionState(isStreaming = false, hasPendingApproval = false, hasPendingClarification = false))
    }

    @Test
    fun `merge asks only streaming rows and drops one that stopped streaming`() {
        val streaming = SessionSummary(sessionId = "a", isStreaming = true)
        val merged = mergeAttentionStates(
            streaming = listOf(streaming),
            previous = mapOf("a" to SessionRowAttentionState.Working, "b" to SessionRowAttentionState.Approval),
            probes = listOf(AttentionProbeResult("a", hasPendingApproval = false, hasPendingClarification = false)),
        )

        assertEquals(mapOf("a" to SessionRowAttentionState.Working), merged)
    }

    @Test
    fun `a failed probe keeps the last known pending state`() {
        val streaming = SessionSummary(sessionId = "a", isStreaming = true)
        val merged = mergeAttentionStates(
            streaming = listOf(streaming),
            previous = mapOf("a" to SessionRowAttentionState.Approval),
            probes = listOf(AttentionProbeResult("a", hasPendingApproval = null, hasPendingClarification = null)),
        )

        assertEquals(SessionRowAttentionState.Approval, merged["a"])
    }

    @Test
    fun `a successful probe clears a stale approval`() {
        val streaming = SessionSummary(sessionId = "a", isStreaming = true)
        val merged = mergeAttentionStates(
            streaming = listOf(streaming),
            previous = mapOf("a" to SessionRowAttentionState.Approval),
            probes = listOf(AttentionProbeResult("a", hasPendingApproval = false, hasPendingClarification = false)),
        )

        assertEquals(SessionRowAttentionState.Working, merged["a"])
    }

    @Test
    fun `the needs you section lifts approval and input rows above the ordinary list`() {
        val sessions = listOf(
            SessionSummary(sessionId = "approval", title = "Approval", lastMessageAt = 40.0),
            SessionSummary(sessionId = "input", title = "Input", lastMessageAt = 30.0),
            SessionSummary(sessionId = "working", title = "Working", lastMessageAt = 20.0),
            SessionSummary(sessionId = "idle", title = "Idle", lastMessageAt = 10.0),
        )
        val state = SessionListUiState(
            sessions = sessions,
            attentionStates = mapOf(
                "approval" to SessionRowAttentionState.Approval,
                "input" to SessionRowAttentionState.Input,
                "working" to SessionRowAttentionState.Working,
            ),
        )

        val groups = state.scheduledSessionGroups
        assertEquals(listOf("approval", "input"), groups.needsYou.map { it.sessionId })
        assertEquals(listOf("working", "idle"), groups.ordinary.map { it.sessionId })
        assertTrue(state.isWaitingOnUser(sessions[0]))
        assertFalse(state.isWaitingOnUser(sessions[2]))
    }

    @Test
    fun `a search or a cached list does not lift rows`() {
        val sessions = listOf(
            SessionSummary(sessionId = "approval", title = "Approval"),
            SessionSummary(sessionId = "idle", title = "Idle"),
        )
        val state = SessionListUiState(
            sessions = sessions,
            attentionStates = mapOf("approval" to SessionRowAttentionState.Approval),
        )

        assertTrue(state.copy(searchQuery = "approval").scheduledSessionGroups.needsYou.isEmpty())
        assertTrue(state.copy(isViewingCachedData = true).scheduledSessionGroups.needsYou.isEmpty())
    }

    @Test
    fun `an archived row is not lifted`() {
        val state = SessionListUiState(
            sessions = listOf(SessionSummary(sessionId = "a", archived = true)),
            attentionStates = mapOf("a" to SessionRowAttentionState.Approval),
        )

        assertTrue(state.scheduledSessionGroups.needsYou.isEmpty())
    }

    /** iOS `sessionNeedingYou(excluding:)` (#1874): another chat waiting for the user. */
    @Test
    fun `the cross chat banner names another chat that needs the user`() {
        val sessions = listOf(
            SessionSummary(sessionId = "open", title = "Open chat"),
            SessionSummary(sessionId = "other", title = "Other chat"),
            SessionSummary(sessionId = "working", title = "Working chat"),
        )
        val states = mapOf(
            "open" to SessionRowAttentionState.Approval,
            "other" to SessionRowAttentionState.Input,
            "working" to SessionRowAttentionState.Working,
        )

        assertEquals("other", needsYouSession(sessions, states, setOf("open"))?.sessionId)
        // The open chat itself never triggers its own banner.
        assertNull(needsYouSession(sessions, mapOf("open" to SessionRowAttentionState.Approval), setOf("open")))
        // A chat only working does not need the user.
        assertNull(needsYouSession(sessions, mapOf("working" to SessionRowAttentionState.Working), setOf("open")))
        assertEquals("open", needsYouSession(sessions, states, setOf("other"))?.sessionId)
    }
}
