package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.model.ChatMessage
import com.uzairansar.hermex.core.model.ChatMessagePageMerger
import com.uzairansar.hermex.core.model.ChatStartRequest
import com.uzairansar.hermex.core.model.CompressionAnchorResolver
import com.uzairansar.hermex.core.model.CompressionReferenceCard
import com.uzairansar.hermex.core.model.ContextWindowSnapshot
import com.uzairansar.hermex.core.model.HermesContextBreakdown
import com.uzairansar.hermex.core.model.HermesSessionSearchResult
import com.uzairansar.hermex.core.model.HERMES_TRANSCRIPT_PAGE_SIZE
import com.uzairansar.hermex.core.model.ApprovalChoice
import com.uzairansar.hermex.core.model.ApprovalPendingResponse
import com.uzairansar.hermex.core.model.ApprovalRespondResponse
import com.uzairansar.hermex.core.model.ClarificationPendingResponse
import com.uzairansar.hermex.core.model.ClarificationRespondResponse
import com.uzairansar.hermex.core.model.DirectoryListResponse
import com.uzairansar.hermex.core.model.FileResponse
import com.uzairansar.hermex.core.model.ModelSummary
import com.uzairansar.hermex.core.model.NewSessionRequest
import com.uzairansar.hermex.core.model.PersonalitySummary
import com.uzairansar.hermex.core.model.ProfilesResponse
import com.uzairansar.hermex.core.model.ProfileSwitchResponse
import com.uzairansar.hermex.core.model.ProfileSummary
import com.uzairansar.hermex.core.model.ReasoningResponse
import com.uzairansar.hermex.core.model.SessionDetail
import com.uzairansar.hermex.core.model.SessionMutationResponse
import com.uzairansar.hermex.core.model.SessionRowResponse
import com.uzairansar.hermex.core.model.SessionStatusResponse
import com.uzairansar.hermex.core.model.SessionSummary
import com.uzairansar.hermex.core.model.SkillSummary
import com.uzairansar.hermex.core.model.ToolCallGroup
import com.uzairansar.hermex.core.model.ToolCallGroupResolver
import com.uzairansar.hermex.core.model.TranscribeResponse
import com.uzairansar.hermex.core.model.TranscriptMediaReference
import com.uzairansar.hermex.core.model.UploadResponse
import com.uzairansar.hermex.core.model.WorkspacesResponse
import com.uzairansar.hermex.core.runSuspendCatching
import com.uzairansar.hermex.core.model.compressionAnchorMetadata
import com.uzairansar.hermex.core.model.contextWindowSnapshot
import com.uzairansar.hermex.core.model.hasOlderMessages
import com.uzairansar.hermex.core.model.isConfirmedMutation
import com.uzairansar.hermex.core.model.resolvedMessagesOffset
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.HermesMediaFile
import com.uzairansar.hermex.core.network.ApiError
import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.core.network.SseEvent
import com.uzairansar.hermex.core.network.SseReplayCursor
import com.uzairansar.hermex.core.network.SseStreamClient
import com.uzairansar.hermex.data.db.CacheDao
import com.uzairansar.hermex.data.db.CachedMessageEntity
import com.uzairansar.hermex.data.db.CachedSessionEntity
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.data.transport.ChatHostSessionPolicy
import com.uzairansar.hermex.data.transport.ChatHostTransport
import com.uzairansar.hermex.data.transport.FileAttachReply
import com.uzairansar.hermex.data.transport.HermesChatConfigWire
import com.uzairansar.hermex.data.transport.HermesComposerSnapshot
import com.uzairansar.hermex.data.transport.HermesSessionWriteReply
import com.uzairansar.hermex.data.transport.HermesSessionWriteWire
import com.uzairansar.hermex.data.transport.HostCallReply
import com.uzairansar.hermex.data.transport.HostChatSession
import com.uzairansar.hermex.data.transport.HostSessionOpenResult
import com.uzairansar.hermex.data.transport.HostSessionSnapshot
import com.uzairansar.hermex.data.transport.HostSessionState
import com.uzairansar.hermex.data.transport.ServerRequestReply
import com.uzairansar.hermex.transport.HermesCalls
import com.uzairansar.hermex.transport.HermesEvent
import com.uzairansar.hermex.transport.HermesHostCallFailure
import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesModelPick
import com.uzairansar.hermex.transport.HermesNetworkPath
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesSessionWrite
import com.uzairansar.hermex.transport.HermesSessionWrites
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

private const val MESSAGE_PAGE_LIMIT = 50
private val HOST_WINDOWS_ABSOLUTE = Regex("[A-Za-z]:[\\\\/].*")

/** The answer while the flag is off: no session exists to report on. */
private val IDLE_HOST_SESSION_STATE: StateFlow<HostSessionState> =
    MutableStateFlow<HostSessionState>(HostSessionState.Idle).asStateFlow()

/** No resume has been read: the flag is off, nothing attached, or the session closed. */
private val NO_HOST_SESSION_SNAPSHOT: StateFlow<HostSessionSnapshot?> =
    MutableStateFlow<HostSessionSnapshot?>(null).asStateFlow()

data class ChatSessionSnapshot(
    val messages: List<ChatMessage>,
    val messagesOffset: Int = 0,
    val hasOlderMessages: Boolean = false,
    val compressionReferenceCard: CompressionReferenceCard? = null,
    val completedToolCallGroups: List<ToolCallGroup> = emptyList(),
    val contextWindowSnapshot: ContextWindowSnapshot? = null,
    val title: String? = null,
    val workspace: String? = null,
    val model: String? = null,
    val modelProvider: String? = null,
    val profile: String? = null,
    val activeStreamId: String? = null,
    val isStreaming: Boolean = false,
    /** `session_source` as the host stamped it; "fork" is the only value the row reads. */
    val sessionSource: String? = null,
    /** The chat this one was forked from, when the host named one. */
    val parentSessionId: String? = null,
)

data class ChatSessionConfiguration(
    val workspace: String? = null,
    val model: String? = null,
    val modelProvider: String? = null,
)

/**
 * A guarded model change the host asked to confirm first (iOS `BotChatControls.Confirmation`):
 * nothing was written, [confirmMessage] is the host's own wording, and [confirmToken] is the
 * `confirm` token a canonical `session.mutate` resend must carry (nil on the legacy `config.set`
 * arm, which resends with `confirm_expensive_model: true`).
 */
class ModelConfirmationRequiredException(
    val confirmMessage: String,
    val confirmToken: String?,
) : Exception(confirmMessage)

data class ChatSessionClearResult(
    val snapshot: ChatSessionSnapshot? = null,
    val error: String? = null,
)

/**
 * The chat's data layer.
 *
 * Two transports live here and only one of them is on: the SSE stream the chat has always
 * used, and — behind [hostSocketsEnabled] — the host WebSocket from `:core:hermes-transport`.
 * The socket path is attach / stream / detach around [openHostSession], [hostSessionEvents]
 * and [closeHostSession]; it never takes over `send` or `stream`, so a build with the flag
 * off behaves exactly as it did before F3 (issue #2).
 */
class ChatRepository(
    private val client: HermesApiClient,
    private val cacheDao: CacheDao,
    private val cacheOwnership: ServerCacheOwnership,
    private val sse: SseStreamClient,
    private val hostTransport: ChatHostTransport? = null,
    private val hostSocketsEnabled: Boolean = ChatHostSessionPolicy.ENABLED_BY_DEFAULT,
    hostSessionScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    /**
     * The device's network path (iOS `NetworkPathSnapshot`) — a handover probes the open host
     * socket instead of waiting out the heartbeat. Empty when the platform cannot report one.
     */
    private val networkPaths: Flow<HermesNetworkPath> = emptyFlow(),
    /** True for a Hermes dashboard host (iOS `ServerKind.hermes`), false for a webui. */
    isHermesHost: Boolean = client.isHermesDashboard,
    /** True for the gateway Webapp of a Hermes 1.0 host (`HermesGatewayKind.Webapp`, #545). */
    isHermesWebapp: Boolean = false,
    /** The session writes over `/api/ws` on a Hermes host; null keeps the webui REST routes. */
    private val sessionWrites: HermesSessionWriteWire? = null,
    /** The composer reads over `/api/ws` on a Hermes host; null degrades to empty composer data. */
    private val chatConfig: HermesChatConfigWire? = null,
    /** A host-socket drop, so the connection re-reads its public socket shape on the next dial (#1931). */
    private val onSocketDropped: () -> Unit = {},
) {
    val serverUrl: String = client.baseUrl.toString()
    val isHermesHost: Boolean = isHermesHost
    val isHermesWebapp: Boolean = isHermesWebapp
    private val hermesCursors = ConcurrentHashMap<String, String>()
    @Volatile private var lastHostProfile: String? = null
    private val streamEventIds = ConcurrentHashMap<String, String>()
    private val streamCacheGenerations = ConcurrentHashMap<String, Long>()

    /**
     * The chat's hold on the host socket, or null while the flag is off — in which case nothing
     * is dialled and the SSE path stays the only transport.
     */
    private val hostSession: HostChatSession? = when {
        !hostSocketsEnabled || hostTransport == null -> null
        else -> HostChatSession(
            hostTransport,
            hostSessionScope,
            networkPaths = networkPaths,
            onSocketDropped = onSocketDropped,
        )
    }

    suspend fun loadCachedSessionSnapshot(sessionId: String): ChatSessionSnapshot? =
        loadCachedSessionSnapshot(
            sessionId = sessionId,
            now = System.currentTimeMillis(),
            operationGeneration = cacheOwnership.generation(serverUrl),
        )

    /**
     * The session list's cached row for [sessionId], or null when the list never held it.
     *
     * The fork row reads the parent's title from here instead of fetching it, the way iOS
     * looks the parent up in the list it already has (`ChatView.updateForkOrigin`).
     */
    suspend fun cachedSession(sessionId: String): SessionSummary? =
        cacheOwnership.readIfCurrent(serverUrl, cacheOwnership.generation(serverUrl)) {
            cacheDao.cachedSessions(serverUrl, System.currentTimeMillis(), includeArchived = true)
                .firstOrNull { it.sessionId == sessionId }
                ?.toSummary()
        }

    suspend fun loadSessionSnapshot(sessionId: String, profile: String? = null): ResultState<ChatSessionSnapshot> {
        val operationGeneration = cacheOwnership.generation(serverUrl)
        val now = System.currentTimeMillis()
        return try {
            if (isHermesHost && sessionId.isNotBlank()) {
                return loadHermesSessionSnapshot(sessionId, profile, now, operationGeneration)
            }
            val session = client.session(sessionId).session
                ?: throw ApiError.InvalidResponse("The server did not return this conversation.")
            val messages = session.messages.orEmpty()
            cacheSessionSnapshot(sessionId, session, messages, now, operationGeneration)
            ResultState.Data(snapshotFromSession(session))
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            if (error is ApiError.Unauthorized) return ResultState.Error(error.userMessage(), error)
            if (error is ApiError.Http && error.statusCode == 404) {
                cacheOwnership.writeIfCurrent(serverUrl, operationGeneration) {
                    cacheDao.purgeSession(serverUrl, sessionId)
                }
                return ResultState.Error(error.userMessage(), error)
            }
            if (!error.isChatCacheFallbackEligible()) return ResultState.Error(error.userMessage(), error)
            val cached = loadCachedSessionSnapshot(sessionId, now, operationGeneration)
                ?: return ResultState.Error(error.userMessage(), error)
            ResultState.Data(cached, fromCache = true)
        }
    }

    /**
     * One transcript page from a Hermes host (`GET /api/sessions/{key}/messages`, iOS
     * `HermesREST.sessionMessages`). The host's page is newest-first in `order=latest` paging but
     * chronological inside the page; `next_cursor` is remembered for the older-page read.
     */
    private suspend fun loadHermesSessionSnapshot(
        sessionId: String,
        profile: String?,
        now: Long,
        operationGeneration: Long,
    ): ResultState<ChatSessionSnapshot> {
        val resolvedProfile = resolveHostProfileForChat(profile)
        val page = client.hermesSessionMessages(
            key = sessionId,
            profile = resolvedProfile,
            limit = HERMES_TRANSCRIPT_PAGE_SIZE,
            offset = 0,
            order = "latest",
            includeCompacted = true,
        )
        val messages = page.messages.orEmpty()
        val nextCursor = page.pagination?.nextCursor?.trim()?.takeIf { it.isNotEmpty() }
        if (nextCursor != null) hermesCursors[sessionId] = nextCursor else hermesCursors.remove(sessionId)
        val hasMore = page.pagination?.hasMore ?: (messages.size >= HERMES_TRANSCRIPT_PAGE_SIZE)
        replaceCachedMessages(sessionId, messages, now, operationGeneration)
        val cached = cachedSession(sessionId)
        return ResultState.Data(
            ChatSessionSnapshot(
                messages = messages,
                messagesOffset = if (hasMore) messages.size else 0,
                hasOlderMessages = hasMore,
                title = cached?.title,
                workspace = cached?.workspace,
                model = cached?.model,
                modelProvider = cached?.modelProvider,
                profile = page.profile?.trim()?.takeIf { it.isNotBlank() } ?: resolvedProfile,
                sessionSource = cached?.sessionSource,
                parentSessionId = cached?.parentSessionId,
            ),
        )
    }

    /**
     * The Profile a Hermes host call travels under: the caller's choice, else the last one this
     * repository resolved, else `/api/profiles/active`, else the roster's active/default row.
     * Never null, so a transcript read always reaches the host.
     */
    suspend fun resolveHostProfile(requested: String? = null): String? {
        requested?.trim()?.takeIf { it.isNotBlank() }?.let { name ->
            lastHostProfile = name
            return name
        }
        lastHostProfile?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
        val active = runSuspendCatching { client.hermesActiveProfile() }.getOrNull()
            ?.trim()
            ?.takeIf { it.isNotBlank() }
        if (active != null) {
            lastHostProfile = active
            return active
        }
        val roster = runSuspendCatching { client.profiles() }.getOrNull()
        val name = roster?.active?.trim()?.takeIf { it.isNotBlank() }
            ?: roster?.profiles?.firstOrNull { it.isActive == true }?.name?.trim()?.takeIf { it.isNotBlank() }
            ?: roster?.profiles?.firstOrNull { it.isDefault == true }?.name?.trim()?.takeIf { it.isNotBlank() }
            ?: roster?.profiles?.firstOrNull()?.name?.trim()?.takeIf { it.isNotBlank() }
        return name
    }

    private suspend fun resolveHostProfileForChat(requested: String?): String =
        resolveHostProfile(requested)?.takeIf { it.isNotBlank() } ?: HermesSessionWrites.DEFAULT_PROFILE

    /**
     * The chat composer's host data on a Hermes dashboard: `/api/ws` `profiles.list`,
     * `projects.tree`, `commands.catalog` and `model.options` when the socket wire is wired,
     * with every piece optional. The REST `/api/profiles` roster is the one fallback because it
     * exists on hermes-agent 1.0; models, workspaces and commands never touch the webui routes.
     */
    suspend fun loadHermesComposerConfig(
        profileHint: String? = null,
        sessionId: String = "",
    ): HermesComposerSnapshot {
        val wire = chatConfig
        // The chat's own Profile when it has one (an open session), else the host's active one:
        // `profiles.list` carries no active mark on hermes-agent 1.0.6, so the REST read iOS
        // makes (`wire.currentProfile()` -> /api/profiles/active -> `current`) is the truth (#552).
        val hint = profileHint?.trim()?.takeIf { it.isNotBlank() }
            ?: runSuspendCatching { client.hermesActiveProfileName() }
                .getOrNull()
                ?.trim()
                ?.takeIf { it.isNotBlank() && it != "custom" }
        val snapshot = if (wire != null) {
            runSuspendCatching {
                wire.read(hint, sessionId)
            }.getOrNull() ?: HermesComposerSnapshot()
        } else {
            HermesComposerSnapshot()
        }
        val profiles = snapshot.profiles
            ?: runSuspendCatching { client.profiles() }.getOrNull()
            ?: ProfilesResponse(profiles = emptyList(), active = null)
        val active = profiles.active?.trim()?.takeIf { it.isNotBlank() }
            ?: profiles.profiles?.firstOrNull { it.isActive == true }?.name?.trim()?.takeIf { it.isNotBlank() }
            ?: hint
            ?: profiles.profiles?.firstOrNull { it.isDefault == true }?.name?.trim()?.takeIf { it.isNotBlank() }
            ?: profiles.profiles?.firstOrNull()?.name?.trim()?.takeIf { it.isNotBlank() }
        active?.let { lastHostProfile = it }
        return snapshot.copy(
            profiles = if (profiles.active.isNullOrBlank() && active != null) profiles.copy(active = active) else profiles,
            workspaces = snapshot.workspaces ?: WorkspacesResponse(workspaces = emptyList()),
        )
    }

    suspend fun snapshotFromCompletedSession(
        sessionId: String,
        session: SessionDetail,
        streamId: String? = null,
        turnTokensPerSecond: Double? = null,
    ): ChatSessionSnapshot {
        val operationGeneration = streamId?.let(streamCacheGenerations::remove)
            ?: cacheOwnership.generation(serverUrl)
        val messages = session.messages.orEmpty().withLatestAssistantResponseSpeed(turnTokensPerSecond)
        val now = System.currentTimeMillis()
        val resolvedSessionId = session.sessionId?.takeIf { it.isNotBlank() } ?: sessionId
        replaceCachedMessages(resolvedSessionId, messages, now, operationGeneration)
        return snapshotFromSession(session, messagesOverride = messages)
    }

    suspend fun cacheMessages(sessionId: String, messages: List<ChatMessage>) {
        replaceCachedMessages(sessionId, messages)
    }

    suspend fun send(
        sessionId: String?,
        message: String,
        model: ModelSummary? = null,
        profile: ProfileSummary? = null,
        profileName: String? = null,
        explicitModelPick: Boolean = false,
        attachments: List<UploadResponse> = emptyList(),
        workspace: String? = null,
    ): String? {
        // A Hermes dashboard has no `/api/chat/start` (its StaticFiles mount answers 405, #634):
        // its sends go over `/api/ws` (`prompt.submit`), never this webui REST route.
        if (isHermesHost) throw ApiError.InvalidResponse("Reconnect to the server to send a message.")
        val operationGeneration = cacheOwnership.generation(serverUrl)
        val streamId = client.chatStart(
            ChatStartRequest(
                sessionId = sessionId,
                message = message,
                workspace = workspace,
                model = model?.id ?: model?.name,
                modelProvider = model?.provider,
                profile = profile?.name ?: profile?.displayName ?: profileName,
                explicitModelPick = explicitModelPick,
                attachments = attachments.ifEmpty { null },
            ),
        ).streamId
        streamId?.let { streamCacheGenerations[it] = operationGeneration }
        return streamId
    }

    fun stream(streamId: String, replayAfterSeq: Int? = null): Flow<SseEvent> =
        sse.stream(client.streamUrl(streamId, replayAfterSeq)) { eventId ->
            streamEventIds[streamId] = eventId
        }

    /** True when this repository was built with the host socket path switched on. */
    val canOpenHostSession: Boolean get() = hostSession != null

    /** The host session's state; `Idle` while the flag is off or nothing is attached. */
    val hostSessionState: StateFlow<HostSessionState>
        get() = hostSession?.state ?: IDLE_HOST_SESSION_STATE

    /**
     * The last `session.resume` reply's snapshot, `inflight` included: what the chat rebuilds a
     * failed turn's outcome row from after a reattach (iOS `HermesChatActivity.readSnapshot`).
     * Null while the flag is off, before the first reply, and once the session closes.
     */
    val hostSessionSnapshot: StateFlow<HostSessionSnapshot?>
        get() = hostSession?.snapshot ?: NO_HOST_SESSION_SNAPSHOT

    /**
     * Opens the host socket and attaches [sessionId] on [profile] (iOS `BotClient.connect()`:
     * `gateway.ready`, then `session.resume`). [omitMessages] says the local transcript already
     * covers the session, so the host may answer without the message list.
     *
     * Fails with [ChatHostSessionPolicy.DISABLED_REASON] while the flag is off; the SSE path is
     * then the caller's only transport and needs no cleanup. Re-opening an attached session is
     * a no-op.
     */
    suspend fun openHostSession(
        sessionId: String,
        profile: String,
        omitMessages: Boolean = false,
    ): ResultState<Unit> {
        val session = hostSession ?: return ResultState.Error(ChatHostSessionPolicy.DISABLED_REASON)
        return when (val result = session.open(sessionId, profile, omitMessages)) {
            HostSessionOpenResult.Attached -> ResultState.Data(Unit)
            is HostSessionOpenResult.Failed -> ResultState.Error(result.reason)
        }
    }

    /** Detaches the host session and closes the socket; the SSE path is left alone. */
    fun closeHostSession() {
        hostSession?.close()
    }

    /**
     * Writes one call on the attached host session's socket — an approval or clarify answer
     * (`approval.respond`, `clarify.respond`). False when no session is attached or the socket
     * cannot carry it, which the caller must show rather than swallow.
     */
    fun sendOnHostSocket(method: String, params: JsonObject): Boolean =
        hostSession?.send(method, params) ?: false

    /**
     * Host events of the attached session — `message.delta`, `message.complete`, tool events,
     * approval and clarify prompts — in arrival order, without the duplicates a rebuild
     * replays. Empty while the flag is off or no session is attached.
     */
    fun hostSessionEvents(): Flow<HermesEvent> = hostSession?.events ?: emptyFlow()

    /**
     * Each accepted attach's `session.resume` snapshot, `pending` included (iOS
     * `conversationDidReadSnapshot`). Emitted per attach and per reconnect, so the chat reads
     * the host's queued admissions and a turn it lost across a restart even after a kill
     * (#235). Empty while the flag is off or no session is attached.
     */
    fun hostSessionAttachSnapshots(): Flow<JsonObject> = hostSession?.attachSnapshots ?: emptyFlow()

    /**
     * Server→client requests the attached session must answer (`sudo`, `secret`, a Desktop
     * task), in arrival order. Empty while the flag is off or no session is attached.
     */
    fun hostServerRequests(): Flow<HermesServerFrame.ServerRequest> =
        hostSession?.serverRequests ?: emptyFlow()

    /**
     * Answers the host's server request [requestId] with a bare JSON-RPC response frame. False
     * when no session is attached or the socket cannot carry it, which the card shows rather
     * than swallow.
     */
    fun respondToHostRequest(requestId: String, result: JsonObject): Boolean =
        hostSession?.respondToRequest(requestId, result) ?: false

    /**
     * Writes a server-request answer that expects a receipt (`request.answer`,
     * `approval.respond`, a batch's `clarify.lock`) and returns the host's reply (iOS
     * `HermesGateway.send`). [ServerRequestReply.Uncertain] when no session is attached or the
     * socket cannot carry it, so the card warns instead of claiming the answer landed.
     */
    suspend fun answerHostServerRequest(method: String, params: JsonObject): ServerRequestReply =
        hostSession?.answerRequest(method, params) ?: ServerRequestReply.Uncertain

    /**
     * Writes one call on the attached host session's socket and returns the host's receipt,
     * a refusal's code included — Retry's `session.mutate {rewind}` is the caller (#261).
     * [HostCallReply.Uncertain] when the flag is off or nothing is attached.
     */
    suspend fun callHostSocket(method: String, params: JsonObject): HostCallReply =
        hostSession?.call(method, params) ?: HostCallReply.Uncertain

    /**
     * What fills a Hermes chat's context window (iOS `HermesChatTurnCoordinator.readContextBreakdown`,
     * #1933): `session.context_breakdown` on the chat's socket, read as a tolerant breakdown. A
     * refusal, a lost socket or a reply that is not an object is null, which the popover shows as
     * "Breakdown unavailable" while the usage totals stay.
     */
    suspend fun readContextBreakdown(sessionId: String, profile: String): HermesContextBreakdown? {
        val reply = callHostSocket(
            HermesMethod.SessionContextBreakdown,
            HermesCalls.sessionContextBreakdown(sessionId, profile),
        )
        val result = (reply as? HostCallReply.Replied)?.result ?: return null
        return HermesContextBreakdown.fromReply(result)
    }

    suspend fun cancel(streamId: String) = client.chatCancel(streamId).also {
        streamCacheGenerations.remove(streamId)
    }
    suspend fun chatStreamStatus(streamId: String): SessionStatusResponse = client.chatStreamStatus(streamId)
    fun replayAfterSeq(streamId: String): Int? = SseReplayCursor.afterSeqFromEventId(streamEventIds[streamId])
    fun clearStreamCursor(streamId: String) {
        streamEventIds.remove(streamId)
        streamCacheGenerations.remove(streamId)
    }
    suspend fun steer(sessionId: String, text: String) = client.chatSteer(sessionId, text)
    suspend fun startBtw(sessionId: String, question: String) = client.startBtw(sessionId, question)
    suspend fun startBackground(sessionId: String, prompt: String) = client.startBackground(sessionId, prompt)
    suspend fun backgroundStatus(sessionId: String) = client.backgroundStatus(sessionId)
    suspend fun submitGoal(
        sessionId: String,
        args: String,
        workspace: String?,
        model: ModelSummary?,
        profile: ProfileSummary?,
    ) =
        client.submitGoal(
            sessionId = sessionId,
            args = args,
            workspace = workspace,
            model = model?.id ?: model?.name,
            modelProvider = model?.provider,
            profile = profile?.name,
        )
    suspend fun compressSession(sessionId: String, focusTopic: String?) = run {
        val operationGeneration = cacheOwnership.generation(serverUrl)
        client.compressSession(sessionId, focusTopic).also { response ->
            if (response.isConfirmedMutation()) {
                response.session?.let { session ->
                    val resolvedSessionId = session.sessionId?.takeIf { it.isNotBlank() } ?: sessionId
                    replaceCachedMessages(resolvedSessionId, session.messages.orEmpty(), generation = operationGeneration)
                }
            }
        }
    }
    suspend fun undoSession(sessionId: String) = client.undoSession(sessionId)
    suspend fun retrySession(sessionId: String) = client.retrySession(sessionId)
    suspend fun renameSession(sessionId: String, title: String): SessionMutationResponse {
        val operationGeneration = cacheOwnership.generation(serverUrl)
        val response = client.renameSession(sessionId, title)
        if (response.isConfirmedMutation()) {
            cacheOwnership.writeIfCurrent(serverUrl, operationGeneration) {
                cacheDao.updateSessionTitle(serverUrl, sessionId, title)
            }
        }
        return response
    }
    suspend fun branchSession(sessionId: String, title: String? = null, keepCount: Int? = null): SessionDuplicateResult {
        if (isHermesHost) {
            return branchHermesSession(sessionId, title, keepCount)
        }
        val response = client.branchSession(sessionId, keepCount = keepCount, title = title)
        val branchId = response.sessionId?.takeIf { it.isNotBlank() }
            ?: return SessionDuplicateResult(errorMessage = response.error ?: "The server did not return the forked session ID.")
        val branch = client.session(branchId, includeMessages = false, limit = null).session
            ?: return SessionDuplicateResult(errorMessage = "The server did not return the forked session.")
        return SessionDuplicateResult(session = branch.toSummary())
    }

    private suspend fun branchHermesSession(
        sessionId: String,
        title: String?,
        keepCount: Int?,
    ): SessionDuplicateResult {
        val writes = sessionWrites
            ?: return SessionDuplicateResult(errorMessage = "Not connected to the host.")
        val request = runCatching {
            HermesSessionWrites.request(
                HermesSessionWrite.Branch(
                    sessionId = sessionId,
                    name = title?.trim()?.takeIf { it.isNotBlank() },
                    count = keepCount?.takeIf { it > 0 },
                ),
            )
        }.getOrNull() ?: return SessionDuplicateResult(errorMessage = "Could not branch the session.")
        return when (val reply = writes.call(request)) {
            is HermesSessionWriteReply.Answered -> {
                val branchId = hermesSessionIdFrom(reply.result)
                    ?: return SessionDuplicateResult(errorMessage = "The server did not return the forked session ID.")
                SessionDuplicateResult(
                    session = SessionSummary(
                        sessionId = branchId,
                        title = title?.trim()?.takeIf { it.isNotBlank() },
                        profile = lastHostProfile,
                    ),
                )
            }

            is HermesSessionWriteReply.Refused -> SessionDuplicateResult(
                errorMessage = hermesWriteFailureMessage(reply.failure),
            )

            HermesSessionWriteReply.NotConnected -> SessionDuplicateResult(
                errorMessage = "Not connected to the host.",
            )
        }
    }

    /**
     * The host's session search for one Profile (iOS `wire.searchSessions(query:profile:)`, `/resume`
     * in a Hermes chat #1053): its matches, read for a title to open.
     */
    suspend fun searchHostSessions(query: String, profile: String): List<HermesSessionSearchResult> =
        client.hermesSearchSessions(query, profile, scheduled = false)

    /**
     * One stored session row on the Hermes host by its exact key (iOS `wire.sessionRow`,
     * `HermesSessionLookup.swift:105`, `/resume <id>` #1798). Null when the host has no such row
     * or answers one whose id is not the requested key.
     */
    suspend fun hostSessionRow(profile: String, key: String): SessionRowResponse? {
        val row = client.sessionRow(profile, key) ?: return null
        return row.takeIf { it.id == key }
    }

    suspend fun sessionYolo(sessionId: String) = client.sessionYolo(sessionId)
    suspend fun setSessionYolo(sessionId: String, enabled: Boolean) = client.setSessionYolo(sessionId, enabled)

    suspend fun truncateSessionSnapshot(sessionId: String, keepCount: Int): ChatSessionSnapshot {
        val response = client.truncateSession(sessionId, keepCount)
        val session = response.session
            ?: throw ApiError.InvalidResponse("The server did not return the truncated session.")
        val messages = session.messages
            ?: throw ApiError.InvalidResponse("The server did not return the truncated transcript.")
        val resolvedSessionId = session.sessionId?.takeIf { value -> value.isNotBlank() } ?: sessionId
        replaceCachedMessagesAfterMutation(resolvedSessionId, messages)
        return snapshotFromSession(session)
    }

    suspend fun clearSessionSnapshot(sessionId: String): ChatSessionClearResult {
        val response = client.clearSession(sessionId)
        val error = response.error?.trim()?.takeIf { it.isNotBlank() }
        if (!response.isConfirmedMutation()) {
            return ChatSessionClearResult(error = error ?: "The server could not clear this conversation.")
        }

        val session = response.session
            ?: return ChatSessionClearResult(error = "The server did not return the cleared session.")
        val clearedMessages = session.messages.orEmpty()
        val resolvedSessionId = session.sessionId?.takeIf { it.isNotBlank() } ?: sessionId
        replaceCachedMessagesAfterMutation(resolvedSessionId, clearedMessages)
        return ChatSessionClearResult(snapshot = snapshotFromSession(session, messagesOverride = clearedMessages))
    }

    suspend fun updateSessionConfiguration(
        sessionId: String,
        workspace: String?,
        model: ModelSummary?,
    ): ChatSessionConfiguration {
        val response = client.updateSession(
            sessionId = sessionId,
            workspace = workspace?.trim()?.takeIf { it.isNotBlank() },
            model = model?.id ?: model?.name,
            modelProvider = model?.provider,
        )
        val session = response.session
            ?: throw ApiError.InvalidResponse("The server did not return the updated session configuration.")
        return ChatSessionConfiguration(
            workspace = session.workspace ?: workspace,
            model = session.model ?: (model?.id ?: model?.name),
            modelProvider = session.modelProvider ?: model?.provider,
        )
    }

    /**
     * A model pick on a Hermes chat whose session is not attached canonically (a pre-1.0 dashboard
     * or a flag-off build): the legacy `config.set {key: model}` over the host socket (iOS
     * `BotChatControls`' non-canonical arm). A canonical session's pick is the fenced
     * `session.mutate {operation: "model"}` ([HermesModelPick], #563); hermes-agent 1.0.6 refuses
     * this legacy verb with `use_session_mutation_model`, whose copy must never reach the screen.
     */
    suspend fun updateHostSessionModel(
        sessionId: String,
        model: ModelSummary,
        profile: String? = null,
        confirmExpensive: Boolean = false,
    ): ChatSessionConfiguration {
        val writes = sessionWrites ?: throw ApiError.InvalidResponse("Not connected to the host.")
        val profileName = resolveHostProfileForChat(profile)
        val modelId = (model.id ?: model.name)?.trim()?.takeIf { it.isNotBlank() }
            ?: throw ApiError.InvalidResponse("The server did not provide a model.")
        val provider = (model.provider ?: model.providerId)?.trim()?.takeIf { it.isNotBlank() }
        val value = if (provider != null) "$modelId --provider $provider --session" else modelId
        val request = HermesHostRequest(
            HermesMethod.ConfigSet,
            HermesCalls.configSet(
                sessionId = sessionId,
                profile = profileName,
                key = "model",
                value = value,
                confirmExpensiveModel = confirmExpensive,
            ),
        )
        return when (val reply = writes.call(request)) {
            is HermesSessionWriteReply.Answered -> {
                val result = reply.result
                val confirmRequired = (result["confirm_required"] as? JsonPrimitive)?.booleanOrNull == true
                if (confirmRequired) {
                    val message = result.textField("confirm_message")
                        ?.takeIf { it.isNotBlank() }
                        ?: "Confirm this model change on the host."
                    if (!confirmExpensive) {
                        throw ModelConfirmationRequiredException(message, confirmToken = null)
                    }
                    throw ApiError.InvalidResponse(message)
                }
                ChatSessionConfiguration(model = modelId, modelProvider = provider)
            }

            is HermesSessionWriteReply.Refused -> throw ApiError.InvalidResponse(
                HermesModelPick.failureMessage(reply.failure.code, reply.failure.reason, reply.failure.detail),
            )

            HermesSessionWriteReply.NotConnected -> throw ApiError.InvalidResponse("Not connected to the host.")
        }
    }

    /** A workspace pick on a Hermes chat: `session.workspace.move` over the host socket (iOS `moveFolder`). */
    suspend fun updateHostSessionWorkspace(
        sessionId: String,
        workspace: String,
        profile: String? = null,
    ): ChatSessionConfiguration {
        val writes = sessionWrites ?: throw ApiError.InvalidResponse("Not connected to the host.")
        val profileName = resolveHostProfileForChat(profile)
        val cwd = workspace.trim().takeIf { it.isNotBlank() }
            ?: throw ApiError.InvalidResponse("The server did not provide a workspace.")
        val request = runCatching {
            HermesCalls.workspaceMoveRequest(profile = profileName, sessionKey = sessionId, cwd = cwd)
        }.getOrNull() ?: throw ApiError.InvalidResponse("Could not change workspace.")
        return when (val reply = writes.call(request)) {
            is HermesSessionWriteReply.Answered -> {
                val resolved = reply.result.textField("cwd") ?: cwd
                ChatSessionConfiguration(workspace = resolved)
            }

            is HermesSessionWriteReply.Refused -> throw ApiError.InvalidResponse(
                hermesWriteFailureMessage(reply.failure),
            )

            HermesSessionWriteReply.NotConnected -> throw ApiError.InvalidResponse("Not connected to the host.")
        }
    }

    suspend fun loadOlderSessionSnapshot(
        sessionId: String,
        before: Int,
        currentMessages: List<ChatMessage>,
        profile: String? = null,
    ): ChatSessionSnapshot {
        if (isHermesHost) {
            return loadOlderHermesSessionSnapshot(sessionId, before, currentMessages, profile)
        }
        val operationGeneration = cacheOwnership.generation(serverUrl)
        val session = client.session(
            id = sessionId,
            includeMessages = true,
            limit = MESSAGE_PAGE_LIMIT,
            before = before,
        ).session ?: throw ApiError.InvalidResponse("The server did not return the requested conversation page.")
        val olderMessages = session.messages
            ?: throw ApiError.InvalidResponse("The server did not return messages for the requested conversation page.")
        val messages = ChatMessagePageMerger.prependOlderMessages(
            olderMessages = olderMessages,
            currentMessages = currentMessages,
        )
        val now = System.currentTimeMillis()
        replaceCachedMessages(sessionId, messages, now, operationGeneration)
        return snapshotFromSession(session, messagesOverride = messages)
    }

    /**
     * One older page of a Hermes transcript: the host's `before_cursor` when the newest page
     * returned one, else `offset` at the number of rows already loaded (iOS
     * `HermesChatTurnCoordinator.loadOlder` / `HermesREST.sessionMessages`).
     */
    private suspend fun loadOlderHermesSessionSnapshot(
        sessionId: String,
        before: Int,
        currentMessages: List<ChatMessage>,
        profile: String?,
    ): ChatSessionSnapshot {
        val operationGeneration = cacheOwnership.generation(serverUrl)
        val resolvedProfile = resolveHostProfileForChat(profile)
        val cursor = hermesCursors[sessionId]?.takeIf { it.isNotBlank() }
        val page = client.hermesSessionMessages(
            key = sessionId,
            profile = resolvedProfile,
            limit = HERMES_TRANSCRIPT_PAGE_SIZE,
            offset = if (cursor == null) before.coerceAtLeast(0) else null,
            beforeCursor = cursor,
            order = "latest",
            includeCompacted = true,
        )
        val olderMessages = page.messages.orEmpty()
        val nextCursor = page.pagination?.nextCursor?.trim()?.takeIf { it.isNotEmpty() }
        if (nextCursor != null) hermesCursors[sessionId] = nextCursor else hermesCursors.remove(sessionId)
        val messages = ChatMessagePageMerger.prependOlderMessages(
            olderMessages = olderMessages,
            currentMessages = currentMessages,
        )
        val hasMore = page.pagination?.hasMore ?: (olderMessages.size >= HERMES_TRANSCRIPT_PAGE_SIZE)
        val now = System.currentTimeMillis()
        replaceCachedMessages(sessionId, messages, now, operationGeneration)
        return ChatSessionSnapshot(
            messages = messages,
            messagesOffset = if (hasMore) messages.size else 0,
            hasOlderMessages = hasMore,
            profile = page.profile?.trim()?.takeIf { it.isNotBlank() } ?: resolvedProfile,
        )
    }

    suspend fun createSession(
        workspace: String?,
        model: ModelSummary?,
        profile: ProfileSummary?,
    ): SessionSummary? {
        if (isHermesHost) return createHermesSession(workspace, model, profile)
        return client.newSession(
            NewSessionRequest(
                workspace = workspace?.trim()?.takeIf { it.isNotBlank() },
                model = model?.id ?: model?.name,
                modelProvider = model?.provider,
                profile = profile?.name,
            ),
        ).session
    }

    /** New chat on a Hermes host: `session.create` over `/api/ws` (iOS `HermesConversation` `.new`). */
    private suspend fun createHermesSession(
        workspace: String?,
        model: ModelSummary?,
        profile: ProfileSummary?,
    ): SessionSummary? {
        val writes = sessionWrites ?: throw ApiError.InvalidResponse("Not connected to the host.")
        val profileName = resolveHostProfileForChat(
            profile?.name?.trim()?.takeIf { it.isNotBlank() } ?: profile?.displayName,
        )
        val modelId = (model?.id ?: model?.name)?.trim()?.takeIf { it.isNotBlank() }
        val provider = (model?.provider ?: model?.providerId)?.trim()?.takeIf { it.isNotBlank() }
        val cwd = workspace?.trim()?.takeIf { it.isNotBlank() }
        val request = runCatching {
            HermesSessionWrites.request(
                HermesSessionWrite.Create(
                    profile = profileName,
                    cwd = cwd,
                    modelId = if (provider != null) modelId else null,
                    modelProvider = provider,
                ),
            )
        }.getOrNull() ?: throw ApiError.InvalidResponse("Could not create the session.")
        return when (val reply = writes.call(request)) {
            is HermesSessionWriteReply.Answered -> {
                val id = hermesSessionIdFrom(reply.result)
                    ?: throw ApiError.InvalidResponse("The server did not return the new session.")
                SessionSummary(
                    sessionId = id,
                    workspace = cwd,
                    model = modelId,
                    modelProvider = provider,
                    profile = profileName,
                )
            }

            is HermesSessionWriteReply.Refused -> throw ApiError.InvalidResponse(
                hermesWriteFailureMessage(reply.failure),
            )

            HermesSessionWriteReply.NotConnected -> throw ApiError.InvalidResponse("Not connected to the host.")
        }
    }

    suspend fun approvalPending(sessionId: String): ApprovalPendingResponse = client.approvalPending(sessionId)
    suspend fun respondApproval(sessionId: String, choice: ApprovalChoice, approvalId: String?): ApprovalRespondResponse =
        client.respondApproval(sessionId, choice, approvalId)
    suspend fun clarificationPending(sessionId: String): ClarificationPendingResponse = client.clarifyPending(sessionId)
    suspend fun respondClarification(sessionId: String, response: String, clarifyId: String?): ClarificationRespondResponse =
        client.respondClarification(sessionId, response, clarifyId)
    suspend fun upload(sessionId: String, file: File, mimeType: String?) = client.upload(sessionId, file, mimeType)

    /** `POST /api/chat/image-upload?profile=` (iOS `BotAttachmentUpload.image`); #1644/#404. */
    suspend fun uploadChatImage(profile: String, filename: String, dataUrl: String) =
        client.uploadChatImage(profile, filename, dataUrl)

    /**
     * Stages a photo at the Hermes host's own image store (`POST /api/chat/image-upload?profile=`,
     * iOS `BotAttachmentUpload.image`) and answers the upload record the composer's chip and a
     * canonical `prompt.submit` read (#545). The gateway Webapp does not serve the legacy webui
     * `/api/upload`; this is the route the host (and iOS) actually stages photos through.
     *
     * Throws on transport/HTTP failure; an answer that is not `ok` or names no absolute host path
     * is null, so the caller's attach failure dialog is unchanged.
     */
    suspend fun uploadHostImage(
        file: File,
        mimeType: String?,
        profileHint: String? = null,
    ): UploadResponse? {
        val bytes = withContext(Dispatchers.IO) {
            runCatching { file.readBytes() }.getOrNull()
        } ?: return null
        if (bytes.isEmpty()) return null
        val name = file.name.trim().takeIf { it.isNotEmpty() } ?: "photo.jpg"
        val extensionMime = if (name.substringAfterLast('.', "").lowercase() == "png") "image/png" else "image/jpeg"
        val mime = mimeType?.trim()?.lowercase()
            ?.takeIf { it.startsWith("image/") }
            ?: extensionMime
        val profile = resolveHostProfile(profileHint)?.trim()?.takeIf { it.isNotEmpty() }
            ?: HermesSessionWrites.DEFAULT_PROFILE
        val dataUrl = "data:$mime;base64," + java.util.Base64.getEncoder().encodeToString(bytes)
        val reply = client.uploadChatImage(profile, name, dataUrl)
        val path = reply.path?.trim().orEmpty()
        if (reply.ok != true || !isHostAbsolutePath(path)) return null
        if (path.any { it == '\n' || it == '\r' || it == '\u0000' }) return null
        return UploadResponse(
            filename = name,
            path = path,
            mime = reply.mimeType?.trim()?.takeIf { it.isNotEmpty() } ?: mime,
            size = bytes.size.toLong(),
            isImage = true,
        )
    }

    private fun isHostAbsolutePath(path: String): Boolean =
        path.startsWith("/") || HOST_WINDOWS_ABSOLUTE.matches(path)

    /**
     * Sends one `file.attach` over the attached host socket with exactly [params] (the chat's
     * [com.uzairansar.hermex.ui.chat.AttachmentAttachPolicy] builds them: `path` and `mime`
     * only). [FileAttachReply.Unavailable] while the socket path is off or not attached, so a
     * server without sockets keeps the upload-only behaviour of the SSE path.
     */
    suspend fun attachHostFile(params: JsonObject): FileAttachReply =
        hostSession?.fileAttach(params) ?: FileAttachReply.Unavailable

    suspend fun transcribe(file: File): TranscribeResponse = client.transcribe(file)
    suspend fun transcriptMediaData(
        sessionId: String,
        reference: TranscriptMediaReference,
        allowsEmpty: Boolean = false,
        maxBytes: Long = 20L * 1024L * 1024L,
        profile: String? = null,
    ): ByteArray {
        val resolvedProfile = if (isHermesHost) resolveHostProfile(profile) else profile
        return client.transcriptMediaData(reference, sessionId, allowsEmpty, maxBytes, resolvedProfile)
    }

    /** A Hermes reply's HTML report for its inline render (#1623), bounded at [maxBytes]. */
    suspend fun transcriptHTMLReportData(
        sessionId: String,
        reference: TranscriptMediaReference,
        maxBytes: Long,
        profile: String? = null,
    ): ByteArray {
        val resolvedProfile = if (isHermesHost) resolveHostProfile(profile) else profile
        return client.transcriptHTMLReportData(reference, sessionId, maxBytes, resolvedProfile)
    }

    /**
     * A streaming/export handle for a Hermes video path (#571, iOS `HermesMediaFile`): the
     * dashboard serves it over `/api/fs/download` under the chat's Profile. Null on a webui,
     * which keeps the existing in-memory media path.
     */
    internal suspend fun mediaFile(
        sessionId: String,
        path: String,
        profile: String? = null,
    ): HermesMediaFile? {
        if (!isHermesHost) return null
        val resolvedProfile = resolveHostProfileForChat(profile)
        return client.mediaFile(path = path, sessionId = sessionId, profile = resolvedProfile)
    }
    suspend fun attachmentFile(sessionId: String, path: String): FileResponse = client.file(sessionId, path)

    /**
     * One folder of a webui session's workspace, for the composer's `@` panel and the transcript's
     * `@file` references (iOS `APIClient.directoryList(sessionId:path:)`, `/api/list`).
     */
    suspend fun directoryList(sessionId: String, path: String?): DirectoryListResponse =
        client.directoryList(sessionId, path)
    suspend fun synthesizeSpeech(text: String, voice: String = "en-US-AriaNeural"): ByteArray =
        client.synthesizeSpeech(text, voice)
    suspend fun models(): List<ModelSummary> = client.models().flattenedModels
    suspend fun commands() = client.commands().commands.orEmpty()
    suspend fun profilesResponse(): ProfilesResponse = client.profiles()
    suspend fun profiles(): List<ProfileSummary> = client.profiles().profiles.orEmpty()
    suspend fun skills(): List<SkillSummary> = client.skills().skills.orEmpty()
    suspend fun personalities(): List<PersonalitySummary> = client.personalities().personalities.orEmpty()
    suspend fun setPersonality(sessionId: String, name: String) = client.setPersonality(sessionId, name)
    suspend fun switchProfile(profile: ProfileSummary): ProfileSwitchResponse {
        val name = requireNotNull(profile.name?.takeIf { it.isNotBlank() }) {
            "The server did not provide a profile name."
        }
        if (isHermesHost) {
            // A Hermes dashboard scopes each chat's calls to the Profile it names; there is no
            // webui `/api/profile/switch` mutation to send (iOS `selectHermesProfile` is local).
            lastHostProfile = name
            val roster = runSuspendCatching { client.profiles() }.getOrNull()
            return ProfileSwitchResponse(profiles = roster?.profiles, active = name)
        }
        val response = client.switchProfile(name)
        require(response.error.isNullOrBlank()) { response.error ?: "Could not switch profile." }
        return response
    }
    suspend fun reasoning(model: ModelSummary?): ReasoningResponse = client.reasoning(model?.id ?: model?.name, model?.provider)
    suspend fun workspaces(): WorkspacesResponse = client.workspaces()
    suspend fun workspaceSuggestions(prefix: String): List<String> = client.workspaceSuggestions(prefix).suggestions.orEmpty()
    suspend fun setReasoning(effort: String, sessionId: String, model: ModelSummary?) {
        client.setReasoning(effort, sessionId, model?.id ?: model?.name, model?.provider)
    }

    suspend fun setReasoningDisplay(display: String): ReasoningResponse = client.setReasoningDisplay(display)

    private suspend fun replaceCachedMessages(
        sessionId: String,
        messages: List<ChatMessage>,
        now: Long = System.currentTimeMillis(),
        generation: Long = cacheOwnership.generation(serverUrl),
    ) {
        cacheOwnership.writeIfCurrent(serverUrl, generation) {
            cacheDao.replaceMessages(
                serverUrl,
                sessionId,
                messages.mapIndexed { index, message ->
                    CachedMessageEntity.from(serverUrl, sessionId, message, index, now)
                },
                now,
            )
        }
    }

    private suspend fun loadCachedSessionSnapshot(
        sessionId: String,
        now: Long,
        operationGeneration: Long,
    ): ChatSessionSnapshot? = cacheOwnership.readIfCurrent(serverUrl, operationGeneration) {
        val messages = cacheDao.cachedMessages(serverUrl, sessionId, now, MESSAGE_PAGE_LIMIT)
            .mapNotNull { it.toMessage() }
        val metadata = cacheDao.cachedSessions(serverUrl, now, includeArchived = true)
            .firstOrNull { it.sessionId == sessionId }
            ?.toSummary()
        if (messages.isEmpty() && metadata == null) null else snapshotFromCachedSession(messages, metadata)
    }

    private suspend fun cacheSessionSnapshot(
        requestedSessionId: String,
        session: SessionDetail,
        messages: List<ChatMessage>,
        now: Long,
        generation: Long,
    ) {
        val resolvedSessionId = session.sessionId?.takeIf { it.isNotBlank() } ?: requestedSessionId
        val sessionEntity = CachedSessionEntity.from(serverUrl, session.toSummary(), now)
        cacheOwnership.writeIfCurrent(serverUrl, generation) {
            sessionEntity?.let { cacheDao.upsertSessions(listOf(it)) }
            cacheDao.replaceMessages(
                serverUrl,
                resolvedSessionId,
                messages.mapIndexed { index, message ->
                    CachedMessageEntity.from(serverUrl, resolvedSessionId, message, index, now)
                },
                now,
            )
        }
    }

    private suspend fun replaceCachedMessagesAfterMutation(
        sessionId: String,
        messages: List<ChatMessage>,
    ) {
        val now = System.currentTimeMillis()
        cacheOwnership.invalidateAndClear(serverUrl) {
            cacheDao.replaceMessages(
                serverUrl,
                sessionId,
                messages.mapIndexed { index, message ->
                    CachedMessageEntity.from(serverUrl, sessionId, message, index, now)
                },
                now,
            )
        }
    }

    private fun snapshotFromSession(
        session: SessionDetail?,
        messagesOverride: List<ChatMessage>? = null,
    ): ChatSessionSnapshot {
        val messages = messagesOverride ?: session?.messages.orEmpty()
        val messagesOffset = session?.resolvedMessagesOffset(messages.size) ?: 0
        val activeStreamId = session?.activeStreamId?.trim()?.takeIf { it.isNotBlank() }
        return ChatSessionSnapshot(
            messages = messages,
            messagesOffset = messagesOffset,
            hasOlderMessages = session?.hasOlderMessages(messages.size) ?: false,
            compressionReferenceCard = CompressionAnchorResolver.resolve(
                messages = messages,
                messagesOffset = messagesOffset,
                metadata = session?.compressionAnchorMetadata(),
            ),
            completedToolCallGroups = ToolCallGroupResolver.groups(
                messages = messages,
                messagesOffset = messagesOffset,
                persistedToolCalls = session?.toolCalls,
            ),
            contextWindowSnapshot = session?.contextWindowSnapshot(),
            title = session?.title,
            workspace = session?.workspace,
            model = session?.model,
            modelProvider = session?.modelProvider,
            profile = session?.profile,
            activeStreamId = activeStreamId,
            isStreaming = session?.isStreaming == true || activeStreamId != null,
            sessionSource = session?.sessionSource,
            parentSessionId = session?.parentSessionId,
        )
    }

    private fun snapshotFromCachedSession(
        messages: List<ChatMessage>,
        session: SessionSummary?,
    ): ChatSessionSnapshot = ChatSessionSnapshot(
        messages = messages,
        title = session?.title,
        workspace = session?.workspace,
        model = session?.model,
        modelProvider = session?.modelProvider,
        profile = session?.profile,
        activeStreamId = session?.activeStreamId,
        isStreaming = session?.isStreaming == true || !session?.activeStreamId.isNullOrBlank(),
        sessionSource = session?.sessionSource,
        parentSessionId = session?.parentSessionId,
    )
}

internal fun List<ChatMessage>.withLatestAssistantResponseSpeed(tokensPerSecond: Double?): List<ChatMessage> {
    val speed = tokensPerSecond?.takeIf { it.isFinite() && it > 0.0 } ?: return this
    val assistantIndex = indexOfLast { message ->
        message.role == "assistant" && message.displayText.isNotBlank()
    }
    if (assistantIndex < 0) return this
    return mapIndexed { index, message ->
        if (index == assistantIndex) message.copy(turnTokensPerSecond = speed) else message
    }
}

private fun Throwable.isChatCacheFallbackEligible(): Boolean = when (this) {
    is ApiError.Network -> true
    is ApiError.Http -> statusCode in setOf(408, 502, 503, 504)
    else -> false
}

/** The stored/runtime id a `session.create` or `session.branch` reply names (iOS `storedSessionID`). */
internal fun hermesSessionIdFrom(result: JsonObject): String? {
    val stored = result.textField("stored_session_id")
    val runtime = result.textField("session_id")
    return when {
        stored != null && runtime != null -> stored
        stored != null -> stored
        runtime != null -> runtime
        else -> result.textField("session_key") ?: result.textField("branch_session_id")
    }
}

/** A refused host write's own words, preferring the dashboard's `detail`. */
internal fun hermesWriteFailureMessage(failure: HermesHostCallFailure): String =
    failure.detail?.trim()?.takeIf { it.isNotBlank() }
        ?: failure.reason?.trim()?.takeIf { it.isNotBlank() }
        ?: failure.message?.trim()?.takeIf { it.isNotBlank() }
        ?: "The host refused that change."

internal fun JsonObject.textField(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }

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
    tokensPerSecond = tokensPerSecond,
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
