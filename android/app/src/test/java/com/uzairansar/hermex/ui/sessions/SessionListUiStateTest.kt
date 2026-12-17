package com.uzairansar.hermex.ui.sessions

import com.uzairansar.hermex.core.model.SessionSummary
import com.uzairansar.hermex.data.preferences.SessionRowDisplaySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionListUiStateTest {
    @Test
    fun visibleSessionsHideCliSessionsWhenPreferenceIsOff() {
        val state = SessionListUiState(
            showCliSessions = false,
            sessions = listOf(
                SessionSummary(sessionId = "app", title = "App session", isCliSession = false),
                SessionSummary(sessionId = "cli", title = "CLI session", isCliSession = true),
            ),
        )

        assertEquals(listOf("app"), state.visibleSessions.map { it.sessionId })
    }

    @Test
    fun visibleSessionsKeepCliSessionsWhenPreferenceIsOn() {
        val state = SessionListUiState(
            showCliSessions = true,
            sessions = listOf(
                SessionSummary(sessionId = "app", title = "App session", isCliSession = false),
                SessionSummary(sessionId = "cli", title = "CLI session", isCliSession = true),
            ),
        )

        assertEquals(listOf("app", "cli"), state.visibleSessions.map { it.sessionId })
    }

    @Test
    fun visibleSessionsHideCronSessionsWhenPreferenceIsOff() {
        val state = SessionListUiState(
            sessionRowDisplaySettings = SessionRowDisplaySettings(showCronSessions = false),
            sessions = listOf(
                SessionSummary(sessionId = "app", title = "App session", sourceTag = "app"),
                SessionSummary(sessionId = "cron", title = "Cron session", sourceTag = "cron"),
                SessionSummary(sessionId = "scheduled", title = "Scheduled", sessionSource = "cron_job"),
            ),
        )

        assertEquals(listOf("app"), state.visibleSessions.map { it.sessionId })
    }

    @Test
    fun visibleSessionsKeepCronSessionsWhenPreferenceIsOn() {
        val state = SessionListUiState(
            sessionRowDisplaySettings = SessionRowDisplaySettings(showCronSessions = true),
            sessions = listOf(
                SessionSummary(sessionId = "app", title = "App session", sourceTag = "app"),
                SessionSummary(sessionId = "cron", title = "Cron session", sourceLabel = "Cron"),
            ),
        )

        assertEquals(listOf("app", "cron"), state.visibleSessions.map { it.sessionId })
    }

    @Test
    fun scheduledGroupsRecognizeCronIdsAndSeparateThemFromOrdinarySessions() {
        val state = SessionListUiState(
            sessions = listOf(
                SessionSummary(sessionId = "ordinary", title = "Normal", lastMessageAt = 30.0),
                SessionSummary(sessionId = "cron_nightly", title = "Nightly", lastMessageAt = 20.0),
                SessionSummary(sessionId = "marked", title = "Marked", rawSource = "cron", lastMessageAt = 10.0),
                SessionSummary(sessionId = "cron_archived", title = "Archived", archived = true),
            ),
        )

        val groups = state.scheduledSessionGroups
        assertEquals(listOf("ordinary"), groups.ordinary.map { it.sessionId })
        assertEquals(listOf("cron_nightly", "marked"), groups.scheduled.map { it.sessionId })
        assertEquals(2, groups.totalScheduledCount)
        assertEquals(true, groups.showsDisclosure(isSearchActive = false))
    }

    @Test
    fun scheduledDisclosureUsesFiveRowPreviewAndSearchAwareVisibility() {
        val scheduled = (1..6).map { index ->
            SessionSummary(
                sessionId = "cron_$index",
                title = if (index == 6) "Needle" else "Scheduled $index",
                lastMessageAt = index.toDouble(),
            )
        }
        val state = SessionListUiState(sessions = scheduled)

        assertEquals(5, state.scheduledSessionGroups.scheduledPreview.size)
        assertEquals(true, state.scheduledSessionGroups.hasAdditionalScheduledSessions)
        assertEquals(listOf("cron_6"), state.scheduledSessions("needle").map { it.sessionId })
        assertEquals(
            false,
            state.copy(searchQuery = "missing").scheduledSessionGroups.showsDisclosure(isSearchActive = true),
        )
    }

    @Test
    fun automatedSessionKindsHaveIndependentVisibilityControls() {
        val sessions = listOf(
            SessionSummary(sessionId = "app", title = "App"),
            SessionSummary(sessionId = "cli", title = "CLI", isCliSession = true),
            SessionSummary(sessionId = "claude", title = "Claude", sourceTag = "claude_code"),
            SessionSummary(sessionId = "subagent", title = "Subagent", rawSource = " SubAgent "),
        )

        val defaults = SessionListUiState(sessions = sessions)
        assertEquals(listOf("app", "cli", "claude"), defaults.visibleSessions.map { it.sessionId })

        val onlyApp = defaults.copy(
            showCliSessions = false,
            showClaudeCodeSessions = false,
        )
        assertEquals(listOf("app"), onlyApp.visibleSessions.map { it.sessionId })

        val showSubagents = onlyApp.copy(
            sessionRowDisplaySettings = SessionRowDisplaySettings(showSubagentSessions = true),
        )
        assertEquals(listOf("app", "subagent"), showSubagents.visibleSessions.map { it.sessionId })
    }

    @Test
    fun visibleSessionsSortPinnedFirstThenByMostRecentActivity() {
        val state = SessionListUiState(
            sessions = listOf(
                SessionSummary(sessionId = "old", lastMessageAt = 10.0),
                SessionSummary(sessionId = "recent", updatedAt = 30.0),
                SessionSummary(sessionId = "pinned-old", pinned = true, createdAt = 5.0),
                SessionSummary(sessionId = "pinned-recent", pinned = true, lastMessageAt = 20.0),
            ),
        )

        assertEquals(
            listOf("pinned-recent", "pinned-old", "recent", "old"),
            state.visibleSessions.map { it.sessionId },
        )
    }

    @Test
    fun visibleSessionsAppendLoadedRemoteContentMatchesAfterLocalMatches() {
        val state = SessionListUiState(
            searchQuery = " needle ",
            remoteSearchQuery = "needle",
            remoteContentSearchSessionIds = listOf("content-project", "content-other-project", "local-title"),
            sessions = listOf(
                SessionSummary(
                    sessionId = "local-title",
                    title = "Needle planning",
                    projectId = "project-1",
                    lastMessageAt = 30.0,
                ),
                SessionSummary(
                    sessionId = "content-project",
                    title = "Budget",
                    projectId = "project-1",
                    lastMessageAt = 20.0,
                ),
                SessionSummary(
                    sessionId = "content-other-project",
                    title = "Roadmap",
                    projectId = "project-2",
                    lastMessageAt = 40.0,
                ),
            ),
        )

        assertEquals(
            listOf("local-title", "content-other-project", "content-project"),
            state.visibleSessions.map { it.sessionId },
        )
        assertEquals(
            listOf("local-title", "content-project"),
            state.copy(selectedProjectId = "project-1").visibleSessions.map { it.sessionId },
        )
    }

    @Test
    fun visibleSessionsIgnoreRemoteMatchesFromAnOlderQuery() {
        val state = SessionListUiState(
            searchQuery = "new",
            remoteSearchQuery = "old",
            remoteContentSearchSessionIds = listOf("remote"),
            sessions = listOf(
                SessionSummary(sessionId = "remote", title = "Unrelated"),
                SessionSummary(sessionId = "local", workspace = "/work/new-project"),
            ),
        )

        assertEquals(listOf("local"), state.visibleSessions.map { it.sessionId })
    }

    @Test
    fun contentMatchSessionIdsKeepKnownVisibleContentMatchesOnlyOnce() {
        val loaded = listOf(
            SessionSummary(sessionId = "content"),
            SessionSummary(sessionId = "archived", archived = true),
        )
        val results = listOf(
            SessionSummary(sessionId = "content", matchType = "CONTENT"),
            SessionSummary(sessionId = "content", matchType = "content"),
            SessionSummary(sessionId = "title-only", matchType = "title"),
            SessionSummary(sessionId = "unknown", matchType = "content"),
            SessionSummary(sessionId = "archived", matchType = "content"),
        )

        assertEquals(listOf("content"), contentMatchSessionIds(loaded, results))
    }

    @Test
    fun contentMatchesKeepsEachContentPreviewOnceAndDropsBlankOnes() {
        val loaded = listOf(
            SessionSummary(sessionId = "with-preview"),
            SessionSummary(sessionId = "no-preview"),
            SessionSummary(sessionId = "blank-preview"),
            SessionSummary(sessionId = "archived", archived = true),
        )
        val results = listOf(
            SessionSummary(sessionId = "with-preview", matchType = "content", matchPreview = "  ...a hit...  "),
            SessionSummary(sessionId = "with-preview", matchType = "content", matchPreview = "a second hit"),
            SessionSummary(sessionId = "no-preview", matchType = "content"),
            SessionSummary(sessionId = "blank-preview", matchType = "content", matchPreview = "   "),
            SessionSummary(sessionId = "archived", matchType = "content", matchPreview = "hidden"),
        )

        val matches = contentMatches(loaded, results)

        assertEquals(listOf("with-preview", "no-preview", "blank-preview"), matches.sessionIds)
        assertEquals(mapOf("with-preview" to "...a hit..."), matches.excerpts)
    }

    @Test
    fun searchExcerptShowsOnlyTheActiveQuerysPreview() {
        val session = SessionSummary(sessionId = "content")
        val state = SessionListUiState(
            searchQuery = "  Needle ",
            remoteSearchQuery = "needle",
            remoteContentSearchExcerpts = mapOf("content" to "...found NEEDLE here..."),
        )

        val excerpt = state.searchExcerpt(session, state.searchQuery)

        assertEquals("...found NEEDLE here...", excerpt?.text)
        assertEquals(
            listOf(
                SessionSearchExcerpt.Span("...found ", false),
                SessionSearchExcerpt.Span("NEEDLE", true),
                SessionSearchExcerpt.Span(" here...", false),
            ),
            excerpt?.highlighted,
        )
    }

    @Test
    fun searchExcerptFallsBackToThePlainRowWhenThereIsNothingToShow() {
        val session = SessionSummary(sessionId = "content")
        val state = SessionListUiState(
            searchQuery = "needle",
            remoteSearchQuery = "needle",
            remoteContentSearchExcerpts = mapOf("content" to "...found needle here..."),
        )

        assertNull(state.searchExcerpt(SessionSummary(sessionId = "other"), "needle"))
        assertNull(state.searchExcerpt(session, searchQuery = "different"))
        assertNull(state.copy(remoteContentSearchExcerpts = emptyMap()).searchExcerpt(session, "needle"))
        assertNull(state.copy(searchQuery = "", remoteSearchQuery = null).searchExcerpt(session, ""))
    }

    @Test
    fun workingFilterShowsAttentionStatesAndSubagentBackgroundWork() {
        val sessions = listOf(
            SessionSummary(sessionId = "approval", title = "Approval", lastMessageAt = 40.0),
            SessionSummary(
                sessionId = "subagent",
                title = "Subagent",
                lastMessageAt = 30.0,
                hermes = SessionSummary.Hermes(lineageRoot = "subagent-root"),
            ),
            SessionSummary(sessionId = "streaming", title = "Streaming", lastMessageAt = 20.0, isStreaming = true),
            SessionSummary(sessionId = "idle", title = "Idle", lastMessageAt = 10.0),
        )
        val state = SessionListUiState(
            sessions = sessions,
            attentionStates = mapOf("approval" to SessionRowAttentionState.Approval),
            hermesBackgroundWork = setOf("subagent-root"),
            statusFilter = HermesSessionStatusFilter.Working,
        )

        assertEquals(
            listOf("approval", "subagent", "streaming"),
            state.visibleSessions.map { it.sessionId },
        )
        assertEquals(SessionRowAttentionState.Approval, state.attentionStateFor(sessions[0]))
        assertEquals(SessionRowAttentionState.Working, state.attentionStateFor(sessions[1]))
    }

    @Test
    fun backgroundWorkIsClearedOnACachedListAndApprovalBeatsIt() {
        val session = SessionSummary(
            sessionId = "subagent",
            hermes = SessionSummary.Hermes(lineageRoot = "root"),
        )
        val state = SessionListUiState(
            sessions = listOf(session),
            hermesBackgroundWork = setOf("subagent"),
            attentionStates = mapOf("subagent" to SessionRowAttentionState.Approval),
        )

        assertEquals(SessionRowAttentionState.Approval, state.attentionStateFor(session))
        assertNull(state.copy(attentionStates = emptyMap(), isViewingCachedData = true).attentionStateFor(session))
    }

    @Test
    fun unreadFilterUsesHostMarkAndPhoneOverride() {
        val unread = SessionSummary(
            sessionId = "host-unread",
            lastMessageAt = 20.0,
            hermes = SessionSummary.Hermes(lineageRoot = "host-unread", unread = true),
        )
        val read = SessionSummary(
            sessionId = "host-read",
            lastMessageAt = 10.0,
            hermes = SessionSummary.Hermes(lineageRoot = "host-read", unread = false),
        )
        val state = SessionListUiState(
            sessions = listOf(unread, read),
            statusFilter = HermesSessionStatusFilter.Unread,
        )

        assertEquals(listOf("host-unread"), state.visibleSessions.map { it.sessionId })
        assertTrue(state.isUnread(unread))
        assertTrue(state.canToggleUnread(unread))
        assertFalse(state.isUnread(read))

        val markedRead = state.copy(hermesUnreadOverrides = mapOf("host-unread" to false))
        assertTrue(markedRead.visibleSessions.isEmpty())
        val markedUnread = state.copy(hermesUnreadOverrides = mapOf("host-read" to true))
        assertEquals(listOf("host-unread", "host-read"), markedUnread.visibleSessions.map { it.sessionId })
        assertFalse(state.copy(isViewingCachedData = true).canToggleUnread(unread))
    }

    @Test
    fun draftFilterMatchesTheRowsKeyAndLineageRoot() {
        val withDraft = SessionSummary(
            sessionId = "tip-a",
            lastMessageAt = 20.0,
            hermes = SessionSummary.Hermes(lineageRoot = "root-a"),
        )
        val withoutDraft = SessionSummary(
            sessionId = "tip-b",
            lastMessageAt = 10.0,
            hermes = SessionSummary.Hermes(lineageRoot = "root-b"),
        )
        val state = SessionListUiState(
            sessions = listOf(withDraft, withoutDraft),
            draftKeys = setOf("root-a"),
            statusFilter = HermesSessionStatusFilter.Draft,
        )

        assertEquals(listOf("tip-a"), state.visibleSessions.map { it.sessionId })
        assertEquals(
            listOf("tip-b"),
            state.copy(draftKeys = setOf("tip-b")).visibleSessions.map { it.sessionId },
        )
    }

    @Test
    fun unreadRowsInScopeCoverTheSelectedLaneAndToggleableRowsOnly() {
        val projectUnread = SessionSummary(
            sessionId = "project-unread",
            projectId = "p1",
            hermes = SessionSummary.Hermes(lineageRoot = "project-unread", unread = true),
        )
        val projectRead = SessionSummary(
            sessionId = "project-read",
            projectId = "p1",
            hermes = SessionSummary.Hermes(lineageRoot = "project-read", unread = false),
        )
        val otherUnread = SessionSummary(
            sessionId = "other-unread",
            projectId = "p2",
            hermes = SessionSummary.Hermes(lineageRoot = "other-unread", unread = true),
        )
        val botUnread = SessionSummary(
            sessionId = "bot",
            projectId = "p1",
            hermes = SessionSummary.Hermes(lineageRoot = "bot", unread = true, isBotChat = true),
        )
        val state = SessionListUiState(
            sessions = listOf(projectUnread, projectRead, otherUnread, botUnread),
            selectedProjectId = "p1",
        )

        assertEquals(
            listOf("project-unread"),
            state.unreadRowsInScope("p1").map { it.sessionId },
        )
        assertFalse(state.canToggleUnread(botUnread))
        assertEquals(
            listOf("project-unread", "other-unread"),
            state.unreadRowsInScope(null).map { it.sessionId },
        )
    }

    @Test
    fun refreshWhileConnectingKeepsAnInFlightLoadThatAlreadyHasRows() {
        assertTrue(SessionRefreshGate.keepInFlightLoad(isLoading = true, hasRows = true))
        assertFalse(SessionRefreshGate.keepInFlightLoad(isLoading = true, hasRows = false))
        assertFalse(SessionRefreshGate.keepInFlightLoad(isLoading = false, hasRows = true))
    }

    @Test
    fun providerMissingShowsOnlyForTheProfileTheHostNamed() {
        assertTrue(
            SessionListUiState(activeProfileName = "empty", providerMissingProfile = "empty").providerMissing,
        )
        assertFalse(
            SessionListUiState(activeProfileName = "default", providerMissingProfile = "empty").providerMissing,
        )
        assertFalse(SessionListUiState(activeProfileName = "empty").providerMissing)
    }
}
