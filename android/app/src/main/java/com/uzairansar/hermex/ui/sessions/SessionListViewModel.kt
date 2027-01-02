package com.uzairansar.hermex.ui.sessions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.uzairansar.hermex.ui.SavedStatePolicy
import com.uzairansar.hermex.ui.setBoundedEncodedState
import com.uzairansar.hermex.core.runSuspendCatching
import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.core.model.HERMES_SESSION_PAGE_SIZE
import com.uzairansar.hermex.core.model.HermesProfilePages
import com.uzairansar.hermex.core.model.HermesSessionSearchResult
import com.uzairansar.hermex.core.model.ProfileSummary
import com.uzairansar.hermex.core.model.ProjectMutationResponse
import com.uzairansar.hermex.core.model.ProjectSummary
import com.uzairansar.hermex.core.model.SessionBranchResponse
import com.uzairansar.hermex.core.model.SessionDetail
import com.uzairansar.hermex.core.model.SessionExportFile
import com.uzairansar.hermex.core.model.SessionExportFormat
import com.uzairansar.hermex.core.model.SessionMutationResponse
import com.uzairansar.hermex.core.model.SessionSummary
import com.uzairansar.hermex.core.model.fenceRevision
import com.uzairansar.hermex.core.model.isConfirmedMutation
import com.uzairansar.hermex.data.preferences.SessionListSettingsStore
import com.uzairansar.hermex.data.preferences.SessionDraftLookup
import com.uzairansar.hermex.data.preferences.MainPageDisplaySettings
import com.uzairansar.hermex.data.preferences.SessionRowDisplaySettings
import com.uzairansar.hermex.data.repository.BotCanonicalSessions
import com.uzairansar.hermex.data.repository.BotRooms
import com.uzairansar.hermex.data.repository.HermesProjectLanes
import com.uzairansar.hermex.data.repository.HermesHostSetup
import com.uzairansar.hermex.data.repository.HermesHostSetupResult
import com.uzairansar.hermex.data.repository.HermesRosterResult
import com.uzairansar.hermex.data.repository.HermesSessionRoster
import com.uzairansar.hermex.data.repository.HermesSessionActivity
import com.uzairansar.hermex.data.repository.HermesSessionActivityResult
import com.uzairansar.hermex.data.repository.HermesLiveStatus
import com.uzairansar.hermex.data.repository.hermesNewSessionFolder
import com.uzairansar.hermex.data.repository.PanelsRepository
import com.uzairansar.hermex.data.repository.ResultState
import com.uzairansar.hermex.data.repository.SessionPage
import com.uzairansar.hermex.data.repository.SessionRepository
import com.uzairansar.hermex.data.repository.userMessage
import com.uzairansar.hermex.data.transport.HermesSessionWriteReply
import com.uzairansar.hermex.data.transport.HermesSessionWriteWire
import com.uzairansar.hermex.transport.HermesHostCallFailure
import com.uzairansar.hermex.transport.HermesSessionRefusal
import com.uzairansar.hermex.transport.HermesSessionWrite
import com.uzairansar.hermex.transport.HermesSessionWrites
import com.uzairansar.hermex.ui.bots.BOT_MISSING_CHAT_MESSAGE
import com.uzairansar.hermex.ui.bots.BotChatHit
import com.uzairansar.hermex.ui.bots.BotChatOpen
import com.uzairansar.hermex.ui.bots.BotGroupRoom
import com.uzairansar.hermex.ui.bots.BotInboxLink
import com.uzairansar.hermex.ui.bots.BotInboxLinkPolicy
import com.uzairansar.hermex.ui.bots.BotInboxLinkState
import com.uzairansar.hermex.ui.bots.BotLiveStatuses
import com.uzairansar.hermex.ui.bots.BotRoomCapabilities
import com.uzairansar.hermex.ui.bots.BotRoster
import com.uzairansar.hermex.ui.bots.BotRosterLayout
import com.uzairansar.hermex.ui.bots.BotRosterRoomLayoutFlags
import com.uzairansar.hermex.ui.bots.BotHistoryHit
import com.uzairansar.hermex.ui.bots.BotHistorySearcher
import com.uzairansar.hermex.ui.bots.BotSearch
import com.uzairansar.hermex.ui.bots.BotSeen
import com.uzairansar.hermex.ui.bots.BotSummary
import com.uzairansar.hermex.ui.bots.resolveBotChat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.Serializable

internal data class ProjectColorOption(
    val name: String,
    val hex: String,
)

internal val ProjectColorPalette = listOf(
    ProjectColorOption(name = "Sky", hex = "#7cb9ff"),
    ProjectColorOption(name = "Gold", hex = "#f5c542"),
    ProjectColorOption(name = "Red", hex = "#e94560"),
    ProjectColorOption(name = "Green", hex = "#50c878"),
    ProjectColorOption(name = "Violet", hex = "#c084fc"),
    ProjectColorOption(name = "Orange", hex = "#fb923c"),
    ProjectColorOption(name = "Cyan", hex = "#67e8f9"),
    ProjectColorOption(name = "Pink", hex = "#f472b6"),
)

internal fun defaultProjectColorHex(existingProjectCount: Int): String =
    ProjectColorPalette[existingProjectCount.coerceAtLeast(0) % ProjectColorPalette.size].hex

data class ScheduledSessionGroups(
    /**
     * Rows waiting on the user (approval or input), shown above the rest — iOS
     * `ScheduledSessionGroups.needsYou`. Empty unless the list asked for it.
     */
    val needsYou: List<SessionSummary> = emptyList(),
    val ordinary: List<SessionSummary>,
    val scheduled: List<SessionSummary>,
    val totalScheduledCount: Int,
) {
    val scheduledPreview: List<SessionSummary>
        get() = scheduled.take(ScheduledPreviewLimit)

    val hasAdditionalScheduledSessions: Boolean
        get() = scheduled.size > scheduledPreview.size

    fun showsDisclosure(isSearchActive: Boolean): Boolean =
        totalScheduledCount > 0 && (!isSearchActive || scheduled.isNotEmpty())

    private companion object {
        const val ScheduledPreviewLimit = 5
    }
}

/**
 * What a Hermes list's rows are narrowed to by what they need from the user (#1767, iOS
 * `HermesSessionStatusFilter`). One at a time, not saved: view state like the lane, reset when
 * another Profile is picked. It filters the rows loaded so far and never fetches more.
 */
enum class HermesSessionStatusFilter(val titleKey: String) {
    All("All"),
    Working("Working"),
    Unread("Unread"),
    Draft("Draft"),
    ;

    companion object {
        /** The statuses the Filter menu offers; `All` is picking one again. */
        val choices: List<HermesSessionStatusFilter> = listOf(Working, Unread, Draft)
    }
}

/**
 * Whether a pull-to-refresh should leave an in-flight load in charge (#1719, iOS
 * `hermesConnectingWire`): while the list is connecting and already holds rows, the open that
 * is connecting reads right after it completes, so a second read would only race it.
 */
object SessionRefreshGate {
    fun keepInFlightLoad(isLoading: Boolean, hasRows: Boolean): Boolean = isLoading && hasRows
}

enum class SessionOpenDestination {
    Chat,
    VoiceChat,
    SharedDraft,
}

internal sealed interface SessionListEvent {
    /**
     * Opens a session's chat. [startingFolder] is the lane folder a just-created session
     * starts in (#1683): null for a stored session, which keys its draft by its own id.
     */
    data class OpenSession(
        val sessionId: String,
        val destination: SessionOpenDestination,
        val startingFolder: String? = null,
        /**
         * The Profile the session lives in on a Hermes host (#715): a bot's own chat carries
         * the bot's Profile, a session row its `profile`. A Hermes host scopes
         * `GET /api/sessions/{key}` to a Profile, so a chat opened without it reads under the
         * active Profile and answers 404 for another Profile's session.
         */
        val profile: String? = null,
    ) : SessionListEvent
    data class ExportReady(val file: SessionExportFile) : SessionListEvent
    /** Mark All as Read confirmed this many chats on the host (#1767). */
    data class MarkAllReadDone(val count: Int) : SessionListEvent
}

data class SessionArchiveUndo(
    val session: SessionSummary,
    /** When the undo window closes; the ViewModel clears the banner at that point. */
    val expiresAtMillis: Long,
)

data class SessionListUiState(
    val sessions: List<SessionSummary> = emptyList(),
    val projects: List<ProjectSummary> = emptyList(),
    val selectedProjectId: String? = null,
    val searchQuery: String = "",
    val remoteSearchQuery: String? = null,
    val remoteContentSearchSessionIds: List<String> = emptyList(),
    /** Session id → the server's `match_preview` from the last content search. */
    val remoteContentSearchExcerpts: Map<String, String> = emptyMap(),
    /**
     * Whether this server is a Hermes host (iOS `hermes != nil`), as the Add Server probe
     * classified it. Its search runs per Profile over `/api/sessions/search` and its rows carry
     * an FTS snippet instead of a `match_preview`.
     */
    val isHermesHost: Boolean = false,
    /** Row identity → the FTS `snippet()` of that row's last Hermes search match. */
    val hermesSearchSnippets: Map<String, String> = emptyMap(),
    /**
     * The host's rows for that search, in host order, so a match the loaded pages lack still
     * shows. A loaded row replaces its own by identity, keeping its pin and read mark.
     */
    val hermesSearchRows: List<SessionSummary> = emptyList(),
    /** Session id → the newest server timestamp this device has shown (iOS unread marks). */
    val seenWatermarks: Map<String, Double> = emptyMap(),
    /** Session id → what its run is doing right now, probed only for streaming rows. */
    val attentionStates: Map<String, SessionRowAttentionState> = emptyMap(),
    /**
     * Stored session ids the host's last `subagent.roster` lists with live children or
     * background processes (#1766, iOS `hermesBackgroundWork`), loaded or not, so a row Load
     * more brings in later still reads Working. Kept apart from [attentionStates] so it never
     * keeps the busy re-read alive.
     */
    val hermesBackgroundWork: Set<String> = emptySet(),
    /** The status the Hermes rows are narrowed to (#1767); [HermesSessionStatusFilter.All] narrows nothing. */
    val statusFilter: HermesSessionStatusFilter = HermesSessionStatusFilter.All,
    /** Session ids with an unsent local draft, read while Draft is picked (#1767). */
    val draftKeys: Set<String> = emptySet(),
    /** Session id → the read mark this phone wrote ahead of the host's reply (#1767). */
    val hermesUnreadOverrides: Map<String, Boolean> = emptyMap(),
    /** True while Mark All as Read has writes out; another tap starts nothing. */
    val isMarkingAllRead: Boolean = false,
    /** The archive confirmed a moment ago, with its undo window still open. */
    val archiveUndo: SessionArchiveUndo? = null,
    val isSearchingRemoteSessions: Boolean = false,
    /** Whether a Hermes host's ordinary list has another page to load (iOS `hasMoreSessions`). */
    val hasMoreSessions: Boolean = false,
    /** A Hermes host's "Load more" for the ordinary list is reading now. */
    val isLoadingMoreSessions: Boolean = false,
    /** Whether a Hermes host's scheduled list has another page to load. */
    val hasMoreScheduledSessions: Boolean = false,
    /** A Hermes host's "Load more" for the scheduled list is reading now. */
    val isLoadingMoreScheduledSessions: Boolean = false,
    /** The host's scheduled total across unread pages, for the section count badge. */
    val hermesScheduledTotal: Int? = null,
    val searchError: String? = null,
    val showArchived: Boolean = false,
    val showCliSessions: Boolean = true,
    val showClaudeCodeSessions: Boolean = true,
    val sessionRowDisplaySettings: SessionRowDisplaySettings = SessionRowDisplaySettings(),
    val mainPageDisplaySettings: MainPageDisplaySettings = MainPageDisplaySettings(),
    val tintPrimaryActionsWithThemeColor: Boolean = false,
    /** Bot Mode switch (iOS `2edc8166`); default on since #566 S8 (#614), app-wide. */
    val botModeEnabled: Boolean = false,
    /** Bot roster seen watermarks, Profile name → the canonical chat's last read activity. */
    val botSeen: Map<String, Double> = emptyMap(),
    /** The bot whose chat the user opened last; the roster marks its activity seen once on return. */
    val returnedFromBotId: String? = null,
    /** Bot id → its canonical chat's live run status (iOS `inbox.liveStatuses`, #566). */
    val botLiveStatuses: Map<String, HermesLiveStatus> = emptyMap(),
    /** True when the last live read failed after a good one: labels read "Last known: …". */
    val botLiveStatusesStale: Boolean = false,
    /**
     * The host's group rooms (#225 S1), as `groups.capabilities` + paged `groups.list` answered.
     * Empty until the host names an enabled capability gate, which is also when the roster shows
     * them; a disbanded room never appears.
     */
    val botRooms: List<BotGroupRoom> = emptyList(),
    /** The host's room gate; [BotRoomCapabilities.None] until a read lands, so nothing is offered. */
    val botRoomCapabilities: BotRoomCapabilities = BotRoomCapabilities.None,
    /** Phone-local room pin/hide marks (iOS `BotRoomOrganizeStore.Flags`), persisted per server. */
    val botRoomFlags: BotRosterRoomLayoutFlags = BotRosterRoomLayoutFlags(),
    /** Device-local order of Desktop's named sections, placed by this phone (#224). */
    val botSectionOrder: List<String> = emptyList(),
    val archivedCount: Int? = null,
    val profileOptions: List<ProfileSummary> = emptyList(),
    val activeProfileName: String? = null,
    /**
     * Whether the list shows every Profile's sessions at once (iOS `hermesShowsAllProfiles`):
     * the lanes still in state are the last Profile's, shown without a lane, so a New Session
     * must not inherit their folders.
     */
    val showsAllProfiles: Boolean = false,
    val isSingleProfileMode: Boolean = false,
    val isLoadingProfiles: Boolean = false,
    val isSwitchingProfile: Boolean = false,
    val profileError: String? = null,
    /** The Bots inbox link state (iOS `BotInbox.link`, #566 S2). */
    val botLink: BotInboxLink = BotInboxLink.Idle,
    /** Route advice after repeated failures with no rows (iOS `BotInbox.routeAdvice`). */
    val botRouteAdvice: String? = null,
    /** The host refused the sign-in (iOS `BotInbox.needsSignIn`). */
    val botNeedsSignIn: Boolean = false,
    /** The host's gateway listener is missing (iOS `BotInbox.needsAddress`). */
    val botNeedsAddress: Boolean = false,
    /** Stale rows are on screen while the inbox retries (iOS `BotInbox.isReconnecting`). */
    val botIsReconnecting: Boolean = false,
    /** Message matches across the bots' canonical chats (iOS `BotInbox.searchBotChats`, #566 S2). */
    val botMessageHits: List<BotChatHit> = emptyList(),
    val botMessageSearchError: String? = null,
    val isSearchingBotMessages: Boolean = false,
    /** Message matches inside the rooms saved on this phone (iOS `BotHistoryCache.search`). */
    val botRoomMessageHits: List<BotHistoryHit> = emptyList(),
    /** True when the last saved-history search failed (iOS `BotSearchView.searchError`). */
    val botRoomMessageSearchError: Boolean = false,
    val isSearchingRoomMessages: Boolean = false,
    /**
     * The Profile the host last said has no working model provider (#1893); null when the host
     * has one or has not answered. [providerMissing] compares it with the list's Profile.
     */
    val providerMissingProfile: String? = null,
    val renameSession: SessionSummary? = null,
    val renameDraft: String = "",
    val deleteSession: SessionSummary? = null,
    val branchSession: SessionSummary? = null,
    val branchTitleDraft: String = "",
    val newProjectName: String = "",
    val newProjectColor: String? = null,
    val renameProject: ProjectSummary? = null,
    val renameProjectDraft: String = "",
    val renameProjectColor: String? = null,
    val deleteProject: ProjectSummary? = null,
    val isLoading: Boolean = false,
    val isMutating: Boolean = false,
    val isViewingCachedData: Boolean = false,
    val notice: String? = null,
    val error: String? = null,
) {
    /** The host says the list's current Profile has no model provider yet (#1893). */
    val providerMissing: Boolean
        get() = providerMissingProfile != null && providerMissingProfile == activeProfileName

    val visibleSessions: List<SessionSummary>
        get() {
            val query = searchQuery.normalizedSearchQuery()
            val localMatches = sessions
                .filter { it.passesDisplayFilters() }
                .filter { selectedProjectId?.let { projectId -> it.projectId == projectId } ?: true }
                .filter { it.matchesStatus() }
                .filter { query.isEmpty() || it.searchableText.contains(query) }
                .sortedForSessionList()

            if (query.isEmpty() || remoteSearchQuery != query) return localMatches

            // iOS `visibleSessions`: a Hermes search also brings the host's matches the loaded
            // pages lack, in the host's order, each merged with its loaded row by identity.
            if (isHermesHost) return localMatches + hermesSearchMatches(excluding = localMatches)

            val localMatchIds = localMatches.mapNotNullTo(mutableSetOf()) { it.sessionId }
            val sessionsById = sessions
                .filter { it.passesDisplayFilters() }
                .filter { selectedProjectId?.let { projectId -> it.projectId == projectId } ?: true }
                .mapNotNull { session ->
                    session.sessionId?.takeIf { it.isNotBlank() }?.let { it to session }
                }.toMap()
            val remoteMatches = remoteContentSearchSessionIds.mapNotNull { sessionId ->
                if (sessionId in localMatchIds) null else sessionsById[sessionId]
            }
            return localMatches + remoteMatches.sortedForSessionList()
        }

    /**
     * Whether the row survives the list's display filters: the archive mode and the source
     * toggles the sidebar offers. Pure, so the Hermes search's host-only rows obey them too.
     */
    private fun SessionSummary.passesDisplayFilters(): Boolean {
        if (if (showArchived) archived != true else archived == true) return false
        if (!showCliSessions && isCliSession == true) return false
        if (!sessionRowDisplaySettings.showCronSessions && isCronSession) return false
        if (!showClaudeCodeSessions && isClaudeCodeSession) return false
        if (!sessionRowDisplaySettings.showSubagentSessions && isDelegatedSubagentSession) return false
        return true
    }

    /**
     * The host's matches the loaded rows missed, in the host's order (iOS
     * `hermesSearchMatches(excluding:selectedProjectID:)`): each merges with the loaded row of
     * its identity, so a listed row shows as it is — pin, read mark and project included — and
     * any other from the result itself.
     */
    private fun hermesSearchMatches(excluding: List<SessionSummary>): List<SessionSummary> {
        if (hermesSearchRows.isEmpty()) return emptyList()
        val seen = excluding.mapNotNullTo(mutableSetOf()) { it.stableId.takeIf(String::isNotBlank) }
        val loaded = sessions.mapNotNull { session -> session.stableId.takeIf(String::isNotBlank)?.let { it to session } }
            .toMap()
        return hermesSearchRows.mapNotNull { result ->
            val row = loaded[result.stableId] ?: result
            if (!row.passesDisplayFilters()) return@mapNotNull null
            if (selectedProjectId?.let { projectId -> row.projectId != projectId } == true) return@mapNotNull null
            if (!row.matchesStatus()) return@mapNotNull null
            if (!seen.add(row.stableId)) null else row
        }
    }

    val scheduledSessionGroups: ScheduledSessionGroups
        get() {
            val visible = visibleSessions
            // iOS lifts the rows waiting for input only when nothing narrows the list: a
            // search keeps its own order, and a cached list has no live attention to lift.
            val liftsWaiting = !isViewingCachedData && searchQuery.normalizedSearchQuery().isEmpty()
            val needsYou = if (liftsWaiting) visible.filter(::isWaitingOnUser) else emptyList()
            val waitingIds = needsYou.mapNotNullTo(mutableSetOf()) { it.sessionId }
            return ScheduledSessionGroups(
                needsYou = needsYou,
                ordinary = visible.filterNot { it.isCronSession || it.sessionId in waitingIds },
                scheduled = visible.filter { it.isCronSession && it.archived != true },
                totalScheduledCount = if (sessionRowDisplaySettings.showCronSessions) {
                    hermesScheduledTotal ?: sessions.count { it.isCronSession && it.archived != true }
                } else {
                    0
                },
            )
        }

    /**
     * Whether [session] is in the status the Hermes list is narrowed to (#1767, iOS
     * `matches`): Working is any live state, Approval and Input included; a draft matches the
     * row's own id or lineage root against the phone-local draft index.
     */
    private fun SessionSummary.matchesStatus(): Boolean = when (statusFilter) {
        HermesSessionStatusFilter.All -> true
        HermesSessionStatusFilter.Working -> attentionStateFor(this) != null
        HermesSessionStatusFilter.Unread -> isUnread(this)
        HermesSessionStatusFilter.Draft -> {
            val keys = listOfNotNull(
                sessionId?.takeIf { it.isNotBlank() },
                hermes?.lineageRoot?.takeIf { it.isNotBlank() },
            )
            keys.any(draftKeys::contains)
        }
    }

    /** Whether this row's chat moved past what the device last showed (iOS `isUnread`). */
    fun isUnread(session: SessionSummary): Boolean {
        val hermes = session.hermes
        if (hermes != null) {
            val key = session.sessionId?.takeIf { it.isNotBlank() }
            val override = key?.let(hermesUnreadOverrides::get)
            return override ?: hermes.unread
        }
        return SessionSeen.isUnread(session, seenWatermarks)
    }

    /** Whether this row can carry a read/unread mark at all (iOS `canToggleUnread`). */
    fun canToggleUnread(session: SessionSummary): Boolean {
        val hermes = session.hermes
        if (hermes != null) {
            return !isViewingCachedData && !hermes.isBotChat && session.sessionId?.isNotBlank() == true
        }
        return !isViewingCachedData && SessionSeen.canToggle(session)
    }

    /**
     * The unread rows Mark All as Read covers: the listed Profile in the selected lane, as
     * the list shows them. Search and the status filter don't change it, and a row whose mark
     * isn't this list's to write is left out (iOS `unreadRowsInScope`).
     */
    fun unreadRowsInScope(selectedProjectId: String?): List<SessionSummary> = sessions.filter { session ->
        session.passesDisplayFilters() &&
            (selectedProjectId == null || session.projectId == selectedProjectId) &&
            isUnread(session) &&
            canToggleUnread(session)
    }

    /**
     * The excerpt to show under a row, paired with the query that produced it (iOS
     * `searchExcerpt(for:searchText:)`). Null when the row did not match on content, when the
     * search was cleared or replaced, or when the server is older than `match_preview`; the row
     * then falls back to its title and metadata alone, exactly as a non-result row does.
     *
     * A Hermes row reads its host's FTS `snippet()`, whose `>>>`/`<<<` marks the excerpt bolds;
     * a dashboard row reads the server's `match_preview`.
     */
    fun searchExcerpt(session: SessionSummary, searchQuery: String): SessionSearchExcerpt? {
        val query = searchQuery.normalizedSearchQuery()
        if (query.isEmpty() || remoteSearchQuery != query) return null

        if (session.hermes != null) {
            val snippet = hermesSearchSnippets[session.stableId] ?: return null
            return SessionSearchExcerpt.fromHermesSnippet(snippet, query)
        }

        val sessionId = session.sessionId?.takeIf { it.isNotBlank() } ?: return null
        val text = remoteContentSearchExcerpts[sessionId] ?: return null

        return SessionSearchExcerpt.fromText(text, query)
    }

    /**
     * What the row actually shows: the polled state when the server answered, otherwise what
     * the session alone can say. Cached rows report nothing, so an offline list never claims
     * the agent is still working.
     */
    fun attentionStateFor(session: SessionSummary): SessionRowAttentionState? {
        session.sessionId?.let(attentionStates::get)?.let { return it }
        if (!isViewingCachedData && hermesBackgroundWork.isNotEmpty()) {
            val sessionId = session.sessionId?.takeIf { it.isNotBlank() }
            val working = (sessionId != null && sessionId in hermesBackgroundWork) ||
                session.hermes?.lineageRoot?.let(hermesBackgroundWork::contains) == true
            if (working) return SessionRowAttentionState.Working
        }
        return session.selfResolvedAttentionState(isViewingCachedData)
    }

    /** Whether the row is one of the two states the "Needs you" section lifts. */
    fun isWaitingOnUser(session: SessionSummary): Boolean =
        when (attentionStateFor(session)) {
            SessionRowAttentionState.Approval, SessionRowAttentionState.Input -> true
            else -> false
        }

    fun scheduledSessions(searchQuery: String): List<SessionSummary> {
        if (!sessionRowDisplaySettings.showCronSessions) return emptyList()
        val query = searchQuery.normalizedSearchQuery()
        return sessions
            .asSequence()
            .filter { it.archived != true && it.isCronSession }
            .filter { showCliSessions || it.isCliSession != true }
            .filter { showClaudeCodeSessions || !it.isClaudeCodeSession }
            .filter { sessionRowDisplaySettings.showSubagentSessions || !it.isDelegatedSubagentSession }
            .filter { query.isEmpty() || it.searchableText.contains(query) }
            .toList()
            .sortedForSessionList()
    }
}

@Serializable
private data class SessionListSavedState(
    val selectedProjectId: String? = null,
    val searchQuery: String = "",
    val showArchived: Boolean = false,
    val renameSession: SessionSummary? = null,
    val renameDraft: String = "",
    val deleteSession: SessionSummary? = null,
    val branchSession: SessionSummary? = null,
    val branchTitleDraft: String = "",
    val newProjectName: String = "",
    val newProjectColor: String? = null,
    val renameProject: ProjectSummary? = null,
    val renameProjectDraft: String = "",
    val renameProjectColor: String? = null,
    val deleteProject: ProjectSummary? = null,
) {
    fun toUiState(): SessionListUiState = SessionListUiState(
        selectedProjectId = selectedProjectId,
        searchQuery = searchQuery,
        showArchived = showArchived,
        renameSession = renameSession,
        renameDraft = renameDraft,
        deleteSession = deleteSession,
        branchSession = branchSession,
        branchTitleDraft = branchTitleDraft,
        newProjectName = newProjectName,
        newProjectColor = newProjectColor,
        renameProject = renameProject,
        renameProjectDraft = renameProjectDraft,
        renameProjectColor = renameProjectColor,
        deleteProject = deleteProject,
        isLoading = true,
    )

    companion object {
        fun from(state: SessionListUiState): SessionListSavedState = SessionListSavedState(
            selectedProjectId = state.selectedProjectId,
            searchQuery = state.searchQuery,
            showArchived = state.showArchived,
            renameSession = state.renameSession,
            renameDraft = state.renameDraft,
            deleteSession = state.deleteSession,
            branchSession = state.branchSession,
            branchTitleDraft = state.branchTitleDraft,
            newProjectName = state.newProjectName,
            newProjectColor = state.newProjectColor,
            renameProject = state.renameProject,
            renameProjectDraft = state.renameProjectDraft,
            renameProjectColor = state.renameProjectColor,
            deleteProject = state.deleteProject,
        )
    }
}

class SessionListViewModel(
    private val repository: SessionRepository,
    private val panelsRepository: PanelsRepository,
    private val localSettingsRepository: SessionListSettingsStore,
    private val serverId: String,
    private val savedStateHandle: SavedStateHandle? = null,
    /**
     * The gateway's `profiles.list` canonical chats (#174). Null on a server whose chat is SSE
     * only: nothing carries `canonical_session` there, so a bot tap refuses with the iOS
     * `missingChat` copy instead of opening or creating a chat (#205).
     */
    private val botCanonicalSessions: BotCanonicalSessions? = null,
    /**
     * The Bots roster's group rooms (#225 S1): `groups.capabilities` + paged `groups.list` on the
     * host socket, the reads iOS runs beside its roster (`BotInbox.refreshRooms`). Null on a
     * server with no `/api/ws` gateway, where no room can be offered at all.
     */
    private val botRooms: BotRooms? = null,
    /**
     * The host's project lanes (#1052): `projects.tree` for the active Profile, read beside the
     * list so New Session can start in the selected lane's folder (#1671, #1683). Null on a
     * server with no `/api/ws` gateway, where a REST project carries no folder at all.
     */
    private val projectLanes: HermesProjectLanes? = null,
    /**
     * What the Add Server probe classified this server as (#252): a Hermes dashboard gets the
     * per-Profile `/api/sessions/search` with FTS snippets, a webui the legacy content search.
     * False for an unclassified record, which keeps the webui path it has always taken.
     */
    private val isHermesHost: Boolean = false,
    /** The host's `subagent.roster` read (#1766); null on a host with no `/api/ws` gateway. */
    private val sessionRoster: HermesSessionRoster? = null,
    /** The host's `session.active_list` read (#1874); null on a host with no `/api/ws` gateway. */
    private val sessionActivity: HermesSessionActivity? = null,
    /** The host's `setup.status` read (#1893); null on a host with no `/api/ws` gateway. */
    private val hostSetup: HermesHostSetup? = null,
    /**
     * The `session.create` / `session.title` / `session.delete` / `session.branch` writes over
     * the host socket (iOS `HermesSessionActions`); null on a host with no `/api/ws` gateway or
     * a webui host, which keep the REST routes.
     */
    private val sessionWrites: HermesSessionWriteWire? = null,
    /** The phone-local draft index the Draft filter reads (#1767). */
    private val draftLookup: SessionDraftLookup? = null,
    /**
     * The phone-local saved room history the Bots search reads message hits from (#566 S2
     * residual, iOS `BotSearchView.cache`). Null on a caller with no saved history, which
     * searches the host's bot chats only.
     */
    private val botHistory: BotHistorySearcher? = null,
) : ViewModel() {
    private val eventChannel = Channel<SessionListEvent>(Channel.BUFFERED)
    internal val events = eventChannel.receiveAsFlow()
    private val restoredState = savedStateHandle?.get<String>(SAVED_TRANSIENT_STATE)
        ?.let { encoded -> runCatching { HermesJson.decodeFromString<SessionListSavedState>(encoded) }.getOrNull() }
    private val _state = MutableStateFlow(
        (restoredState?.toUiState() ?: SessionListUiState(isLoading = true))
            .copy(isHermesHost = isHermesHost),
    )
    val state: StateFlow<SessionListUiState> = _state
    private val _sessionNeedingYou = MutableStateFlow<SessionSummary?>(null)
    /** The other listed chat waiting for the user while a chat covers the list (#1874). */
    val sessionNeedingYou: StateFlow<SessionSummary?> = _sessionNeedingYou
    private var coveredChatKeys: Set<String>? = null
    private var coverPollJob: Job? = null
    private var hermesReadsStatus = true
    private var hermesReadsApprovals = true
    private var hermesStatusSerial = 0L
    private var refreshJob: Job? = null
    private var remoteSearchJob: Job? = null
    private var profilesJob: Job? = null
    private var attentionJob: Job? = null
    private var botRoomsJob: Job? = null
    /** The roster's live-status poll (#566, iOS `BotInbox.statusPollTask`). */
    private var botStatusJob: Job? = null
    /** False after the host refused `session.active_list` with -32601: never asked again. */
    private var botReadsStatus = true
    private var projectLanesJob: Job? = null
    private var archiveUndoJob: Job? = null
    /** Hermes host list pages read so far (iOS `hermesPages` / `hermesScheduledPages`). */
    private var hermesPages = HermesProfilePages()
    private var hermesScheduledPages = HermesProfilePages()
    /** Bumped by every list read; a "Load more" whose serial moved on applies nothing. */
    private var hermesReadSerial = 0L
    /** The Profile and archive mode the held pages belong to, so a switch starts at offset 0. */
    private var hermesPagesProfile: String? = null
    private var hermesPagesArchived: Boolean? = null
    /** The archive toast's Undo window; [SessionListUiState.archiveUndo] mirrors it. */
    private val archiveUndoWindow = SessionArchiveUndoWindow()
    private var returnedFromSessionId: String? = null
    /**
     * The chat the user is in right now (iOS `viewingSessionID`): its row reads as read
     * while it is open, and the first load after the user comes back stamps its freshest
     * server timestamp ([noteReturnFromViewing]).
     */
    private var viewingSessionId: String? = null
    /** Chats the user just left, waiting for the next load to stamp them read. */
    private var returnedFromSessionIds = mutableSetOf<String>()
    /** The gateway roster read for the bots (#174); a newer read replaces it. */
    private var botCanonicalJob: Job? = null
    /** Consecutive route failures on the Bots roster read (iOS `BotInbox.routeFailures`). */
    private var botRouteFailures = 0
    /** The inbox's next retry after a retryable roster failure (iOS `BotReconnectSchedule`). */
    private var botReconnectJob: Job? = null
    private var botReconnectAttempt = 0
    /** The Bots search's per-Profile message read (iOS `BotSearchView.searchMessages`). */
    private var botMessageSearchJob: Job? = null
    /** The canonical read a bot tap is waiting on before it may open or create. */
    private var botChatJob: Job? = null
    private var profilesGeneration = 0L
    private var sessionOpenGeneration = 0L
    private var hasEnteredComposition = false
    /** Serializes attention probe passes, so a load and a poll tick never overlap. */
    private val attentionProbeMutex = Mutex()
    /** Bumped by each `subagent.roster` read and by each clear, so only the newest applies. */
    private var hermesRosterSerial = 0L
    private var hermesRosterJob: Job? = null
    private var hermesReadsRoster = true
    private var hermesReadsSetup = true
    private var hermesSetupSerial = 0L
    private var hermesSetupJob: Job? = null
    /** When each optimistic host read mark settles: past this list serial the host wins. */
    private val hermesUnreadSettledAt = mutableMapOf<String, Long>()
    /**
     * The Hermes Profile the user chose for this server (iOS `hermesProfile`), persisted in
     * [localSettingsRepository]; null until a choice or saved preference exists, when the host's
     * own active Profile is the scope.
     */
    private var chosenHermesProfile: String? = null

    init {
        viewModelScope.launch {
            _state.collectLatest { current ->
                val encoded = withContext(Dispatchers.Default) {
                    HermesJson.encodeToString(SessionListSavedState.from(current))
                }
                savedStateHandle?.setBoundedEncodedState(SAVED_TRANSIENT_STATE, encoded)
            }
        }
        viewModelScope.launch {
            localSettingsRepository.showCliSessions(serverId).collectLatest { enabled ->
                _state.update { it.copy(showCliSessions = enabled) }
            }
        }
        viewModelScope.launch {
            localSettingsRepository.showClaudeCodeSessions(serverId).collectLatest { enabled ->
                _state.update { it.copy(showClaudeCodeSessions = enabled) }
            }
        }
        viewModelScope.launch {
            localSettingsRepository.sessionRowDisplaySettings.collectLatest { displaySettings ->
                _state.update { it.copy(sessionRowDisplaySettings = displaySettings) }
            }
        }
        viewModelScope.launch {
            localSettingsRepository.mainPageDisplaySettings.collectLatest { displaySettings ->
                _state.update { it.copy(mainPageDisplaySettings = displaySettings) }
            }
        }
        viewModelScope.launch {
            localSettingsRepository.tintPrimaryActionsWithThemeColor.collectLatest { enabled ->
                _state.update { it.copy(tintPrimaryActionsWithThemeColor = enabled) }
            }
        }
        viewModelScope.launch {
            localSettingsRepository.botModeEnabled.collectLatest { enabled ->
                _state.update { it.copy(botModeEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            localSettingsRepository.botSeen(serverId).collectLatest { watermarks ->
                _state.update { it.copy(botSeen = watermarks) }
            }
        }
        viewModelScope.launch {
            localSettingsRepository.botRoomFlags(serverId).collectLatest { flags ->
                _state.update { it.copy(botRoomFlags = flags) }
            }
        }
        viewModelScope.launch {
            localSettingsRepository.botSectionOrder(serverId).collectLatest { ids ->
                _state.update { it.copy(botSectionOrder = ids) }
            }
        }
        viewModelScope.launch {
            localSettingsRepository.sessionSeen(serverId).collectLatest { watermarks ->
                // The load that seeded the marks and the flow that echoed them can land in
                // either order; the newest write wins because both sides persist first.
                if (watermarks != _state.value.seenWatermarks) {
                    _state.update { it.copy(seenWatermarks = watermarks) }
                }
            }
        }
        if (isHermesHost) {
            // iOS keeps the All Profiles choice on the client (`HermesProfilePreference`); the
            // stored flag seeds the list before the host answers.
            viewModelScope.launch {
                localSettingsRepository.hermesShowsAllProfiles(serverId).collectLatest { showsAll ->
                    if (_state.value.showsAllProfiles != showsAll) {
                        _state.update { it.copy(showsAllProfiles = showsAll) }
                    }
                }
            }
        }
        refresh()
        refreshProfiles()
    }

    fun refresh(clearNotice: Boolean = true) {
        // Pulling to refresh while the list is still connecting leaves the read in flight and
        // the rows it already shows alone (iOS #1719, `SessionListViewModel.swift:1769`).
        if (SessionRefreshGate.keepInFlightLoad(_state.value.isLoading, _state.value.sessions.isNotEmpty()) &&
            refreshJob?.isActive == true
        ) {
            return
        }
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val snapshot = _state.value
            val requestedArchivedMode = snapshot.showArchived
            // iOS takes the returns in flight at load start and drops them, so a chat the
            // user left is stamped by this load and never by a later one.
            val returnedFromIds = returnedFromSessionIds.toSet()
            returnedFromSessionIds.clear()
            var cachedPreview: SessionPage? = null
            _state.update {
                it.copy(
                    isLoading = true,
                    error = null,
                    notice = if (clearNotice) null else it.notice,
                )
            }
            if (snapshot.sessions.isEmpty()) {
                runSuspendCatching { repository.loadCachedSessions(requestedArchivedMode) }
                    .getOrNull()
                    ?.let { cached ->
                        if (_state.value.showArchived != requestedArchivedMode) return@launch
                        cachedPreview = cached
                        _state.update {
                            it.copy(
                                sessions = cached.sessions.asHostRows(),
                                archivedCount = cached.archivedCount,
                                isViewingCachedData = false,
                                hermesBackgroundWork = emptySet(),
                            )
                        }
                    }
            }
            if (isHermesHost) {
                refreshHost(
                    requestedArchivedMode = requestedArchivedMode,
                    returnedFromIds = returnedFromIds,
                    snapshot = snapshot,
                    cachedPreview = cachedPreview,
                )
                return@launch
            }
            val projects = async { runSuspendCatching { repository.loadProjects() } }
            val result = repository.loadSessions(includeArchived = requestedArchivedMode)
            if (_state.value.showArchived != requestedArchivedMode) return@launch
            when (result) {
                is ResultState.Data -> {
                    if (result.fromCache) remoteSearchJob?.cancel()
                    _state.update {
                        it.copy(
                            sessions = result.value.sessions.asHostRows(),
                            archivedCount = result.value.archivedCount,
                            isViewingCachedData = result.fromCache,
                            remoteContentSearchSessionIds = if (result.fromCache) emptyList() else it.remoteContentSearchSessionIds,
                            remoteContentSearchExcerpts = if (result.fromCache) emptyMap() else it.remoteContentSearchExcerpts,
                            hermesSearchSnippets = if (result.fromCache) emptyMap() else it.hermesSearchSnippets,
                            hermesSearchRows = if (result.fromCache) emptyList() else it.hermesSearchRows,
                            isSearchingRemoteSessions = if (result.fromCache) false else it.isSearchingRemoteSessions,
                            isLoading = false,
                        )
                    }
                    if (!result.fromCache) {
                        reconcileUnread(
                            visible = result.value.sessions.filter { it.archived != true },
                            all = result.value.sessions,
                            returnedFromIds = returnedFromIds,
                        )
                        // The rows this load reports as running now get their state read, so a
                        // chat waiting on an approval already lifts before the first poll tick.
                        refreshAttentionStates()
                        scheduleRemoteSearch(
                            query = _state.value.searchQuery.normalizedSearchQuery(),
                            delayMillis = 0L,
                        )
                    }
                }
                is ResultState.Error -> _state.update {
                    val shouldRevertCachedPreview = cachedPreview?.let { preview -> it.sessions == preview.sessions } == true
                    it.copy(
                        sessions = if (shouldRevertCachedPreview) snapshot.sessions else it.sessions,
                        archivedCount = if (shouldRevertCachedPreview) snapshot.archivedCount else it.archivedCount,
                        isLoading = false,
                        isViewingCachedData = false,
                        error = result.message,
                    )
                }
                ResultState.Loading -> Unit
            }
            projects.await().onSuccess { loadedProjects ->
                if (_state.value.showArchived == requestedArchivedMode) {
                    _state.update { it.copy(projects = loadedProjects) }
                }
            }
        }
    }

    /**
     * A Hermes host's pull-to-refresh, ordinary and scheduled pages read together, mirroring
     * iOS `reloadHermes()` (`SessionListViewModel.swift:1944-2013`).
     */
    private suspend fun CoroutineScope.refreshHost(
        requestedArchivedMode: Boolean,
        returnedFromIds: Set<String>,
        snapshot: SessionListUiState,
        cachedPreview: SessionPage?,
    ) {
        val projects = async { runSuspendCatching { repository.loadProjects() } }
        hermesReadSerial += 1
        val serial = hermesReadSerial
        val profile = resolveHermesListProfile()
        if (profile == null) {
            clearHermesBackgroundWork()
            if (_state.value.showArchived == requestedArchivedMode) {
                _state.update {
                    it.copy(
                        isLoading = false,
                        error = it.profileError ?: "Could not load profiles.",
                    )
                }
            }
            projects.await().onSuccess { loaded ->
                if (_state.value.showArchived == requestedArchivedMode) {
                    _state.update { it.copy(projects = loaded) }
                }
            }
            return
        }
        val sameContext = hermesPagesProfile == profile && hermesPagesArchived == requestedArchivedMode
        val previousOrdinary = if (sameContext) hermesPages else HermesProfilePages(defaultArchived = requestedArchivedMode)
        val previousScheduled = if (sameContext && !requestedArchivedMode) {
            hermesScheduledPages
        } else {
            HermesProfilePages()
        }
        val loadingMoreOrdinary = _state.value.isLoadingMoreSessions
        val loadingMoreScheduled = _state.value.isLoadingMoreScheduledSessions
        val profiles = hermesListedProfiles(profile)
        try {
            val ordinary = readHermesPages(
                previous = previousOrdinary,
                loadingMore = loadingMoreOrdinary,
                scheduled = false,
                archived = requestedArchivedMode,
                profiles = profiles,
                serial = serial,
            )
            val scheduled = if (requestedArchivedMode) {
                HermesProfilePages()
            } else {
                readHermesPages(
                    previous = previousScheduled,
                    loadingMore = loadingMoreScheduled,
                    scheduled = true,
                    archived = false,
                    profiles = profiles,
                    serial = serial,
                )
            }
            if (serial != hermesReadSerial || _state.value.showArchived != requestedArchivedMode) return
            hermesPagesProfile = profile
            hermesPagesArchived = requestedArchivedMode
            applyHermes(ordinary, scheduled, requestedArchivedMode)
            val rows = _state.value.sessions
            runSuspendCatching { repository.cacheSessionSummaries(rows) }
            reconcileUnread(
                visible = rows.filter { it.archived != true },
                all = rows,
                returnedFromIds = returnedFromIds,
            )
            startHermesRosterRead(profiles)
            startHermesStatusPolling()
            readHermesSetup()
            if (_state.value.statusFilter == HermesSessionStatusFilter.Draft) refreshDraftKeys()
            scheduleRemoteSearch(
                query = _state.value.searchQuery.normalizedSearchQuery(),
                delayMillis = 0L,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            if (serial != hermesReadSerial) return
            clearHermesBackgroundWork()
            val shouldRevertCachedPreview = cachedPreview?.let { preview -> _state.value.sessions == preview.sessions } == true
            _state.update {
                it.copy(
                    sessions = if (shouldRevertCachedPreview) snapshot.sessions else it.sessions,
                    archivedCount = if (shouldRevertCachedPreview) snapshot.archivedCount else it.archivedCount,
                    isLoading = false,
                    isViewingCachedData = false,
                    error = error.userMessage(),
                )
            }
        } finally {
            if (serial == hermesReadSerial) {
                _state.update {
                    it.copy(
                        isLoading = false,
                        isLoadingMoreSessions = false,
                        isLoadingMoreScheduledSessions = false,
                    )
                }
            }
        }
        projects.await().onSuccess { loadedProjects ->
            if (_state.value.showArchived == requestedArchivedMode) {
                _state.update { it.copy(projects = loadedProjects) }
            }
        }
    }

    /**
     * Reads one ordered page chain of a Hermes host's list (iOS `readHermesPages`,
     * `SessionListViewModel.swift:2018-2042`). A refresh re-reads the pages held so far, plus the
     * page a "Load more" in flight is reading, so a concurrent Load more never loses its depth.
     */
    private suspend fun readHermesPages(
        previous: HermesProfilePages,
        loadingMore: Boolean,
        scheduled: Boolean,
        archived: Boolean,
        profiles: List<String>,
        serial: Long,
    ): HermesProfilePages {
        var pages = HermesProfilePages(defaultArchived = archived)
        val pageSize = HERMES_SESSION_PAGE_SIZE
        for (profile in profiles) {
            val wanted = maxOf(previous[profile].nextOffset + (if (loadingMore) pageSize else 0), pageSize)
            while (pages[profile].hasMore && pages[profile].nextOffset < wanted) {
                if (serial != hermesReadSerial) return pages
                val offset = pages[profile].nextOffset
                val page = repository.loadHermesSessionPage(
                    profile = profile,
                    offset = offset,
                    archived = archived,
                    scheduled = scheduled,
                )
                if (serial != hermesReadSerial) return pages
                pages = pages.withProfile(profile, pages[profile].append(page))
            }
        }
        return pages
    }

    /**
     * Reads the next page of a Hermes host's ordinary list, one page per listed Profile with
     * more (iOS `loadMoreHermesSessions`, `SessionListViewModel.swift:1883-1900`).
     */
    fun loadMoreSessions() {
        if (!isHermesHost) return
        val snapshot = _state.value
        if (!snapshot.hasMoreSessions || snapshot.isLoadingMoreSessions) return
        viewModelScope.launch {
            val serial = hermesReadSerial
            _state.update { it.copy(isLoadingMoreSessions = true, error = null) }
            try {
                val profile = resolveHermesListProfile() ?: return@launch
                var pages = hermesPages
                for (listed in hermesListedProfiles(profile)) {
                    if (!pages[listed].hasMore) continue
                    val page = repository.loadHermesSessionPage(
                        profile = listed,
                        offset = pages[listed].nextOffset,
                        archived = snapshot.showArchived,
                        scheduled = false,
                    )
                    if (serial != hermesReadSerial) return@launch
                    pages = pages.withProfile(listed, pages[listed].append(page))
                }
                if (serial != hermesReadSerial) return@launch
                applyHermes(pages, hermesScheduledPages, snapshot.showArchived)
                runSuspendCatching { repository.cacheSessionSummaries(_state.value.sessions) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                if (serial == hermesReadSerial) {
                    _state.update { it.copy(error = error.userMessage()) }
                }
            } finally {
                if (serial == hermesReadSerial) {
                    _state.update { it.copy(isLoadingMoreSessions = false) }
                }
            }
        }
    }

    /**
     * Reads the next page of a Hermes host's scheduled (cron) sessions, as [loadMoreSessions]
     * does the ordinary ones (iOS `loadMoreHermesScheduledSessions`,
     * `SessionListViewModel.swift:1905-1926`).
     */
    fun loadMoreScheduledSessions() {
        if (!isHermesHost) return
        val snapshot = _state.value
        if (!snapshot.hasMoreScheduledSessions || snapshot.isLoadingMoreScheduledSessions) return
        viewModelScope.launch {
            val serial = hermesReadSerial
            _state.update { it.copy(isLoadingMoreScheduledSessions = true, error = null) }
            try {
                val profile = resolveHermesListProfile() ?: return@launch
                var pages = hermesScheduledPages
                for (listed in hermesListedProfiles(profile)) {
                    if (!pages[listed].hasMore) continue
                    val page = repository.loadHermesSessionPage(
                        profile = listed,
                        offset = pages[listed].nextOffset,
                        archived = false,
                        scheduled = true,
                    )
                    if (serial != hermesReadSerial) return@launch
                    pages = pages.withProfile(listed, pages[listed].append(page))
                }
                if (serial != hermesReadSerial) return@launch
                applyHermesScheduled(pages)
                runSuspendCatching { repository.cacheSessionSummaries(_state.value.sessions) }
                _state.update { it.copy(error = null) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                if (serial == hermesReadSerial) {
                    _state.update { it.copy(error = error.userMessage()) }
                }
            } finally {
                if (serial == hermesReadSerial) {
                    _state.update { it.copy(isLoadingMoreScheduledSessions = false) }
                }
            }
        }
    }

    private fun applyHermes(
        pages: HermesProfilePages,
        scheduledPages: HermesProfilePages,
        archivedMode: Boolean,
    ) {
        hermesPages = pages
        if (!archivedMode) hermesScheduledPages = scheduledPages
        val rows = hermesRows(pages) + if (archivedMode) emptyList() else hermesRows(scheduledPages)
        val settled = hermesUnreadSettledAt.filterValues { it <= hermesReadSerial }.keys
        if (settled.isNotEmpty()) {
            settled.forEach(hermesUnreadSettledAt::remove)
        }
        _state.update { state ->
            state.copy(
                sessions = rows,
                hasMoreSessions = pages.hasMore,
                hasMoreScheduledSessions = if (archivedMode) false else scheduledPages.hasMore,
                hermesScheduledTotal = if (archivedMode) state.hermesScheduledTotal else scheduledPages.totalCount,
                archivedCount = if (archivedMode) pages.totalCount else state.archivedCount,
                isViewingCachedData = false,
                error = null,
                hermesUnreadOverrides = if (settled.isEmpty()) state.hermesUnreadOverrides else state.hermesUnreadOverrides - settled,
            )
        }
    }

    private fun applyHermesScheduled(pages: HermesProfilePages) {
        hermesScheduledPages = pages
        val rows = hermesRows(hermesPages) + hermesRows(pages)
        _state.update { state ->
            state.copy(
                sessions = rows,
                hasMoreScheduledSessions = pages.hasMore,
                hermesScheduledTotal = pages.totalCount,
                error = null,
            )
        }
    }

    private fun hermesRows(pages: HermesProfilePages): List<SessionSummary> =
        pages.rows.map { (profile, row) -> row.summary(profile) }

    /** The Profiles a Hermes list reads: the picked one, or every listed one for All Profiles. */
    private fun hermesListedProfiles(profile: String): List<String> {
        val snapshot = _state.value
        if (!snapshot.showsAllProfiles) return listOf(profile)
        val listed = snapshot.profileOptions.mapNotNull { it.name?.takeIf(String::isNotBlank) }
        return listed.ifEmpty { listOf(profile) }
    }

    /**
     * The Profile the host list shows: the Profile the user chose (iOS `hermesProfile`), else
     * the active one, or the host's roster answer when the list opened before `refreshProfiles`
     * landed (iOS `resolveHermesProfile` / `profilesActive`).
     */
    private suspend fun resolveHermesListProfile(): String? {
        val chosen = chosenHermesProfile()
        if (chosen != null) {
            if (_state.value.activeProfileName != chosen) {
                _state.update { it.copy(activeProfileName = chosen) }
            }
            return chosen
        }
        _state.value.activeProfileName?.takeIf { it.isNotBlank() }?.let { return it }
        val response = runSuspendCatching { panelsRepository.profiles() }.getOrNull() ?: return null
        val profiles = response.profiles.orEmpty()
        val active = response.active?.takeIf { it.isNotBlank() }
            ?: profiles.firstOrNull { it.isActive == true }?.name?.takeIf { it.isNotBlank() }
            ?: hermesHostActiveProfile(profiles)
            ?: profiles.firstOrNull { it.isDefault == true }?.name?.takeIf { it.isNotBlank() }
            ?: profiles.firstOrNull()?.name?.takeIf { it.isNotBlank() }
        _state.update {
            it.copy(
                profileOptions = profiles,
                activeProfileName = active ?: it.activeProfileName,
                isSingleProfileMode = response.singleProfileMode == true,
            )
        }
        return active
    }

    /**
     * The host's active Profile when the roster carries no active mark of its own (`/api/profiles`
     * on hermes-agent 1.0.6 names only `is_default`): `GET /api/profiles/active` -> `current`
     * (iOS `HermesProfilePreference.starting` -> `wire.currentProfile()`). Null when the host
     * cannot say, or names a Profile the roster does not list.
     */
    private suspend fun hermesHostActiveProfile(profiles: List<ProfileSummary>): String? {
        if (!isHermesHost) return null
        val name = runSuspendCatching { repository.hermesActiveProfileName() }.getOrNull() ?: return null
        if (profiles.isNotEmpty() && profiles.none { it.name?.trim() == name }) return null
        return name
    }

    /**
     * The Profile the user chose for this server, else the saved preference (iOS
     * `HermesProfilePreference`). Null means no choice: the host's active Profile is the scope.
     */
    private suspend fun chosenHermesProfile(): String? {
        val chosen = chosenHermesProfile
            ?: runSuspendCatching { localSettingsRepository.hermesSelectedProfile(serverId).first() }
                .getOrNull()
                ?.trim()
                ?.takeIf { it.isNotBlank() }
        chosenHermesProfile = chosen
        return chosen
    }

    private fun persistHermesProfile(profile: String?) {
        chosenHermesProfile = profile?.trim()?.takeIf { it.isNotBlank() }
        viewModelScope.launch { localSettingsRepository.saveHermesSelectedProfile(serverId, chosenHermesProfile) }
    }

    private fun persistHermesShowsAllProfiles(showsAll: Boolean) {
        viewModelScope.launch { localSettingsRepository.saveHermesShowsAllProfiles(serverId, showsAll) }
    }

    fun refreshAll() {
        refresh()
        refreshProfiles()
    }

    /**
     * Re-probes the rows the host still reports running and keeps
     * [SessionListUiState.attentionStates] current (iOS `refreshAttentionStates`,
     * `SessionListViewModel.swift:803`).
     *
     * Only a running row is asked, because attention means nothing for a settled one: its
     * relative time returns. This costs one read per row, so the screen calls it after a load
     * and every few seconds while a run is on screen, never for a cached list.
     *
     * A Hermes host's rows never carry a stream flag: its states come from
     * `session.active_list` ([startHermesStatusPolling]), so this REST probe must not clear them.
     */
    suspend fun refreshAttentionStates() {
        if (isHermesHost) return
        attentionProbeMutex.withLock {
            val snapshot = _state.value
            if (snapshot.isViewingCachedData) return@withLock
            val streaming = snapshot.sessions.filter { it.isActiveStreaming }
            if (streaming.isEmpty()) {
                _state.update { current ->
                    if (current.attentionStates.isEmpty()) current else current.copy(attentionStates = emptyMap())
                }
                publishNeedingYou()
                return@withLock
            }
            val probes = coroutineScope {
                streaming.mapNotNull { session ->
                    val sessionId = session.sessionId?.takeIf { it.isNotBlank() }
                        ?: return@mapNotNull null
                    async {
                        AttentionProbeResult(
                            sessionId = sessionId,
                            hasPendingApproval = pendingProbe { repository.approvalPending(sessionId) }
                                ?.pending?.isEmpty == false,
                            hasPendingClarification = pendingProbe { repository.clarificationPending(sessionId) }
                                ?.pending?.isEmpty == false,
                        )
                    }
                }.awaitAll()
            }
            _state.update { current ->
                val merged = mergeAttentionStates(streaming, current.attentionStates, probes)
                if (merged == current.attentionStates) current else current.copy(attentionStates = merged)
            }
            publishNeedingYou()
        }
    }

    /**
     * A chat now covers the compact list: keep `session.active_list` polling while another
     * listed chat has a state, so a "<chat> needs you" banner can name it (iOS
     * `SessionListViewModel.coverHermes(byChat:)`, #1874).
     */
    fun coverHermes(byChat: Set<String>) {
        if (!isHermesHost) return
        val wasCovering = coveredChatKeys != null
        coveredChatKeys = byChat
        publishNeedingYou()
        if (!wasCovering || coverPollJob?.isActive != true) startHermesStatusPolling()
    }

    /** Returning to the covered chat reads active statuses again (iOS `resumeCoveredHermes`). */
    fun resumeCoveredHermes(byChat: Set<String>) {
        if (!isHermesHost) return
        coveredChatKeys = byChat
        publishNeedingYou()
        startHermesStatusPolling()
    }

    /**
     * The chat closed: no banner and no covered chat remain, but a listed row that is still
     * working keeps its status read going (iOS `hermesKeepsReadingStatus` with no covering chat).
     */
    fun clearCoveredHermes() {
        coveredChatKeys = null
        coverPollJob?.cancel()
        coverPollJob = null
        hermesStatusSerial += 1
        _sessionNeedingYou.value = null
        if (isHermesHost && _state.value.attentionStates.isNotEmpty()) startHermesStatusPolling()
    }

    /** The other listed chat waiting for the user, or null when none is (iOS `sessionNeedingYou`). */
    fun sessionNeedingYou(excluding: Set<String>): SessionSummary? =
        needsYouSession(_state.value.sessions, _state.value.attentionStates, excluding)

    private fun publishNeedingYou() {
        val covering = coveredChatKeys
        val next = if (covering == null) null else sessionNeedingYou(covering)
        if (_sessionNeedingYou.value != next) _sessionNeedingYou.value = next
    }

    /**
     * Reads the host's live statuses now and keeps polling while a listed row has a state
     * (iOS `startHermesStatusRead` / `readHermesStatuses`, `SessionListViewModel.swift:2264`).
     * A list read starts it even with no chat covering the list (#553), so a live run shows the
     * Working badge and the Working filter finds it, as on a webui host.
     */
    private fun startHermesStatusPolling() {
        coverPollJob?.cancel()
        coverPollJob = null
        if (!isHermesHost || sessionActivity == null || !hermesReadsStatus) return
        coverPollJob = viewModelScope.launch {
            while (true) {
                refreshCoveredAttention()
                if (!hermesKeepsReadingStatus()) break
                delay(CoverPollIntervalMillis)
            }
        }
    }

    private fun hermesKeepsReadingStatus(): Boolean {
        val attention = _state.value.attentionStates
        if (attention.isEmpty()) return false
        val covering = coveredChatKeys ?: return true
        return _state.value.sessions.any { session ->
            val id = session.sessionId?.takeIf { it.isNotBlank() } ?: return@any false
            attention[id] != null && !session.isChatIn(covering) && session.archived != true
        }
    }

    private suspend fun refreshCoveredAttention() {
        val snapshot = _state.value
        val listed = snapshot.sessions.mapNotNull { it.sessionId?.takeIf(String::isNotBlank) }.toSet()
        val activity = sessionActivity
        if (activity == null) {
            // No gateway: keep the REST probe path, which can still lift streaming rows.
            refreshAttentionStates()
            return
        }
        hermesStatusSerial += 1
        val serial = hermesStatusSerial
        val result = runSuspendCatching { activity.read() }.getOrNull()
        if (serial != hermesStatusSerial) return
        when (result) {
            is HermesSessionActivityResult.Ready -> {
                val states = LinkedHashMap<String, SessionRowAttentionState>()
                result.states.forEach { (key, status) ->
                    if (key !in listed) return@forEach
                    states[key] = when (status) {
                        HermesLiveStatus.Working -> SessionRowAttentionState.Working
                        HermesLiveStatus.Waiting -> SessionRowAttentionState.Input
                    }
                }
                if (hermesReadsApprovals && result.waiting.isNotEmpty()) {
                    val pending = coroutineScope {
                        result.waiting.mapNotNull { waiting ->
                            if (waiting.sessionKey !in listed) return@mapNotNull null
                            async {
                                val approval = pendingProbe { repository.approvalPending(waiting.sessionKey) }
                                    ?.pending?.isEmpty == false
                                waiting.sessionKey to (approval == true)
                            }
                        }.awaitAll()
                    }
                    pending.forEach { (key, isApproval) ->
                        states[key] = if (isApproval) SessionRowAttentionState.Approval else SessionRowAttentionState.Input
                    }
                }
                _state.update { current ->
                    if (current.attentionStates == states) current else current.copy(attentionStates = states)
                }
            }

            HermesSessionActivityResult.Unsupported -> {
                hermesReadsStatus = false
                _state.update { current ->
                    if (current.attentionStates.isEmpty()) current else current.copy(attentionStates = emptyMap())
                }
            }

            HermesSessionActivityResult.Failed, null -> Unit
        }
        publishNeedingYou()
    }

    /**
     * One probe's answer, or `null` when the read failed. A failure is not evidence that
     * nothing is pending, so [mergeAttentionStates] keeps the last known state.
     */
    private suspend inline fun <T> pendingProbe(read: suspend () -> T): T? =
        runSuspendCatching { read() }.getOrNull()

    /**
     * Replaces any roster read in flight with one `subagent.roster` per listed Profile, all at
     * once (#1766, iOS `startHermesRosterRead`). Only a list read starts it, never the busy
     * re-read or a timer.
     */
    private fun startHermesRosterRead(profiles: List<String>) {
        val source = sessionRoster
        hermesRosterJob?.cancel()
        hermesRosterJob = null
        if (source == null || !hermesReadsRoster || !isHermesHost || profiles.isEmpty()) {
            setHermesBackgroundWork(emptySet())
            return
        }
        hermesRosterSerial += 1
        val serial = hermesRosterSerial
        hermesRosterJob = viewModelScope.launch {
            val ids = mutableSetOf<String>()
            var allFailed = false
            for (profile in profiles) {
                when (val result = runSuspendCatching { source.read(profile) }.getOrNull()) {
                    is HermesRosterResult.Ready -> ids += result.workingSessionIds
                    HermesRosterResult.Unsupported -> {
                        hermesReadsRoster = false
                        return@launch
                    }
                    HermesRosterResult.Failed, null -> {
                        allFailed = true
                        break
                    }
                }
            }
            if (serial != hermesRosterSerial) return@launch
            hermesRosterJob = null
            setHermesBackgroundWork(if (allFailed) emptySet() else ids)
        }
    }

    /**
     * Asks `setup.status` for the list's current Profile (#1893, iOS `readHermesSetup`): a
     * host that says `provider_configured: false` shows the provider banner. A missing field,
     * a failure or `-32601` shows nothing; `-32601` stops reads for this socket.
     */
    fun readHermesSetup() {
        val source = hostSetup ?: return
        if (!hermesReadsSetup || !isHermesHost) return
        val profile = _state.value.activeProfileName?.takeIf { it.isNotBlank() } ?: return
        hermesSetupJob?.cancel()
        val serial = ++hermesSetupSerial
        hermesSetupJob = viewModelScope.launch {
            val result = runSuspendCatching { source.read(profile) }.getOrNull()
            if (serial != hermesSetupSerial || _state.value.activeProfileName != profile) return@launch
            hermesSetupJob = null
            if (result is HermesHostSetupResult.Unsupported) hermesReadsSetup = false
            val missing = if (result is HermesHostSetupResult.Ready && result.providerConfigured == false) {
                profile
            } else {
                null
            }
            _state.update { current ->
                if (current.providerMissingProfile == missing) current else current.copy(providerMissingProfile = missing)
            }
        }
    }

    /** Drops the roster's marks and any read still out, which would describe another Profile. */
    private fun clearHermesBackgroundWork() {
        hermesRosterJob?.cancel()
        hermesRosterJob = null
        hermesRosterSerial += 1
        setHermesBackgroundWork(emptySet())
    }

    private fun setHermesBackgroundWork(ids: Set<String>) {
        _state.update { state ->
            if (state.hermesBackgroundWork == ids) state else state.copy(hermesBackgroundWork = ids)
        }
    }

    /**
     * Picks one status filter, or goes back to All when the picked one is already active
     * (#1767, iOS `pickStatus`). The Draft choice re-reads the local draft index.
     */
    fun selectStatusFilter(filter: HermesSessionStatusFilter) {
        val next = if (_state.value.statusFilter == filter) HermesSessionStatusFilter.All else filter
        _state.update { it.copy(statusFilter = next) }
        if (next == HermesSessionStatusFilter.Draft) refreshDraftKeys()
    }

    /** Re-reads which sessions have an unsent local draft while Draft is picked. */
    fun refreshDraftKeys() {
        val lookup = draftLookup ?: return
        val keys = lookup.draftSessionIds(serverId)
        _state.update { state -> if (state.draftKeys == keys) state else state.copy(draftKeys = keys) }
    }

    /**
     * Marks each unread row of the list's scope read on the host through the same write as a
     * single row's Mark as Read, four at a time, and reports how many the host took (#1767,
     * iOS `markAllHermesRead`). A refused write shows its row unread again.
     */
    fun markAllRead() {
        if (_state.value.isMarkingAllRead) return
        val rows = _state.value.unreadRowsInScope(_state.value.selectedProjectId)
            .filter { it.hermes != null && it.sessionId?.isNotBlank() == true }
        if (rows.isEmpty()) return
        _state.update { it.copy(isMarkingAllRead = true) }
        viewModelScope.launch {
            var confirmed = 0
            try {
                for (chunk in rows.chunked(4)) {
                    val results = coroutineScope {
                        chunk.map { row -> async { writeHermesUnread(row, false) } }.awaitAll()
                    }
                    confirmed += results.count { it }
                }
            } finally {
                _state.update { it.copy(isMarkingAllRead = false) }
            }
            if (confirmed > 0) eventChannel.send(SessionListEvent.MarkAllReadDone(confirmed))
        }
    }

    /**
     * One host read/unread write, optimistically shown ahead of the host's reply (#1767, iOS
     * `setHermesUnread`). A refused write drops the override, so the host's mark shows again.
     * Nothing while cached: the socket may be up before the host's rows are in.
     */
    private suspend fun writeHermesUnread(session: SessionSummary, unread: Boolean): Boolean {
        if (_state.value.isViewingCachedData) return false
        val key = session.sessionId?.takeIf { it.isNotBlank() } ?: return false
        val profile = session.profile?.takeIf { it.isNotBlank() }
            ?: _state.value.activeProfileName?.takeIf { it.isNotBlank() }
            ?: return false
        _state.update { state ->
            state.copy(hermesUnreadOverrides = state.hermesUnreadOverrides + (key to unread))
        }
        return runSuspendCatching {
            repository.setHermesSessionUnread(profile, key, unread, session.fenceRevision)
        }.fold(
            onSuccess = {
                hermesUnreadSettledAt[key] = hermesReadSerial + 1
                true
            },
            onFailure = { error ->
                if (error is CancellationException) throw error
                _state.update { state ->
                    if (state.hermesUnreadOverrides[key] == unread) {
                        state.copy(hermesUnreadOverrides = state.hermesUnreadOverrides - key)
                    } else {
                        state
                    }
                }
                false
            },
        )
    }

    /**
     * The list's host socket announced a change (#1885): `sessions.changed` reloads the rows
     * quietly, `projects.changed` re-reads the lanes when one Profile is shown. Events from a
     * feed for another server never reach this ViewModel.
     */
    fun onHermesHostChange(eventType: String) {
        if (!isHermesHost) return
        when (eventType) {
            "sessions.changed" -> refresh(clearNotice = false)
            "projects.changed" -> if (!_state.value.showsAllProfiles) refreshProjectLanes()
        }
    }

    fun refreshAllOnVisible() {
        if (hasEnteredComposition) {
            // Re-entering the sessions destination means the chat the user was in has closed.
            noteReturnFromViewing()
            refreshAll()
        } else {
            hasEnteredComposition = true
        }
    }

    fun updateSearchQuery(value: String) {
        val boundedValue = SavedStatePolicy.boundedInput(value, SavedStatePolicy.MaximumSearchCharacters)
        val query = boundedValue.normalizedSearchQuery()
        remoteSearchJob?.cancel()
        _state.update {
            it.copy(
                searchQuery = boundedValue,
                remoteSearchQuery = query.takeIf(String::isNotEmpty),
                remoteContentSearchSessionIds = emptyList(),
                remoteContentSearchExcerpts = emptyMap(),
                hermesSearchSnippets = emptyMap(),
                hermesSearchRows = emptyList(),
                isSearchingRemoteSessions = false,
                searchError = null,
            )
        }
        scheduleRemoteSearch(query, REMOTE_SEARCH_DEBOUNCE_MILLIS)
    }

    fun searchNow() {
        val query = _state.value.searchQuery.normalizedSearchQuery()
        remoteSearchJob?.cancel()
        _state.update {
            it.copy(
                remoteSearchQuery = query.takeIf(String::isNotEmpty),
                remoteContentSearchSessionIds = emptyList(),
                remoteContentSearchExcerpts = emptyMap(),
                hermesSearchSnippets = emptyMap(),
                hermesSearchRows = emptyList(),
                isSearchingRemoteSessions = false,
                searchError = null,
            )
        }
        scheduleRemoteSearch(query, delayMillis = 0L)
    }

    fun clearSearch() {
        remoteSearchJob?.cancel()
        _state.update {
            it.copy(
                searchQuery = "",
                remoteSearchQuery = null,
                remoteContentSearchSessionIds = emptyList(),
                remoteContentSearchExcerpts = emptyMap(),
                hermesSearchSnippets = emptyMap(),
                hermesSearchRows = emptyList(),
                isSearchingRemoteSessions = false,
                searchError = null,
            )
        }
    }

    fun toggleArchived() {
        remoteSearchJob?.cancel()
        _state.update {
            it.copy(
                showArchived = !it.showArchived,
                selectedProjectId = null,
                searchQuery = "",
                remoteSearchQuery = null,
                remoteContentSearchSessionIds = emptyList(),
                remoteContentSearchExcerpts = emptyMap(),
                hermesSearchSnippets = emptyMap(),
                hermesSearchRows = emptyList(),
                isSearchingRemoteSessions = false,
                searchError = null,
            )
        }
        refresh()
    }

    fun refreshProfiles() {
        profilesJob?.cancel()
        val generation = ++profilesGeneration
        profilesJob = viewModelScope.launch {
            _state.update {
                val started = BotInboxLinkPolicy.afterStart(
                    BotInboxLinkState(
                        link = it.botLink,
                        errorMessage = it.profileError,
                        routeAdvice = it.botRouteAdvice,
                        needsSignIn = it.botNeedsSignIn,
                        needsAddress = it.botNeedsAddress,
                        isReconnecting = it.botIsReconnecting,
                    ),
                )
                it.copy(
                    isLoadingProfiles = true,
                    profileError = started.errorMessage,
                    botLink = started.link,
                    botNeedsSignIn = started.needsSignIn,
                    botNeedsAddress = started.needsAddress,
                    botIsReconnecting = started.isReconnecting,
                )
            }
            runSuspendCatching { panelsRepository.profiles() }
                .onSuccess { response ->
                    if (generation != profilesGeneration) return@onSuccess
                    val previous = _state.value.profileOptions
                        .mapNotNull { it.name?.takeIf(String::isNotBlank) }
                        .toSet()
                    val fresh = response.profiles.orEmpty()
                    val present = fresh.mapNotNull { it.name?.takeIf(String::isNotBlank) }.toSet()
                    for (departed in previous - present) {
                        runSuspendCatching { repository.removeCachedProfile(departed) }
                    }
                    val nextActive = if (isHermesHost) {
                        val chosen = chosenHermesProfile()?.takeIf { saved ->
                            present.isEmpty() || saved in present
                        }
                        if (chosen == null && chosenHermesProfile != null) {
                            // The saved Profile left the host's roster: forget it (iOS
                            // `HermesProfilePreference.resolve`), back to the host's active one.
                            persistHermesProfile(null)
                        }
                        val retained = _state.value.activeProfileName?.takeIf { current ->
                            current.isNotBlank() && (present.isEmpty() || current in present)
                        }
                        val hostActive = response.active?.takeIf { it.isNotBlank() }
                            ?: fresh.firstOrNull { it.isActive == true }?.name?.takeIf { it.isNotBlank() }
                            ?: hermesHostActiveProfile(fresh)
                            ?: fresh.firstOrNull { it.isDefault == true }?.name?.takeIf { it.isNotBlank() }
                            ?: present.firstOrNull()
                        // The host's sticky active must not override the client-side scope the
                        // user picked (iOS `hermesProfile` / `hermesShowsAllProfiles`).
                        chosen ?: retained ?: hostActive
                    } else {
                        response.active
                    }
                    botRouteFailures = 0
                    botReconnectAttempt = 0
                    botReconnectJob?.cancel()
                    botReconnectJob = null
                    _state.update {
                        val live = BotInboxLinkPolicy.afterSuccess()
                        it.copy(
                            profileOptions = fresh,
                            activeProfileName = nextActive ?: it.activeProfileName,
                            isSingleProfileMode = response.singleProfileMode == true,
                            isLoadingProfiles = false,
                            profileError = live.errorMessage,
                            botLink = live.link,
                            botRouteAdvice = live.routeAdvice,
                            botNeedsSignIn = live.needsSignIn,
                            botNeedsAddress = live.needsAddress,
                            botIsReconnecting = live.isReconnecting,
                        )
                    }
                    // `canonical_session` is on the gateway rows only, so a Bots roster reads
                    // them over the socket (iOS `BotInbox.open` → `reload`). Rooms are the
                    // other half of that reload (`refreshRooms`).
                    if (_state.value.botModeEnabled) {
                        refreshBotChats()
                        refreshBotRooms()
                    }
                    refreshProjectLanes()
                }
                .onFailure { error ->
                    if (error is CancellationException || generation != profilesGeneration) return@onFailure
                    val current = _state.value
                    val failure = BotInboxLinkPolicy.failureOf(error)
                    val update = BotInboxLinkPolicy.afterFailure(
                        current = BotInboxLinkState(
                            link = current.botLink,
                            errorMessage = current.profileError,
                            routeAdvice = current.botRouteAdvice,
                            needsSignIn = current.botNeedsSignIn,
                            needsAddress = current.botNeedsAddress,
                            isReconnecting = current.botIsReconnecting,
                        ),
                        failure = failure,
                        hasRows = current.profileOptions.isNotEmpty(),
                        address = serverId,
                        routeFailures = botRouteFailures,
                    )
                    botRouteFailures = update.routeFailures
                    val next = update.state
                    _state.update {
                        it.copy(
                            isLoadingProfiles = false,
                            profileError = next.errorMessage
                                ?: if (BotInboxLinkPolicy.isRetryable(failure)) null
                                else error.message ?: "Could not load profiles.",
                            botLink = next.link,
                            botRouteAdvice = next.routeAdvice,
                            botNeedsSignIn = next.needsSignIn,
                            botNeedsAddress = next.needsAddress,
                            botIsReconnecting = next.isReconnecting,
                            botLiveStatusesStale = if (next.isReconnecting && it.botLiveStatuses.isNotEmpty()) {
                                true
                            } else {
                                it.botLiveStatusesStale
                            },
                        )
                    }
                    if (BotInboxLinkPolicy.isRetryable(failure)) scheduleBotReconnect()
                }
        }
    }

    /**
     * Reads the host's gateway `profiles.list` canonical chats and overlays them on the REST
     * roster (#174). iOS reads the same rows when its inbox opens (`BotInbox.reload`); the REST
     * `/api/profiles` row never carries `canonical_session`, so without this every roster tap
     * would have to ask the host for the chat itself. A host that refuses the call, or a server
     * with no socket, leaves the roster as it is; a tap then reads `session.list{profile}` and
     * refuses if that names no chat (#205).
     *
     * This is also the roster read that seeds the seen marks (`BotSeen.seed`), because only these
     * rows carry `lastActiveAt`; iOS does the same in `reload` (`BotInbox.swift:669-675`).
     */
    fun refreshBotChats() {
        val source = botCanonicalSessions ?: return
        botCanonicalJob?.cancel()
        botCanonicalJob = viewModelScope.launch {
            // The latch names the bot the user is in, or just came back from; it is read before
            // the socket call because the roster's return effect may clear it while this read
            // is in flight, and this read is the one that owns the refreshed activity.
            val returnedFrom = _state.value.returnedFromBotId
            val canonical = runSuspendCatching { source.canonicalSessions() }
                .getOrNull()
                .orEmpty()
            if (canonical.isEmpty()) return@launch
            val rows = BotRoster.withCanonicalChats(_state.value.profileOptions, canonical)
            val current = _state.value.botSeen
            // A `lastActiveAt` this roster reports is new only when no mark exists yet, so a
            // mark the user has already read past is never pulled forward over their unread dot.
            val seen = BotSeen.seed(
                bots = BotRoster.fromProfiles(rows),
                watermarks = current,
                returnedFromId = returnedFrom,
            )
            _state.update { state ->
                state.copy(
                    profileOptions = rows,
                    botSeen = seen,
                    // iOS clears `returnedFrom` after the read; a bot opened since keeps its latch.
                    returnedFromBotId = state.returnedFromBotId.takeUnless { it == returnedFrom },
                )
            }
            if (seen != current) persistBotSeen(seen)
            // The live-status read keys on the canonical chats this read just landed (iOS
            // `reload` → `startLiveStatusRead`), so it starts again once they are known.
            refreshBotLiveStatuses()
        }
    }

    /**
     * Reads which bots are working or waiting right now (#566, iOS `BotInbox.readLiveStatuses`,
     * `BotInbox.swift:535-557`): `session.active_list`, mapped onto the roster by canonical chat
     * ([BotLiveStatuses.statuses]). Polls every [CoverPollIntervalMillis] while any bot still
     * carries a status, stops once none does, and stops asking a host that refuses the call with
     * -32601. A read that fails after a good one keeps the last statuses and marks them stale,
     * the "Last known: …" fallback iOS shows.
     */
    fun refreshBotLiveStatuses() {
        val source = sessionActivity ?: return
        botStatusJob?.cancel()
        botStatusJob = null
        if (!botReadsStatus) return
        botStatusJob = viewModelScope.launch {
            while (true) {
                val bots = BotRoster.fromProfiles(_state.value.profileOptions)
                val result = runSuspendCatching { source.read() }.getOrNull()
                when (result) {
                    is HermesSessionActivityResult.Ready -> {
                        val statuses = BotLiveStatuses.statuses(result.states, bots)
                        _state.update { current ->
                            if (current.botLiveStatuses == statuses && !current.botLiveStatusesStale) current
                            else current.copy(botLiveStatuses = statuses, botLiveStatusesStale = false)
                        }
                    }

                    HermesSessionActivityResult.Unsupported -> {
                        botReadsStatus = false
                        _state.update { it.copy(botLiveStatuses = emptyMap(), botLiveStatusesStale = false) }
                        return@launch
                    }

                    HermesSessionActivityResult.Failed, null -> _state.update { current ->
                        if (current.botLiveStatuses.isEmpty() || current.botLiveStatusesStale) current
                        else current.copy(botLiveStatusesStale = true)
                    }
                }
                if (_state.value.botLiveStatuses.isEmpty()) return@launch
                delay(CoverPollIntervalMillis)
            }
        }
    }

    /** The Bots screen closed: its live-status poll ends with it (iOS `statusPollTask`). */
    fun stopBotLiveStatuses() {
        botStatusJob?.cancel()
        botStatusJob = null
    }

    /**
     * The inbox's Reconnect button and backoff retries (iOS `BotInbox.reconnectNow` /
     * `BotReconnectSchedule`): a retryable roster failure schedules another read, backing off
     * through [BOT_RECONNECT_DELAYS_MS], and Reconnect starts one now.
     */
    fun reconnectBots() {
        botReconnectJob?.cancel()
        botReconnectJob = null
        botReconnectAttempt = 0
        refreshProfiles()
    }

    /** The Bots screen closed: its reconnect retries end with it. */
    fun stopBotReconnect() {
        botReconnectJob?.cancel()
        botReconnectJob = null
        botReconnectAttempt = 0
        botMessageSearchJob?.cancel()
        botMessageSearchJob = null
    }

    /**
     * The Bots search's message half (#566 S2, iOS `BotSearchView.searchMessages` /
     * `BotInbox.searchBotChats`, `BotSearchView.swift:249-270`, `BotInbox.swift:222-236`): after
     * a short debounce, search the rooms saved on this phone (`BotHistoryCache.search`, iOS
     * `:258-261`) and read the host's per-Profile session search for every bot, keeping only
     * each bot's own Bot Chat hit. An empty query clears every result; a non-Hermes host has no
     * `/api/sessions/search`, so only its saved rooms are searched.
     *
     * The saved-history filter follows iOS `searchableRoomIDs`: once the host has named its
     * room gate, only the rooms the roster still lists are searched; before that every saved
     * room of this server is.
     */
    fun searchBotMessages(query: String) {
        val trimmed = query.trim()
        botMessageSearchJob?.cancel()
        botMessageSearchJob = null
        if (trimmed.isEmpty()) {
            _state.update {
                it.copy(
                    botMessageHits = emptyList(), botMessageSearchError = null, isSearchingBotMessages = false,
                    botRoomMessageHits = emptyList(), botRoomMessageSearchError = false,
                    isSearchingRoomMessages = false,
                )
            }
            return
        }
        val history = botHistory
        if (!isHermesHost && history == null) {
            _state.update {
                it.copy(
                    botMessageHits = emptyList(), botMessageSearchError = null, isSearchingBotMessages = false,
                    botRoomMessageHits = emptyList(), botRoomMessageSearchError = false,
                    isSearchingRoomMessages = false,
                )
            }
            return
        }
        botMessageSearchJob = viewModelScope.launch {
            delay(BOT_MESSAGE_SEARCH_DEBOUNCE_MILLIS)
            _state.update {
                it.copy(
                    botMessageHits = emptyList(),
                    botMessageSearchError = null,
                    botRoomMessageHits = emptyList(),
                    botRoomMessageSearchError = false,
                    isSearchingBotMessages = isHermesHost,
                    isSearchingRoomMessages = history != null,
                )
            }
            if (history != null) {
                val roomIds = if (_state.value.botRoomCapabilities.enabled) {
                    _state.value.botRooms.map { it.id }.toSet().takeIf { it.isNotEmpty() }
                } else {
                    null
                }
                runSuspendCatching { history.search(trimmed, roomIds) }
                    .onSuccess { hits ->
                        _state.update {
                            it.copy(
                                botRoomMessageHits = hits,
                                botRoomMessageSearchError = false,
                                isSearchingRoomMessages = false,
                            )
                        }
                    }
                    .onFailure {
                        _state.update {
                            it.copy(
                                botRoomMessageHits = emptyList(),
                                botRoomMessageSearchError = true,
                                isSearchingRoomMessages = false,
                            )
                        }
                    }
            }
            if (!isHermesHost) {
                _state.update {
                    it.copy(botMessageHits = emptyList(), botMessageSearchError = null, isSearchingBotMessages = false)
                }
                return@launch
            }
            val bots = BotRoster.fromProfiles(_state.value.profileOptions)
            runSuspendCatching {
                BotSearch.searchChats(trimmed, bots) { profile ->
                    repository.searchHermesSessions(trimmed, profile)
                }
            }
                .onSuccess { hits ->
                    _state.update {
                        it.copy(botMessageHits = hits, botMessageSearchError = null, isSearchingBotMessages = false)
                    }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            botMessageHits = emptyList(),
                            botMessageSearchError = error.message
                                ?: "Connection lost. The bot may still be working. Reconnect to check its current conversation.",
                            isSearchingBotMessages = false,
                        )
                    }
                }
        }
    }

    private fun scheduleBotReconnect() {
        if (botReconnectJob?.isActive == true) return
        val delayMillis = BOT_RECONNECT_DELAYS_MS[botReconnectAttempt.coerceAtMost(BOT_RECONNECT_DELAYS_MS.lastIndex)]
        botReconnectAttempt += 1
        botReconnectJob = viewModelScope.launch {
            delay(delayMillis)
            botReconnectJob = null
            refreshProfiles()
        }
    }

    /**
     * Reads the host's group rooms (#225 S1): `groups.capabilities`, then `groups.list` on the same
     * socket, exactly the pair iOS `BotInbox.refreshRooms` runs beside its roster. A host that
     * disables the gate, or one with no socket, leaves the roster with no rooms.
     *
     * A read that never landed keeps the last rooms on screen rather than claiming the host has
     * none: the roster is a Bots list first, and a failed room read must not blank the bots either.
     */
    fun refreshBotRooms() {
        val source = botRooms ?: return
        botRoomsJob?.cancel()
        botRoomsJob = viewModelScope.launch {
            val read = runSuspendCatching { source.read() }.getOrNull() ?: return@launch
            _state.update { state ->
                state.copy(
                    botRooms = read.rooms,
                    botRoomCapabilities = read.capabilities,
                )
            }
        }
    }

    /**
     * Replaces the roster's rooms from a create attempt's reconcile read (iOS
     * `inbox.reconcileRooms`, #390): the list the host answered when an uncertain create was
     * checked, so the roster shows the room it made, or none it did not.
     */
    fun reconcileBotRooms(rooms: List<BotGroupRoom>) {
        _state.update { it.copy(botRooms = rooms) }
    }

    /**
     * Reads the active Profile's project lanes over the host socket (#1052) and replaces the
     * REST projects with them, so each lane carries its host folder. Runs beside the profiles
     * read, as iOS reads its lanes when the list opens. A read that never landed keeps the
     * projects already on screen — a failed lane read must not blank the lanes, and without
     * folders New Session simply starts in the Profile's default folder.
     */
    fun refreshProjectLanes() {
        val source = projectLanes ?: return
        val profile = _state.value.activeProfileName?.takeIf { it.isNotBlank() } ?: return
        projectLanesJob?.cancel()
        projectLanesJob = viewModelScope.launch {
            val tree = runSuspendCatching { source.read(profile) }.getOrNull() ?: return@launch
            // A newer profile switch replaced the lanes this read started for; drop the stale one.
            if (_state.value.activeProfileName != profile) return@launch
            _state.update { it.copy(projects = tree.projects) }
        }
    }

    /**
     * Places the named sections in [ids] order on this phone only (iOS
     * `BotInbox.setSectionOrder`): sections not in [ids], including ones Desktop adds later,
     * follow A–Z after them. No-op when the placement already matches.
     */
    fun setBotSectionOrder(ids: List<String>) {
        if (ids == _state.value.botSectionOrder) return
        _state.update { it.copy(botSectionOrder = ids) }
        viewModelScope.launch { localSettingsRepository.saveBotSectionOrder(serverId, ids) }
    }

    /**
     * Saves a drag in "Reorder Sections…", given the sheet's ids in their new order (iOS
     * `BotInbox.placeReorderableSections`): a placed section the sheet leaves out
     * (pinned-only for now) keeps its slot, so its placement survives until the list can
     * head it again.
     */
    fun placeReorderableBotSections(listedIds: List<String>) {
        val bots = BotRoster.fromProfiles(_state.value.profileOptions)
        setBotSectionOrder(
            BotRosterLayout.placeReorderableSections(
                bots = bots,
                listedIds = listedIds,
                placed = _state.value.botSectionOrder,
            ),
        )
    }

    /** Back to A–Z: forgets every placement for this server (iOS `resetSectionOrder`). */
    fun resetBotSectionOrder() = setBotSectionOrder(emptyList())

    fun switchProfile(profile: ProfileSummary) {
        val profileName = profile.name?.takeIf { it.isNotBlank() } ?: return
        if (isHermesHost) {
            switchHermesProfile(profile, profileName)
            return
        }
        if (profileName == _state.value.activeProfileName) return
        if (_state.value.isSwitchingProfile || _state.value.isMutating) return
        profilesJob?.cancel()
        profilesGeneration += 1
        _state.update {
            it.copy(
                isSwitchingProfile = true,
                isLoadingProfiles = false,
                profileError = null,
                notice = null,
                error = null,
            )
        }
        viewModelScope.launch {
            runSuspendCatching { panelsRepository.switchProfile(profileName) }
                .onSuccess { response ->
                    val error = response.error
                    if (error == null) {
                        remoteSearchJob?.cancel()
                        clearHermesBackgroundWork()
                        hermesUnreadSettledAt.clear()
                        _state.update {
                            it.copy(
                                sessions = emptyList(),
                                projects = emptyList(),
                                archivedCount = null,
                                activeProfileName = profileName,
                                isSwitchingProfile = false,
                                isViewingCachedData = false,
                                remoteSearchQuery = null,
                                remoteContentSearchSessionIds = emptyList(),
                                remoteContentSearchExcerpts = emptyMap(),
                                isSearchingRemoteSessions = false,
                                searchError = null,
                                statusFilter = HermesSessionStatusFilter.All,
                                draftKeys = emptySet(),
                                hermesUnreadOverrides = emptyMap(),
                                notice = "Profile set to ${profile.displayName?.takeIf { name -> name.isNotBlank() } ?: profileName}.",
                            )
                        }
                        refresh(clearNotice = false)
                        refreshProfiles()
                    } else {
                        _state.update { it.copy(isSwitchingProfile = false, profileError = error) }
                    }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            isSwitchingProfile = false,
                            profileError = error.message ?: "Could not switch profile.",
                        )
                    }
                }
        }
    }

    /**
     * Picks a Hermes Profile on the client only (iOS `selectHermesProfile`,
     * `SessionListViewModel.swift:1797-1803`): the host's `/api/profile/switch` does not exist
     * on hermes-agent, so the choice is persisted for this server and the list reloads for it.
     */
    private fun switchHermesProfile(profile: ProfileSummary, profileName: String) {
        if (profileName == _state.value.activeProfileName && !_state.value.showsAllProfiles) return
        if (_state.value.isSwitchingProfile || _state.value.isMutating) return
        profilesJob?.cancel()
        profilesGeneration += 1
        persistHermesProfile(profileName)
        persistHermesShowsAllProfiles(false)
        resetHermesScope(
            activeProfileName = profileName,
            showsAllProfiles = false,
            notice = "Profile set to ${profile.displayName?.takeIf { name -> name.isNotBlank() } ?: profileName}.",
        )
        refresh(clearNotice = false)
    }

    /**
     * Shows every Hermes Profile's sessions at once (iOS `showAllHermesProfiles`,
     * `SessionListViewModel.swift:1805-1811`): a client-side scope, persisted per server.
     */
    fun showAllHermesProfiles() {
        if (!isHermesHost) return
        if (_state.value.isSwitchingProfile || _state.value.isMutating || _state.value.showsAllProfiles) return
        persistHermesShowsAllProfiles(true)
        resetHermesScope(
            activeProfileName = _state.value.activeProfileName?.takeIf { it.isNotBlank() } ?: chosenHermesProfile,
            showsAllProfiles = true,
            notice = null,
        )
        refresh(clearNotice = false)
    }

    /**
     * Clears the Hermes-host list state for a new client-side Profile scope (iOS
     * `showHermesProfile`, `SessionListViewModel.swift:2093-2111`): pages, rows, projects,
     * search matches and background work belong to the old scope, so none of them carry over.
     */
    private fun resetHermesScope(
        activeProfileName: String?,
        showsAllProfiles: Boolean,
        notice: String?,
    ) {
        remoteSearchJob?.cancel()
        clearHermesBackgroundWork()
        hermesUnreadSettledAt.clear()
        hermesReadSerial += 1
        hermesPages = HermesProfilePages()
        hermesScheduledPages = HermesProfilePages()
        hermesPagesProfile = null
        hermesPagesArchived = null
        _state.update {
            it.copy(
                sessions = emptyList(),
                projects = emptyList(),
                archivedCount = null,
                hasMoreSessions = false,
                hasMoreScheduledSessions = false,
                hermesScheduledTotal = null,
                isLoadingMoreSessions = false,
                isLoadingMoreScheduledSessions = false,
                activeProfileName = activeProfileName ?: it.activeProfileName,
                showsAllProfiles = showsAllProfiles,
                isSwitchingProfile = false,
                isViewingCachedData = false,
                profileError = null,
                notice = notice,
                error = null,
                remoteSearchQuery = null,
                remoteContentSearchSessionIds = emptyList(),
                remoteContentSearchExcerpts = emptyMap(),
                hermesSearchSnippets = emptyMap(),
                hermesSearchRows = emptyList(),
                isSearchingRemoteSessions = false,
                searchError = null,
                statusFilter = HermesSessionStatusFilter.All,
                draftKeys = emptySet(),
                hermesUnreadOverrides = emptyMap(),
            )
        }
    }

    fun selectProject(projectId: String?) {
        _state.update { it.copy(selectedProjectId = if (it.selectedProjectId == projectId) null else projectId) }
    }

    /**
     * Opens a bot's own chat (iOS `BotsInboxView.chat`, `447-459`): the host's canonical chat and
     * nothing else. A row that names one opens it; otherwise the gateway's `session.list{profile}`
     * is read (`BotCanonicalSessions.canonicalChat`, iOS `HermesConversation.identify`) and its
     * `resolved_id` tip opens. A Profile the host has no canonical chat for gets the iOS
     * `missingChat` refusal (#205): the message shows and no session is created. The row is
     * marked seen first, so the roster the user comes back to never shows activity they just read.
     */
    fun openBotChat(
        bot: BotSummary,
        destination: SessionOpenDestination = SessionOpenDestination.Chat,
    ) {
        val seen = BotSeen.opened(bot, _state.value.botSeen)
        _state.update { it.copy(botSeen = seen, returnedFromBotId = bot.id) }
        persistBotSeen(seen)
        botChatJob?.cancel()
        botChatJob = viewModelScope.launch {
            _state.update { it.copy(error = null) }
            when (val open = resolveBotChat(bot, botCanonicalSessions)) {
                is BotChatOpen.Session ->
                    eventChannel.send(SessionListEvent.OpenSession(open.sessionId, destination, profile = bot.id))
                BotChatOpen.MissingChat ->
                    _state.update { it.copy(error = BOT_MISSING_CHAT_MESSAGE) }
            }
        }
    }

    /**
     * The roster came back from [bot]'s chat: whatever its refreshed canonical activity now says
     * was on screen while the user was there, so it is marked seen once. Later activity turns the
     * row unread again.
     */
    fun noteBotReturn(bot: BotSummary) {
        val seen = BotSeen.noteReturn(bot, _state.value.botSeen)
        _state.update { it.copy(botSeen = seen, returnedFromBotId = null) }
        persistBotSeen(seen)
    }

    private fun persistBotSeen(watermarks: Map<String, Double>) {
        viewModelScope.launch { localSettingsRepository.saveBotSeen(serverId, watermarks) }
    }

    /**
     * Sets a room's phone-local pin mark (iOS `BotInbox.setRoomPinned`): applies at once, no
     * host round trip — the host keeps no such state for rooms.
     */
    fun setBotRoomPinned(room: BotGroupRoom, pinned: Boolean) {
        val flags = _state.value.botRoomFlags.withPinned(room, pinned)
        _state.update { it.copy(botRoomFlags = flags) }
        viewModelScope.launch { localSettingsRepository.saveBotRoomFlags(serverId, flags) }
    }

    /** Sets a room's phone-local hide mark (iOS `BotInbox.setRoomHidden`); same phone-local rule. */
    fun setBotRoomHidden(room: BotGroupRoom, hidden: Boolean) {
        val flags = _state.value.botRoomFlags.withHidden(room, hidden)
        _state.update { it.copy(botRoomFlags = flags) }
        viewModelScope.launch { localSettingsRepository.saveBotRoomFlags(serverId, flags) }
    }

    /**
     * Drops this phone's seen mark for a bot the host no longer has (iOS
     * `BotInbox.forget`'s `seen.removeValue(forKey:)` + `persistSeen`). The next
     * roster read seeds the surviving bots as before; nothing is kept for [id].
     */
    fun forgetBot(id: String) {
        val seen = _state.value.botSeen - id
        _state.update { it.copy(botSeen = seen) }
        persistBotSeen(seen)
    }

    fun createSession(
        profile: String? = null,
        destination: SessionOpenDestination = SessionOpenDestination.Chat,
    ) {
        if (_state.value.isMutating || _state.value.isSwitchingProfile) return
        invalidateSessionOpening()
        _state.update { it.copy(isMutating = true, error = null, notice = null) }
        // New Session starts in the selected lane's folder (#1671), and its unsent draft keys
        // by that folder (#1683). Shortcuts, shares and voice open their own chats and never
        // inherit the lane, as on webui.
        val startingFolder = if (destination == SessionOpenDestination.Chat) {
            hermesNewSessionFolder(
                projects = _state.value.projects,
                laneId = _state.value.selectedProjectId,
                showsAllProfiles = _state.value.showsAllProfiles,
            )
        } else {
            null
        }
        val writes = sessionWrites
        if (isHermesHost && writes != null) {
            createHermesSession(profile, destination, startingFolder, writes)
            return
        }
        viewModelScope.launch {
            runSuspendCatching { repository.createSession(profile) }
                .onSuccess { response ->
                    val responseError = response.mutationError("The server could not create a session.")
                    val id = response.session?.sessionId
                    if (responseError != null) {
                        _state.update { it.copy(isMutating = false, error = responseError) }
                        return@onSuccess
                    }
                    if (id.isNullOrBlank()) {
                        _state.update {
                            it.copy(
                                isMutating = false,
                                error = "The server did not return the new session ID.",
                            )
                        }
                    } else {
                        _state.update { it.copy(isMutating = false, notice = "Session created.") }
                        refresh(clearNotice = false)
                        eventChannel.send(SessionListEvent.OpenSession(id, destination, startingFolder))
                    }
                }
                .onFailure { error -> _state.update { it.copy(isMutating = false, error = error.message ?: "Could not create session.") } }
        }
    }

    /**
     * New Session on a Hermes host (iOS `HermesConversation` target `.new(profile:)`):
     * `session.create` over `/api/ws`, then the chat opens on the stored session id the host
     * returns. The webui's `POST /api/session/new` does not exist on hermes-agent.
     */
    private fun createHermesSession(
        profile: String?,
        destination: SessionOpenDestination,
        startingFolder: String?,
        writes: HermesSessionWriteWire,
    ) {
        viewModelScope.launch {
            val targetProfile = profile?.trim()?.takeIf { it.isNotBlank() }
                ?: _state.value.activeProfileName?.trim()?.takeIf { it.isNotBlank() }
                ?: runSuspendCatching { repository.hermesActiveProfileName() }.getOrNull()
                ?: HermesSessionWrites.DEFAULT_PROFILE
            val request = runCatching {
                HermesSessionWrites.request(HermesSessionWrite.Create(profile = targetProfile))
            }.getOrNull()
            if (request == null) {
                _state.update { it.copy(isMutating = false, error = "Could not create session.") }
                return@launch
            }
            when (val reply = writes.call(request)) {
                is HermesSessionWriteReply.Answered -> {
                    val id = hermesCreatedSessionId(reply.result)
                    if (id.isNullOrBlank()) {
                        _state.update {
                            it.copy(
                                isMutating = false,
                                error = "The server did not return the new session ID.",
                            )
                        }
                    } else {
                        _state.update { it.copy(isMutating = false, notice = "Session created.") }
                        refresh(clearNotice = false)
                        eventChannel.send(
                            SessionListEvent.OpenSession(id, destination, startingFolder, profile = targetProfile),
                        )
                    }
                }

                is HermesSessionWriteReply.Refused -> _state.update {
                    it.copy(isMutating = false, error = hermesSessionWriteError(reply.failure))
                }

                HermesSessionWriteReply.NotConnected -> _state.update {
                    it.copy(isMutating = false, error = "Not connected to the host.")
                }
            }
        }
    }

    fun reportActionError(message: String) {
        _state.update { it.copy(isMutating = false, notice = null, error = message) }
    }

    /**
     * Opens a row, importing CLI/messaging sessions into the WebUI store first. Matches
     * hermes-webui's `_openSidebarSession`: import, then navigate with the server's metadata.
     */
    fun openSession(
        session: SessionSummary,
        destination: SessionOpenDestination = SessionOpenDestination.Chat,
    ) {
        beginViewing(session)
        viewModelScope.launch {
            val resolvedSession = sessionForOpening(session) ?: return@launch
            val sessionId = resolvedSession.sessionId?.takeIf { it.isNotBlank() } ?: return@launch
            eventChannel.send(
                SessionListEvent.OpenSession(sessionId, destination, profile = resolvedSession.profile),
            )
        }
    }

    /**
     * Imports external sessions before navigation. A newer tap invalidates any older response so
     * a slow import cannot replace the destination the user picked last.
     */
    internal suspend fun sessionForOpening(session: SessionSummary): SessionSummary? {
        val generation = ++sessionOpenGeneration
        _state.update { it.copy(error = null) }

        if (_state.value.isViewingCachedData || !session.requiresExternalImport) return session

        val sessionId = session.sessionId?.takeIf { it.isNotBlank() }
        if (sessionId == null) {
            _state.update { it.copy(error = "The server did not provide a session ID.") }
            return null
        }

        try {
            val detail = repository.importExternalSession(sessionId)
            if (generation != sessionOpenGeneration) return null
            if (detail == null) {
                _state.update { it.copy(error = "The server did not return the linked session.") }
                return null
            }
            return storeOpenedExternalSession(detail, session, sessionId)
                ?: run {
                    _state.update { it.copy(error = "The server did not return the linked session.") }
                    null
                }
        } catch (error: CancellationException) {
            throw error
        } catch (importError: Throwable) {
            if (generation != sessionOpenGeneration) return null

            // WebUI treats import as a refresh: if it fails, an already imported session may
            // still be available through the canonical detail route.
            val existing = runSuspendCatching { repository.sessionDetail(sessionId) }.getOrNull()
            if (generation != sessionOpenGeneration) return null
            val existingSession = existing?.let { detail ->
                storeOpenedExternalSession(detail, session, sessionId)
            }
            if (existingSession == null) {
                reportSessionImportFailure(importError)
                return null
            }
            return existingSession
        }
    }

    private suspend fun storeOpenedExternalSession(
        detail: SessionDetail,
        listedSession: SessionSummary,
        expectedSessionId: String,
    ): SessionSummary? {
        val currentSession = _state.value.sessions.firstOrNull { it.sessionId == expectedSessionId }
            ?: listedSession
        val resolvedSession = currentSession.mergingImportedDetail(detail)
        if (resolvedSession.sessionId != expectedSessionId) return null

        _state.update { current ->
            current.copy(
                sessions = current.sessions.map { existing ->
                    if (existing.sessionId == expectedSessionId) resolvedSession else existing
                },
            )
        }
        runSuspendCatching { repository.cacheSessionSummary(resolvedSession) }
            .onFailure { error ->
                _state.update { it.copy(error = error.message ?: "Could not cache the session.") }
            }
        return resolvedSession
    }

    private fun reportSessionImportFailure(error: Throwable) {
        _state.update { it.copy(error = error.userMessage()) }
    }

    /** A newer destination was chosen; drop any in-flight import response. */
    fun invalidateSessionOpening() {
        sessionOpenGeneration += 1
    }

    fun togglePin(session: SessionSummary) {
        if (rejectReadOnlyMutation(session)) return
        val id = session.sessionId ?: return
        val pinned = session.pinned != true
        if (isHermesHost) {
            pinHermesSession(session, id, pinned)
            return
        }
        mutate("Pin updated.") { repository.pin(id, pinned).mutationError("The server could not update the pin.") }
    }

    /**
     * Pins or unpins one chat on a Hermes host (#551, iOS `setPinned` -> `changeHermesSession`):
     * the host's `PATCH /api/sessions/{key}` under the row's own Profile, never hermes-webui's
     * `POST /api/session/pin`, which a Hermes host answers 404. A confirmed write flips the held
     * row at once, so the pin icon and the pinned-first order show ahead of the reload that
     * follows [mutate]; a refusal leaves the row as the host has it.
     */
    private fun pinHermesSession(session: SessionSummary, id: String, pinned: Boolean) {
        val profile = session.profile?.takeIf { it.isNotBlank() }
            ?: _state.value.activeProfileName?.takeIf { it.isNotBlank() }
        if (profile == null) {
            _state.update { it.copy(error = "The server could not update the pin.") }
            return
        }
        mutate("Pin updated.") {
            runSuspendCatching { repository.setHermesSessionPinned(profile, id, pinned, session.fenceRevision) }
                .fold(
                    onSuccess = {
                        applyHermesPinned(id, pinned)
                        null
                    },
                    onFailure = { error ->
                        if (error is CancellationException) throw error
                        error.userMessage()
                    },
                )
        }
    }

    /** Mirrors one confirmed host pin into the held pages and rows, ahead of the reload. */
    private fun applyHermesPinned(id: String, pinned: Boolean) {
        hermesPages = hermesPages.withPinned(id, pinned)
        hermesScheduledPages = hermesScheduledPages.withPinned(id, pinned)
        _state.update { state ->
            state.copy(
                sessions = state.sessions.map { row ->
                    if (row.sessionId == id) row.copy(pinned = pinned) else row
                },
            )
        }
    }

    /**
     * Flips one row's read/unread mark (iOS `toggleUnread`, `SessionListViewModel.swift:748`):
     * a read row is stamped one step below its own timestamp, an unread row with the
     * timestamp itself. Disabled on cached lists, where nothing is live to compare against.
     */
    fun toggleUnread(session: SessionSummary) {
        if (!_state.value.canToggleUnread(session)) return
        if (session.hermes != null) {
            val unread = !_state.value.isUnread(session)
            viewModelScope.launch { writeHermesUnread(session, unread) }
            return
        }
        val seen = SessionSeen.toggle(session, _state.value.seenWatermarks)
        if (seen == _state.value.seenWatermarks) return
        _state.update { it.copy(seenWatermarks = seen) }
        persistSeen(seen)
    }

    /**
     * Every chat entry point calls this before navigating (iOS `beginViewing`): whatever
     * the chat shows now reads as read, and a reply that lands during the visit is stamped
     * when the list reloads on return.
     */
    fun beginViewing(session: SessionSummary) {
        if (session.hermes != null) {
            viewModelScope.launch { writeHermesUnread(session, false) }
            return
        }
        viewingSessionId = session.sessionId?.takeIf { it.isNotBlank() }
        val seen = SessionSeen.markSeen(session, _state.value.seenWatermarks)
        if (seen == _state.value.seenWatermarks) return
        _state.update { it.copy(seenWatermarks = seen) }
        persistSeen(seen)
    }

    /**
     * The list came back from a chat (iOS `noteReturn(from:)`): its row is stamped with the
     * freshest server timestamp by the next successful load ([reconcileUnread]).
     */
    fun noteReturnFromViewing() {
        val sessionId = viewingSessionId ?: return
        viewingSessionId = null
        returnedFromSessionIds.add(sessionId)
    }

    /**
     * Seeds a mark for rows the device has never shown, lifts the ones just visited, and
     * drops the marks of rows the server no longer lists (iOS `reconcileUnread`,
     * `SessionListViewModel.swift:767`).
     */
    private fun reconcileUnread(
        visible: List<SessionSummary>,
        all: List<SessionSummary>,
        returnedFromIds: Set<String>,
    ) {
        val current = _state.value.seenWatermarks
        val seen = SessionSeen.reconcile(
            visible = visible,
            all = all,
            watermarks = current,
            returnedFromIds = returnedFromIds,
            viewingSessionId = viewingSessionId,
        )
        if (seen == current) return
        _state.update { it.copy(seenWatermarks = seen) }
        persistSeen(seen)
    }

    private fun persistSeen(watermarks: Map<String, Double>) {
        viewModelScope.launch { localSettingsRepository.saveSessionSeen(serverId, watermarks) }
    }

    fun toggleArchive(session: SessionSummary) {
        if (rejectReadOnlyMutation(session)) return
        val id = session.sessionId ?: return
        if (session.archived != true) {
            archiveWithUndo(session, id)
            return
        }
        mutate("Session restored.") {
            repository.archive(id, false).mutationError("The server could not update the archive state.")
        }
    }

    /**
     * Archives a row and opens its Undo toast (iOS `archive(_:toastHost:)` +
     * `showArchiveUndoToast`, `SessionListView.swift:1314-1357`): the server confirms the
     * archive first, and only then does the toast appear, so Undo always has something to
     * restore. iOS shows no notice for an archive — the toast is the only confirmation.
     */
    private fun archiveWithUndo(session: SessionSummary, id: String) {
        if (_state.value.isMutating || _state.value.isSwitchingProfile) return
        _state.update { it.copy(isMutating = true, error = null, notice = null) }
        viewModelScope.launch {
            runSuspendCatching {
                repository.archive(id, true).mutationError("The server could not update the archive state.")
            }
                .onSuccess { error ->
                    if (error != null) {
                        _state.update { it.copy(isMutating = false, error = error) }
                        return@onSuccess
                    }
                    _state.update { it.copy(isMutating = false, notice = null) }
                    showArchiveUndo(session)
                    refresh(clearNotice = false)
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(isMutating = false, error = error.message ?: "Session action failed.")
                    }
                }
        }
    }

    /**
     * Puts "Archived · Undo" on screen for [SessionArchiveUndoLifetimeMillis] (iOS
     * `showArchiveUndoToast` and the `ActionToastState` clock). A newer archive replaces the
     * toast and restarts the clock; an earlier timer leaves the newer toast alone.
     */
    private fun showArchiveUndo(session: SessionSummary) {
        val undo = archiveUndoWindow.open(session)
        _state.update { it.copy(archiveUndo = undo) }
        archiveUndoJob?.cancel()
        archiveUndoJob = viewModelScope.launch {
            delay(SessionArchiveUndoLifetimeMillis)
            if (archiveUndoWindow.expire(undo)) {
                _state.update { it.copy(archiveUndo = null) }
            }
        }
    }

    /**
     * The toast's Undo (iOS `undoArchive`, `SessionListView.swift:1362`): it takes the toast
     * down and restores the session the archive moved. A tap that arrives after the window
     * closed or was replaced does nothing.
     */
    fun undoArchive() {
        val tapped = _state.value.archiveUndo ?: return
        val session = archiveUndoWindow.undo(tapped) ?: return
        archiveUndoJob?.cancel()
        archiveUndoJob = null
        _state.update { it.copy(archiveUndo = null) }
        val id = session.sessionId ?: return
        mutate("Session restored.") {
            repository.archive(id, false).mutationError("The server could not update the archive state.")
        }
    }

    fun requestRename(session: SessionSummary) {
        if (rejectReadOnlyMutation(session)) return
        _state.update { it.copy(renameSession = session, renameDraft = session.title.orEmpty(), error = null) }
    }

    fun updateRenameDraft(value: String) {
        _state.update { it.copy(renameDraft = value, error = null) }
    }

    fun dismissRename() {
        _state.update { it.copy(renameSession = null, renameDraft = "") }
    }

    fun confirmRename() {
        val session = _state.value.renameSession ?: return
        if (rejectReadOnlyMutation(session)) return
        val id = session.sessionId ?: return
        val title = _state.value.renameDraft.trim()
        if (title.isBlank()) {
            _state.update { it.copy(error = "Enter a session title.") }
            return
        }
        _state.update { it.copy(renameSession = null, renameDraft = "") }
        if (isHermesHost && sessionWrites != null) {
            hermesMutate("Session renamed.", HermesSessionWrite.Rename(id, title)) {
                repository.cacheSessionTitle(id, title)
            }
            return
        }
        mutate("Session renamed.") { repository.rename(id, title).mutationError("The server could not rename the session.") }
    }

    fun requestDelete(session: SessionSummary) {
        if (rejectReadOnlyMutation(session)) return
        _state.update { it.copy(deleteSession = session, error = null) }
    }

    fun dismissDelete() {
        _state.update { it.copy(deleteSession = null) }
    }

    fun confirmDelete() {
        val session = _state.value.deleteSession ?: return
        if (rejectReadOnlyMutation(session)) return
        val id = session.sessionId ?: return
        val writes = sessionWrites
        if (isHermesHost && writes != null) {
            val relatedRoot = session.hermes?.lineageRoot?.takeIf { it.isNotBlank() && it != id }
            val profile = _state.value.activeProfileName?.trim()?.takeIf { it.isNotBlank() }
                ?: HermesSessionWrites.DEFAULT_PROFILE
            hermesMutate("Session deleted.", HermesSessionWrite.Delete(profile = profile, sessionId = id)) {
                repository.cacheDeletedSession(id, relatedRoot)
                _state.update { current ->
                    current.copy(deleteSession = current.deleteSession?.takeUnless { it.sessionId == id })
                }
            }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(isMutating = true, error = null, notice = null) }
            try {
                val relatedRoot = session.hermes?.lineageRoot?.takeIf { it.isNotBlank() && it != id }
                val error = repository.delete(id, relatedRoot = relatedRoot)
                    .mutationError("The server could not delete the session.")
                if (error == null) {
                    _state.update { current ->
                        current.copy(
                            deleteSession = current.deleteSession?.takeUnless { it.sessionId == id },
                            isMutating = false,
                            notice = "Session deleted.",
                        )
                    }
                    refresh(clearNotice = false)
                } else {
                    _state.update { it.copy(isMutating = false, error = error) }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                _state.update { it.copy(isMutating = false, error = error.message ?: "Could not delete session.") }
            }
        }
    }

    fun requestBranch(session: SessionSummary) {
        if (rejectReadOnlyMutation(session)) return
        _state.update { it.copy(branchSession = session, branchTitleDraft = "", error = null) }
    }

    fun updateBranchTitleDraft(value: String) {
        _state.update { it.copy(branchTitleDraft = value, error = null) }
    }

    fun dismissBranch() {
        _state.update { it.copy(branchSession = null, branchTitleDraft = "") }
    }

    fun confirmBranch() {
        val session = _state.value.branchSession ?: return
        if (rejectReadOnlyMutation(session)) return
        val id = session.sessionId ?: return
        val title = _state.value.branchTitleDraft.trim().ifBlank { null }
        _state.update { it.copy(branchSession = null, branchTitleDraft = "") }
        invalidateSessionOpening()
        val writes = sessionWrites
        if (isHermesHost && writes != null) {
            branchHermesSession(id, title, writes, profile = session.profile)
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(isMutating = true, error = null, notice = null) }
            runSuspendCatching { repository.branch(id, title) }
                .onSuccess { response ->
                    val responseError = response.mutationError()
                    val branchedId = response.sessionId
                    if (responseError != null || branchedId.isNullOrBlank()) {
                        _state.update {
                            it.copy(
                                isMutating = false,
                                error = responseError ?: "The server did not return the branched session ID.",
                            )
                        }
                        return@onSuccess
                    }
                    _state.update { it.copy(isMutating = false, notice = "Session branched.") }
                    refresh(clearNotice = false)
                    eventChannel.send(SessionListEvent.OpenSession(branchedId, SessionOpenDestination.Chat))
                }
                .onFailure { error -> _state.update { it.copy(isMutating = false, error = error.message ?: "Could not branch session.") } }
        }
    }

    /** `session.branch` on a Hermes host (iOS `sessionBranch`), then opens the new branch. */
    private fun branchHermesSession(
        sessionId: String,
        title: String?,
        writes: HermesSessionWriteWire,
        profile: String? = null,
    ) {
        viewModelScope.launch {
            _state.update { it.copy(isMutating = true, error = null, notice = null) }
            val request = runCatching {
                HermesSessionWrites.request(HermesSessionWrite.Branch(sessionId = sessionId, name = title))
            }.getOrNull()
            if (request == null) {
                _state.update { it.copy(isMutating = false, error = "Could not branch session.") }
                return@launch
            }
            when (val reply = writes.call(request)) {
                is HermesSessionWriteReply.Answered -> {
                    val branchedId = hermesCreatedSessionId(reply.result)
                    if (branchedId.isNullOrBlank()) {
                        _state.update {
                            it.copy(
                                isMutating = false,
                                error = "The server did not return the branched session ID.",
                            )
                        }
                    } else {
                        _state.update { it.copy(isMutating = false, notice = "Session branched.") }
                        refresh(clearNotice = false)
                        eventChannel.send(
                            SessionListEvent.OpenSession(branchedId, SessionOpenDestination.Chat, profile = profile),
                        )
                    }
                }

                is HermesSessionWriteReply.Refused -> _state.update {
                    it.copy(isMutating = false, error = hermesSessionWriteError(reply.failure))
                }

                HermesSessionWriteReply.NotConnected -> _state.update {
                    it.copy(isMutating = false, error = "Not connected to the host.")
                }
            }
        }
    }

    fun duplicate(session: SessionSummary) {
        if (rejectReadOnlyMutation(session)) return
        val id = session.sessionId
        if (id.isNullOrBlank()) {
            _state.update { it.copy(error = "The server did not provide a session ID.") }
            return
        }
        if (_state.value.isViewingCachedData) {
            _state.update { it.copy(error = "Reconnect to the server to duplicate a session.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(isMutating = true, error = null, notice = null) }
            runSuspendCatching { repository.duplicate(id) }
                .onSuccess { result ->
                    val duplicatedSession = result.session
                    if (duplicatedSession == null) {
                        _state.update {
                            it.copy(
                                isMutating = false,
                                error = result.errorMessage ?: "Could not duplicate session.",
                            )
                        }
                        return@onSuccess
                    }
                    _state.update { current ->
                        val sessions = if (current.sessions.any { it.sessionId == duplicatedSession.sessionId }) {
                            current.sessions
                        } else {
                            listOf(duplicatedSession) + current.sessions
                        }
                        current.copy(
                            sessions = sessions,
                            isMutating = false,
                            notice = "Session duplicated.",
                        )
                    }
                    refresh(clearNotice = false)
                    duplicatedSession.sessionId?.takeIf { it.isNotBlank() }?.let { sessionId ->
                        eventChannel.send(
                            SessionListEvent.OpenSession(
                                sessionId,
                                SessionOpenDestination.Chat,
                                profile = duplicatedSession.profile,
                            ),
                        )
                    }
                }
                .onFailure { error ->
                    _state.update { it.copy(isMutating = false, error = error.message ?: "Could not duplicate session.") }
                }
        }
    }

    fun move(session: SessionSummary, projectId: String?) {
        if (rejectReadOnlyMutation(session)) return
        val id = session.sessionId ?: return
        if (session.projectId == projectId) return
        mutate(if (projectId == null) "Moved to no project." else "Moved to project.") {
            repository.move(id, projectId).mutationError("The server could not move the session.")
        }
    }

    fun exportSession(session: SessionSummary, format: SessionExportFormat) {
        val id = session.sessionId
        if (id.isNullOrBlank()) {
            _state.update { it.copy(error = "The server did not provide a session ID.") }
            return
        }
        if (_state.value.isViewingCachedData) {
            _state.update { it.copy(error = "Reconnect to the server to export a session.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(isMutating = true, error = null, notice = null) }
            runSuspendCatching { repository.exportSession(id, format, session.title) }
                .onSuccess { file ->
                    _state.update { it.copy(isMutating = false, notice = "Export ready.") }
                    eventChannel.send(SessionListEvent.ExportReady(file))
                }
                .onFailure { error ->
                    _state.update { it.copy(isMutating = false, error = error.message ?: "Export failed.") }
                }
        }
    }

    fun beginCreateProject() {
        _state.update {
            it.copy(
                newProjectName = "",
                newProjectColor = defaultProjectColorHex(it.projects.size),
                error = null,
            )
        }
    }

    fun updateNewProjectName(value: String) {
        _state.update { it.copy(newProjectName = value, error = null) }
    }

    fun updateNewProjectColor(value: String?) {
        _state.update { it.copy(newProjectColor = value, error = null) }
    }

    fun dismissCreateProject() {
        _state.update { it.copy(newProjectName = "", newProjectColor = null) }
    }

    fun createProject() {
        val snapshot = _state.value
        val name = snapshot.newProjectName.trim()
        if (name.isBlank()) {
            _state.update { it.copy(error = "Enter a project name.") }
            return
        }
        mutate("Project created.") {
            val error = repository.createProject(name, snapshot.newProjectColor)
                .mutationError("The server could not create the project.")
            if (error == null) _state.update { it.copy(newProjectName = "", newProjectColor = null) }
            error
        }
    }

    fun requestRenameProject(project: ProjectSummary) {
        _state.update {
            it.copy(
                renameProject = project,
                renameProjectDraft = project.name.orEmpty(),
                renameProjectColor = project.color,
                error = null,
            )
        }
    }

    fun updateRenameProjectDraft(value: String) {
        _state.update { it.copy(renameProjectDraft = value, error = null) }
    }

    fun updateRenameProjectColor(value: String?) {
        _state.update { it.copy(renameProjectColor = value, error = null) }
    }

    fun dismissRenameProject() {
        _state.update { it.copy(renameProject = null, renameProjectDraft = "", renameProjectColor = null) }
    }

    fun confirmRenameProject() {
        val snapshot = _state.value
        val project = snapshot.renameProject ?: return
        val id = project.projectId ?: return
        val name = snapshot.renameProjectDraft.trim()
        if (name.isBlank()) {
            _state.update { it.copy(error = "Enter a project name.") }
            return
        }
        _state.update { it.copy(renameProject = null, renameProjectDraft = "", renameProjectColor = null) }
        mutate("Project renamed.") {
            repository.renameProject(id, name, snapshot.renameProjectColor)
                .mutationError("The server could not rename the project.")
        }
    }

    fun requestDeleteProject(project: ProjectSummary) {
        _state.update { it.copy(deleteProject = project, error = null) }
    }

    fun dismissDeleteProject() {
        _state.update { it.copy(deleteProject = null) }
    }

    fun confirmDeleteProject() {
        val project = _state.value.deleteProject ?: return
        val id = project.projectId ?: return
        _state.update {
            it.copy(
                deleteProject = null,
                selectedProjectId = if (it.selectedProjectId == id) null else it.selectedProjectId,
            )
        }
        mutate("Project deleted.") {
            repository.deleteProject(id).mutationError("The server could not delete the project.")
        }
    }

    private fun mutate(success: String, action: suspend () -> String?) {
        if (_state.value.isMutating || _state.value.isSwitchingProfile) return
        _state.update { it.copy(isMutating = true, error = null, notice = null) }
        viewModelScope.launch {
            runSuspendCatching { action() }
                .onSuccess { error ->
                    if (error == null) {
                        _state.update { it.copy(isMutating = false, notice = success) }
                        refresh(clearNotice = false)
                    } else {
                        _state.update { it.copy(isMutating = false, error = error) }
                    }
                }
                .onFailure { error -> _state.update { it.copy(isMutating = false, error = error.message ?: "Session action failed.") } }
        }
    }

    /**
     * One session write over the Hermes host socket with [mutate]'s state contract: the success
     * notice and reload on the host's answer, the refusal's copy when it refused the write.
     */
    private fun hermesMutate(success: String, write: HermesSessionWrite, afterSuccess: suspend () -> Unit = {}) {
        if (_state.value.isMutating || _state.value.isSwitchingProfile) return
        val writes = sessionWrites ?: return
        _state.update { it.copy(isMutating = true, error = null, notice = null) }
        viewModelScope.launch {
            val request = runCatching { HermesSessionWrites.request(write) }.getOrNull()
            if (request == null) {
                _state.update { it.copy(isMutating = false, error = "Session action failed.") }
                return@launch
            }
            when (val reply = writes.call(request)) {
                is HermesSessionWriteReply.Answered -> {
                    runSuspendCatching { afterSuccess() }
                    _state.update { it.copy(isMutating = false, notice = success) }
                    refresh(clearNotice = false)
                }

                is HermesSessionWriteReply.Refused -> _state.update {
                    it.copy(isMutating = false, error = hermesSessionWriteError(reply.failure))
                }

                HermesSessionWriteReply.NotConnected -> _state.update {
                    it.copy(isMutating = false, error = "Not connected to the host.")
                }
            }
        }
    }

    private fun scheduleRemoteSearch(query: String, delayMillis: Long) {
        remoteSearchJob?.cancel()
        if (query.isEmpty()) return
        val snapshot = _state.value
        if (snapshot.showArchived || snapshot.isViewingCachedData) return

        remoteSearchJob = viewModelScope.launch {
            if (delayMillis > 0) delay(delayMillis)
            if (_state.value.searchQuery.normalizedSearchQuery() != query) return@launch

            _state.update { it.copy(isSearchingRemoteSessions = true) }
            try {
                if (isHermesHost) {
                    searchHermes(query)
                } else {
                    val response = repository.searchSessions(query, content = true, depth = 5)
                    if (_state.value.searchQuery.normalizedSearchQuery() != query) return@launch
                    val matches = contentMatches(_state.value.sessions, response.sessions.orEmpty())
                    _state.update {
                        it.copy(
                            remoteSearchQuery = query,
                            remoteContentSearchSessionIds = matches.sessionIds,
                            remoteContentSearchExcerpts = matches.excerpts,
                            searchError = null,
                        )
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                if (_state.value.searchQuery.normalizedSearchQuery() == query) {
                    _state.update {
                        it.copy(
                            remoteContentSearchSessionIds = emptyList(),
                            remoteContentSearchExcerpts = emptyMap(),
                            hermesSearchSnippets = emptyMap(),
                            hermesSearchRows = emptyList(),
                            searchError = error.message ?: "Could not search sessions.",
                        )
                    }
                }
            } finally {
                if (_state.value.searchQuery.normalizedSearchQuery() == query) {
                    _state.update { it.copy(isSearchingRemoteSessions = false) }
                }
            }
        }
    }

    /**
     * One search of each listed Profile on a Hermes host (iOS `searchHermes`,
     * `SessionListViewModel.swift:2460-2481`): the Profile's own list, then its Scheduled Tasks
     * with archived ones dropped. Each match's FTS `snippet()` is kept under its identity, the
     * first one winning, and the rows are shown in host order. A search replaced meanwhile —
     * a newer query, a Profile switch — writes nothing.
     */
    private suspend fun searchHermes(query: String) {
        val profiles = hermesListedProfiles()
        // No Profile listed yet means the roster has not answered; the next load retries.
        if (profiles.isEmpty()) return

        val found = mutableListOf<Pair<String, HermesSessionSearchResult>>()
        for (profile in profiles) {
            found += repository.searchHermesSessions(query, profile).map { profile to it }
            if (isSearchReplaced(query)) return
            found += repository.searchHermesSessions(query, profile, scheduled = true)
                .filter { it.archived != true }
                .map { profile to it }
            if (isSearchReplaced(query)) return
        }

        val snippets = mutableMapOf<String, String>()
        for ((_, result) in found) {
            val identity = result.identity ?: continue
            val snippet = result.contentSnippet ?: continue
            snippets.putIfAbsent(identity, snippet)
        }
        val rows = found.mapNotNull { (profile, result) -> result.toSummary(profile) }

        _state.update { state ->
            if (state.searchQuery.normalizedSearchQuery() != query) {
                state
            } else {
                state.copy(
                    remoteSearchQuery = query,
                    remoteContentSearchSessionIds = emptyList(),
                    remoteContentSearchExcerpts = emptyMap(),
                    hermesSearchSnippets = snippets,
                    hermesSearchRows = rows,
                    searchError = null,
                )
            }
        }
    }

    /** Whether a newer query, or a cleared search, has replaced [query] while it ran. */
    private fun isSearchReplaced(query: String): Boolean =
        _state.value.searchQuery.normalizedSearchQuery() != query

    /**
     * The Profiles a search covers (iOS `hermesListedProfiles`): every Profile the roster lists,
     * or just the active one when the host runs in isolated-Profile mode. The active Profile is
     * the fallback while the roster is still being read.
     */
    private fun hermesListedProfiles(): List<String> {
        val snapshot = _state.value
        val active = snapshot.activeProfileName?.takeIf { it.isNotBlank() }
        if (snapshot.isSingleProfileMode) return listOfNotNull(active)
        val listed = snapshot.profileOptions.mapNotNull { it.name?.takeIf(String::isNotBlank) }
        return listed.ifEmpty { listOfNotNull(active) }
    }

    /** A Hermes host lists Hermes rows: each carries the identity its lineage root names. */
    private fun List<SessionSummary>.asHostRows(): List<SessionSummary> =
        if (isHermesHost) map { it.asHermesRow() } else this

    private fun rejectReadOnlyMutation(session: SessionSummary): Boolean {
        if (!session.isSessionReadOnly) return false
        _state.update {
            it.copy(
                renameSession = null,
                deleteSession = null,
                branchSession = null,
                isMutating = false,
                notice = null,
                error = "This session is read-only.",
            )
        }
        return true
    }

    private companion object {
        const val SAVED_TRANSIENT_STATE = "session_list_transient_state"
    }
}

private const val REMOTE_SEARCH_DEBOUNCE_MILLIS = 350L

/** iOS `BotReconnectSchedule`'s default delays: 1, 2, 4, 8, 16, then 30 seconds. */
private val BOT_RECONNECT_DELAYS_MS = longArrayOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L)

/** iOS `BotSearchView.searchMessages` waits 200 ms before searching. */
private const val BOT_MESSAGE_SEARCH_DEBOUNCE_MILLIS = 200L

/**
 * The session id a `session.create` / `session.branch` answer opens. `stored_session_id` is
 * the stored row `/api/sessions` lists as `id` and the key `session.resume` resumes (iOS
 * `HermesConversation` targets `.session(profile:, key: stored_session_id)` and requires a
 * non-empty runtime `session_id` alongside it); an older host that sends only `session_id`
 * (or `session_key`) falls back to that id.
 */
internal fun hermesCreatedSessionId(result: JsonObject): String? {
    val stored = result.hermesText("stored_session_id")
    val runtime = result.hermesText("session_id")
    if (stored != null && runtime != null) return stored
    return stored ?: runtime ?: result.hermesText("session_key")
}

/**
 * A refused session write's copy: the host's own words for a rejection, and a clear sentence
 * for each fence refusal the canonical host names (iOS `HermesSessionFenceRefusal`).
 */
internal fun hermesSessionWriteError(failure: HermesHostCallFailure): String {
    val refusal = HermesSessionWrites.refusal(
        code = failure.code,
        reason = failure.reason,
        detail = failure.detail,
    )
    return when (refusal) {
        is HermesSessionRefusal.Rejected -> refusal.message
        null -> failure.detail?.trim()?.takeIf { it.isNotBlank() }
            ?: failure.reason?.trim()?.takeIf { it.isNotBlank() }
            ?: failure.message?.trim()?.takeIf { it.isNotBlank() }
            ?: "The host refused that change."
        else -> HermesSessionWrites.refusalMessage(refusal)
    }
}

private fun JsonObject.hermesText(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }

private fun SessionMutationResponse.mutationError(fallback: String): String? =
    error?.trim()?.takeIf { it.isNotBlank() } ?: fallback.takeUnless { isConfirmedMutation() }

private fun ProjectMutationResponse.mutationError(fallback: String): String? =
    error?.trim()?.takeIf { it.isNotBlank() } ?: fallback.takeUnless { isConfirmedMutation() }

private fun SessionBranchResponse.mutationError(): String? = error?.trim()?.takeIf { it.isNotBlank() }

private fun String.normalizedSearchQuery(): String = trim().lowercase()

private val SessionSummary.searchableText: String
    get() = listOfNotNull(title, workspace, model, modelProvider, profile, sourceLabel)
        .joinToString(" ")
        .lowercase()

private val SessionSummary.sessionListTimestamp: Double
    get() = lastMessageAt ?: updatedAt ?: createdAt ?: 0.0

private fun List<SessionSummary>.sortedForSessionList(): List<SessionSummary> = sortedWith(
    compareByDescending<SessionSummary> { it.pinned == true }
        .thenByDescending { it.sessionListTimestamp },
)

internal fun contentMatchSessionIds(
    loadedSessions: List<SessionSummary>,
    searchResults: List<SessionSummary>,
): List<String> = contentMatches(loadedSessions, searchResults).sessionIds

/**
 * A content-search answer split into the rows it adds and the excerpt each one matched
 * (iOS `SessionListViewModel.contentMatches(from:)`): only known, unarchived rows count, once,
 * and only a non-blank `match_preview` becomes an excerpt. A result without the field is a
 * server older than the preview commit and simply has none.
 */
internal fun contentMatches(
    loadedSessions: List<SessionSummary>,
    searchResults: List<SessionSummary>,
): ContentSearchMatches {
    val loadedIds = loadedSessions.mapNotNullTo(mutableSetOf()) { session ->
        if (session.archived == true) null else session.sessionId?.takeIf { it.isNotBlank() }
    }
    val seen = mutableSetOf<String>()
    val sessionIds = mutableListOf<String>()
    val excerpts = mutableMapOf<String, String>()

    for (result in searchResults) {
        val sessionId = result.sessionId?.takeIf { it.isNotBlank() } ?: continue
        if (!result.matchType.equals("content", ignoreCase = true)) continue
        if (sessionId !in loadedIds) continue
        if (!seen.add(sessionId)) continue

        sessionIds += sessionId
        val preview = result.matchPreview?.trim()?.takeIf { it.isNotEmpty() }
        if (preview != null) excerpts[sessionId] = preview
    }

    return ContentSearchMatches(sessionIds, excerpts)
}

internal data class ContentSearchMatches(
    val sessionIds: List<String>,
    val excerpts: Map<String, String>,
)

private val SessionSummary.isCronSession: Boolean
    get() {
        if (sessionId?.trim()?.startsWith("cron_", ignoreCase = true) == true) return true
        return listOfNotNull(sessionSource, sourceTag, rawSource, sourceLabel)
            .map(String::trim)
            .any { source -> source.contains("cron", ignoreCase = true) }
    }
