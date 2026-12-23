package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.model.ApprovalPendingResponse
import com.uzairansar.hermex.core.model.ClarificationPendingResponse
import com.uzairansar.hermex.core.model.HermesSessionPage
import com.uzairansar.hermex.core.model.HermesSessionSearchResult
import com.uzairansar.hermex.core.model.NewSessionRequest
import com.uzairansar.hermex.core.model.ProjectMutationResponse
import com.uzairansar.hermex.core.model.ProjectSummary
import com.uzairansar.hermex.core.model.SessionBranchResponse
import com.uzairansar.hermex.core.model.SessionClearResponse
import com.uzairansar.hermex.core.model.SessionDetail
import com.uzairansar.hermex.core.model.SessionExportFile
import com.uzairansar.hermex.core.model.SessionExportFormat
import com.uzairansar.hermex.core.model.SessionMutationResponse
import com.uzairansar.hermex.core.model.SessionSummary
import com.uzairansar.hermex.core.model.SessionUsageResponse
import com.uzairansar.hermex.core.model.isConfirmedMutation
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.ApiError
import com.uzairansar.hermex.data.db.CacheDao
import com.uzairansar.hermex.data.db.CachedSessionEntity
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.transport.HermesSessionRevision
import kotlinx.coroutines.CancellationException
import java.io.File

data class SessionPage(
    val sessions: List<SessionSummary>,
    val archivedCount: Int? = null,
)

data class SessionDuplicateResult(
    val session: SessionSummary? = null,
    val errorMessage: String? = null,
)

/**
 * `/api/session/move` answered 503 carrying the host's JSON error payload: the session is
 * still streaming and the host holds its per-session agent lock. Mirrors iOS
 * `SessionMoveWhileStreamingError` (`SessionMutator.swift:8-15`). The message is the iOS
 * sentence, which is also the localization catalogue key, so the list localizes it on display.
 */
class SessionMoveWhileStreaming : Exception(
    "This session is still responding, so it can't be moved yet. Try again when it finishes.",
)

class SessionRepository(
    private val client: HermesApiClient,
    private val cacheDao: CacheDao,
    private val cacheOwnership: ServerCacheOwnership,
    private val exportDirectoryProvider: (() -> File)? = null,
) {
    private val serverUrl = client.baseUrl.toString()

    suspend fun loadCachedSessions(includeArchived: Boolean = false): SessionPage? =
        loadCachedSessions(
            includeArchived = includeArchived,
            now = System.currentTimeMillis(),
            cacheGeneration = cacheOwnership.generation(serverUrl),
        )

    suspend fun loadSessions(includeArchived: Boolean = false): ResultState<SessionPage> {
        val cacheGeneration = cacheOwnership.generation(serverUrl)
        val now = System.currentTimeMillis()
        return try {
            val response = client.sessions(
                includeArchived = includeArchived,
                archivedLimit = ARCHIVED_SYNC_LIMIT.takeIf { includeArchived },
            )
            val allSessions = response.sessions.orEmpty()
            val sessions = allSessions.filter { includeArchived || it.archived != true }
            val entities = allSessions.mapNotNull { CachedSessionEntity.from(serverUrl, it, now) }
            val archivedReturned = allSessions.count { it.archived == true }
            val authoritative = includeArchived && response.archivedCount?.let { archivedReturned >= it } == true
            cacheOwnership.writeIfCurrent(serverUrl, cacheGeneration) {
                if (includeArchived) {
                    cacheDao.replaceSessions(serverUrl, entities, now, authoritative)
                } else {
                    if (entities.isNotEmpty()) cacheDao.upsertSessions(entities)
                    cacheDao.maintenance(now)
                }
            }
            ResultState.Data(SessionPage(sessions, response.archivedCount))
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            if (error is ApiError.Unauthorized) return ResultState.Error(error.userMessage(), error)
            if (!error.isCacheFallbackEligible()) return ResultState.Error(error.userMessage(), error)
            val cached = loadCachedSessions(includeArchived, now, cacheGeneration)
                ?: return ResultState.Error(error.userMessage(), error)
            ResultState.Data(cached, fromCache = true)
        }
    }

    suspend fun searchSessions(query: String, content: Boolean = true, depth: Int = 5): SessionPage {
        val response = client.searchSessions(query, content, depth)
        return SessionPage(response.sessions.orEmpty(), response.count)
    }

    /**
     * One Profile of a Hermes host's session search (iOS `wire.searchSessions(query:profile:)`):
     * the host's matches with the FTS `snippet()` of the message that matched.
     */
    suspend fun searchHermesSessions(
        query: String,
        profile: String,
        scheduled: Boolean = false,
    ): List<HermesSessionSearchResult> = client.hermesSearchSessions(query, profile, scheduled = scheduled)

    /**
     * One page of a Hermes host's session list (iOS `wire.sessionPage` /
     * `scheduledSessionPage`): ordinary, scheduled (cron) or archived, at [offset].
     */
    suspend fun loadHermesSessionPage(
        profile: String,
        offset: Int,
        archived: Boolean = false,
        scheduled: Boolean = false,
    ): HermesSessionPage = client.hermesSessionPage(profile, offset, archived = archived, scheduled = scheduled)

    /**
     * Writes one Hermes session's host read mark (iOS `wire.updateSession(.unread)`, #1767):
     * Mark as Read/Unread and Mark All as Read go through the same host row Desktop reads.
     * [revision] is the row's fence counters when the screen holds them (#558).
     */
    suspend fun setHermesSessionUnread(
        profile: String,
        key: String,
        unread: Boolean,
        revision: HermesSessionRevision? = null,
    ) = client.setHostSessionUnread(profile, key, unread, revision)

    /**
     * Pins or unpins one Hermes host session through `PATCH /api/sessions/{key}` with
     * `{"pinned": …, "profile": …}` and the host's fence (#551, #558, iOS
     * `HermesREST.updateSession(.pinned)`): the row's Profile and key address it on the host, so a
     * chat the server never opened is still written. The write is host-addressed, never
     * hermes-webui's `POST /api/session/pin` (404 there). The offline cache mirrors the write once
     * the host has taken it.
     */
    suspend fun setHermesSessionPinned(
        profile: String,
        key: String,
        pinned: Boolean,
        revision: HermesSessionRevision? = null,
    ) {
        val cacheGeneration = cacheOwnership.generation(serverUrl)
        client.setHostSessionPinned(profile, key, pinned, revision)
        cacheOwnership.writeIfCurrent(serverUrl, cacheGeneration) {
            cacheDao.updateSessionPinned(serverUrl, key, pinned)
        }
    }

    suspend fun loadProjects(): List<ProjectSummary> = client.projects().projects.orEmpty()
    suspend fun createProject(name: String, color: String?): ProjectMutationResponse = client.createProject(name, color)
    suspend fun renameProject(projectId: String, name: String, color: String?): ProjectMutationResponse =
        client.renameProject(projectId, name, color)
    suspend fun deleteProject(projectId: String) = client.deleteProject(projectId)

    suspend fun createSession(profile: String? = null): SessionMutationResponse =
        client.newSession(NewSessionRequest(profile = profile?.trim()?.takeIf { it.isNotBlank() }))

    /**
     * The Profile the running Hermes dashboard is scoped to (`GET /api/profiles/active` ->
     * `current`, else `active`; iOS `wire.currentProfile()`). `/api/profiles` and the gateway's
     * `profiles.list` carry no active mark on hermes-agent 1.0.6, so this is the read a new chat
     * resolves the active Profile from (#552).
     */
    suspend fun hermesActiveProfileName(): String? = client.hermesActiveProfileName()
        ?.trim()
        ?.takeIf { it.isNotBlank() && it != "custom" }

    suspend fun usage(sessionId: String): SessionUsageResponse = client.sessionUsage(sessionId)

    /**
     * The open approval on one chat, if any (iOS `client.approvalPending`). Read-only: the
     * sessions list only asks so its row can say "Approval".
     */
    suspend fun approvalPending(sessionId: String): ApprovalPendingResponse = client.approvalPending(sessionId)

    /** The open question on one chat, if any (iOS `client.clarifyPending`). */
    suspend fun clarificationPending(sessionId: String): ClarificationPendingResponse =
        client.clarifyPending(sessionId)

    suspend fun rename(sessionId: String, title: String): SessionMutationResponse {
        val cacheGeneration = cacheOwnership.generation(serverUrl)
        val response = client.renameSession(sessionId, title)
        if (response.isConfirmedMutation()) {
            cacheOwnership.writeIfCurrent(serverUrl, cacheGeneration) {
                cacheDao.updateSessionTitle(serverUrl, sessionId, title)
            }
        }
        return response
    }

    /** Mirrors a rename the host confirmed over the socket into the offline cache. */
    suspend fun cacheSessionTitle(sessionId: String, title: String) {
        val cacheGeneration = cacheOwnership.generation(serverUrl)
        cacheOwnership.writeIfCurrent(serverUrl, cacheGeneration) {
            cacheDao.updateSessionTitle(serverUrl, sessionId, title)
        }
    }

    suspend fun clear(sessionId: String): SessionClearResponse {
        val response = client.clearSession(sessionId)
        if (response.isConfirmedMutation()) {
            cacheOwnership.invalidateAndClear(serverUrl) {
                cacheDao.deleteCachedSessionMessages(serverUrl, sessionId)
            }
        }
        return response
    }

    suspend fun delete(sessionId: String, relatedRoot: String? = null): SessionMutationResponse {
        val response = client.deleteSession(sessionId)
        if (response.isConfirmedMutation()) cacheDeletedSession(sessionId, relatedRoot)
        return response
    }

    /** Mirrors a delete the host confirmed over the socket into the offline cache. */
    suspend fun cacheDeletedSession(sessionId: String, relatedRoot: String? = null) {
        cacheOwnership.invalidateAndClear(serverUrl) {
            cacheDao.purgeSession(serverUrl, sessionId)
            val root = relatedRoot?.takeIf { it.isNotBlank() && it != sessionId }
            if (root != null) cacheDao.purgeSession(serverUrl, root)
        }
    }

    /**
     * A Profile the host roster no longer lists leaves the offline cache (#1721, iOS
     * `BotInbox.reload` -> `CacheStore.removeHermesBotChats`): its cached sessions and transcripts
     * go and writers already attached are revoked, so a first history read can't write back.
     */
    suspend fun removeCachedProfile(profile: String) {
        if (profile.isBlank()) return
        cacheOwnership.invalidateAndClear(serverUrl) {
            cacheDao.purgeProfile(serverUrl, profile)
        }
    }

    suspend fun pin(sessionId: String, pinned: Boolean): SessionMutationResponse {
        val cacheGeneration = cacheOwnership.generation(serverUrl)
        val response = client.pinSession(sessionId, pinned)
        if (response.isConfirmedMutation()) {
            cacheOwnership.writeIfCurrent(serverUrl, cacheGeneration) {
                cacheDao.updateSessionPinned(serverUrl, sessionId, pinned)
            }
        }
        return response
    }

    suspend fun archive(sessionId: String, archived: Boolean): SessionMutationResponse {
        val cacheGeneration = cacheOwnership.generation(serverUrl)
        val response = client.archiveSession(sessionId, archived)
        if (response.isConfirmedMutation()) {
            cacheOwnership.writeIfCurrent(serverUrl, cacheGeneration) {
                cacheDao.updateSessionArchived(serverUrl, sessionId, archived)
            }
        }
        return response
    }

    suspend fun move(sessionId: String, projectId: String?): SessionMutationResponse {
        val cacheGeneration = cacheOwnership.generation(serverUrl)
        val response = try {
            client.moveSession(sessionId, projectId)
        } catch (error: ApiError.Http) {
            // iOS `SessionMutator.move` (`SessionMutator.swift:71-85`): only a 503 carrying the
            // host's JSON error payload is the documented "session is busy (streaming)" refusal;
            // a proxy or tunnel 503 has no JSON body and keeps the generic connectivity copy.
            if (error.statusCode == 503 && error.serverMessage != null) throw SessionMoveWhileStreaming()
            throw error
        }
        if (response.isConfirmedMutation()) {
            cacheOwnership.writeIfCurrent(serverUrl, cacheGeneration) {
                cacheDao.updateSessionProject(serverUrl, sessionId, projectId)
            }
        }
        return response
    }
    suspend fun branch(sessionId: String, title: String? = null): SessionBranchResponse = client.branchSession(sessionId, title = title)

    /**
     * Imports a CLI or messaging session into the WebUI session store, matching
     * hermes-webui's `_openSidebarSession` before navigating to it.
     */
    suspend fun importExternalSession(sessionId: String): SessionDetail? =
        client.importCliSession(sessionId).session

    /** The canonical detail route, used when an import fails but the session may already exist. */
    suspend fun sessionDetail(sessionId: String): SessionDetail? =
        client.session(sessionId, includeMessages = false, limit = null).session

    /** Refreshes one cached row after an import returned authoritative metadata. */
    suspend fun cacheSessionSummary(session: SessionSummary) {
        val entity = CachedSessionEntity.from(serverUrl, session) ?: return
        val cacheGeneration = cacheOwnership.generation(serverUrl)
        cacheOwnership.writeIfCurrent(serverUrl, cacheGeneration) {
            cacheDao.upsertSessions(listOf(entity))
        }
    }

    /** Refreshes the cached list rows a Hermes host's pages carry, in one write. */
    suspend fun cacheSessionSummaries(sessions: List<SessionSummary>) {
        val entities = sessions.mapNotNull { CachedSessionEntity.from(serverUrl, it) }
        if (entities.isEmpty()) return
        val cacheGeneration = cacheOwnership.generation(serverUrl)
        cacheOwnership.writeIfCurrent(serverUrl, cacheGeneration) {
            cacheDao.upsertSessions(entities)
        }
    }

    /**
     * Copies a session through `/api/session/duplicate`, which deep-copies `messages` *and*
     * `tool_calls`, carries the token and cost counters over, and leaves the copy a root
     * session. The server names the copy itself (`title + " (copy)"`) and answers with the whole
     * duplicated session, so no title is sent and no second fetch follows — exactly what
     * `/api/session/branch` got wrong for a menu item labelled Duplicate (iOS `SessionMutator.duplicate`,
     * `SessionMutator.swift:87-113`).
     */
    suspend fun duplicate(sessionId: String): SessionDuplicateResult {
        val response = client.duplicateSession(sessionId)
        val duplicate = response.session
            ?: return SessionDuplicateResult(errorMessage = "The server did not return the duplicated session.")
        return SessionDuplicateResult(session = duplicate.toSummary())
    }

    suspend fun exportSession(sessionId: String, format: SessionExportFormat, fallbackTitle: String?): SessionExportFile =
        client.exportSession(sessionId, format, fallbackTitle, exportDirectoryProvider?.invoke())

    private suspend fun loadCachedSessions(
        includeArchived: Boolean,
        now: Long,
        cacheGeneration: Long,
    ): SessionPage? = cacheOwnership.readIfCurrent(serverUrl, cacheGeneration) {
        val allSessions = cacheDao.cachedSessions(serverUrl, now, includeArchived = true).map { it.toSummary() }
        if (allSessions.isEmpty()) {
            null
        } else {
            SessionPage(
                sessions = allSessions.filter { includeArchived || it.archived != true },
                archivedCount = allSessions.count { it.archived == true },
            )
        }
    }
}

private const val ARCHIVED_SYNC_LIMIT = 2_000

private fun Throwable.isCacheFallbackEligible(): Boolean = when (this) {
    is ApiError.Network -> true
    is ApiError.Http -> statusCode in setOf(408, 502, 503, 504)
    else -> false
}

private fun SessionDetail.toSummary(): SessionSummary = SessionSummary(
    sessionId = sessionId,
    title = title,
    workspace = workspace,
    model = model,
    modelProvider = modelProvider,
    messageCount = messageCount ?: messages?.size,
    createdAt = createdAt,
    updatedAt = updatedAt,
    lastMessageAt = lastMessageAt,
    pinned = pinned,
    archived = archived,
    projectId = projectId,
    profile = profile,
    inputTokens = inputTokens,
    outputTokens = outputTokens,
    estimatedCost = estimatedCost,
    activeStreamId = activeStreamId,
    isStreaming = isStreaming,
    isCliSession = isCliSession,
    sourceTag = sourceTag,
    rawSource = rawSource,
    sessionSource = sessionSource,
    sourceLabel = sourceLabel,
    parentSessionId = parentSessionId,
    relationshipType = relationshipType,
    readOnly = readOnly,
    isReadOnly = isReadOnly,
)
