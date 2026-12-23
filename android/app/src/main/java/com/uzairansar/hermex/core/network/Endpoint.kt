package com.uzairansar.hermex.core.network

import okhttp3.HttpUrl

sealed class Endpoint(
    val path: String,
    private val queryItems: List<Pair<String, String?>> = emptyList(),
    private val pathSegments: List<String>? = null,
    /**
     * Rewrites a literal `+` in the query as `%2B`. The Hermes host reads a bare `+` as a space,
     * so a typed one (a search for `c++`) must travel escaped (iOS `HermesREST.swift:586-597`).
     */
    private val escapesPlusInQuery: Boolean = false,
) {
    data object Health : Endpoint("/health")
    data object AuthStatus : Endpoint("/api/auth/status")
    data object Login : Endpoint("/api/auth/login")
    data object Logout : Endpoint("/api/auth/logout")

    data class Sessions(
        val includeArchived: Boolean = false,
        val archivedLimit: Int? = null,
        /** `all_profiles=1`: every Profile's chats, ignored in the server's isolated-Profile mode. */
        val allProfiles: Boolean = false,
        /** A Move to Hermes scan's `profile`; nil leaves the session's active Profile. */
        val profile: String? = null,
        val order: String? = null,
        /** `archived=include|exclude|only`; nil leaves the host's own listing rule. */
        val archivedMode: String? = null,
        val limit: Int? = null,
        val offset: Int? = null,
    ) : Endpoint(
        "/api/sessions",
        listOf(
            "include_archived" to includeArchived.asIosQueryFlagOrNull(),
            "archived_limit" to archivedLimit?.takeIf { includeArchived }?.toString(),
            "all_profiles" to allProfiles.asIosQueryFlagOrNull(),
            "profile" to profile,
            "order" to order,
            "archived" to archivedMode,
            "limit" to limit?.toString(),
            "offset" to offset?.toString(),
        ),
    )
    /**
     * One session's row on the Hermes host, `GET /api/sessions/{key}?profile=`: the path iOS builds
     * as `Self.url(base, "api/sessions/\(key)", profile:)`. The key is added as a path segment, so
     * it is never spliced into a string.
     */
    data class SessionRow(val key: String, val profile: String) : Endpoint(
        "/api/sessions",
        listOf("profile" to profile),
        listOf("api", "sessions", key),
    )
    /**
     * One field write on a session, `PATCH /api/sessions/{key}`: the same path as [SessionRow] with
     * no query at all, since iOS carries `profile` in the body of `HermesREST.updateSession` and a
     * `?profile=` here would be a second, silently different address.
     */
    data class SessionPatch(val key: String) : Endpoint(
        "/api/sessions",
        pathSegments = listOf("api", "sessions", key),
    )
    /**
     * One page of a Hermes host's session list (iOS `HermesREST.sessionList`, #1046): `GET
     * /api/sessions?profile=&order=recent&archived=exclude&limit=100&offset=...&min_messages=1&
     * exclude_sources=...`. Every value is sent because the host's defaults order by creation,
     * list empty sessions and keep machine-run sources (`HermesREST.swift:565-576`).
     */
    data class HermesSessionList(
        val profile: String,
        val offset: Int,
        val archived: Boolean = false,
        val scheduled: Boolean = false,
        val limit: Int = 100,
    ) : Endpoint(
        "/api/sessions",
        buildList {
            add("profile" to profile)
            add("order" to "recent")
            add("archived" to if (archived) "only" else "exclude")
            add("limit" to limit.toString())
            add("offset" to offset.toString())
            if (!archived) add("min_messages" to "1")
            if (scheduled) {
                add("sources" to "cron")
                add("exclude_sources" to "kanban,oneshot,subagent,tool")
            } else {
                add("exclude_sources" to if (archived) "kanban,oneshot,subagent,tool" else "cron,kanban,oneshot,subagent,tool")
            }
        },
    )
    /**
     * One page of a stored session's transcript on a Hermes host, `GET
     * /api/sessions/{key}/messages?profile=&order=latest&limit=&offset=&include_compacted=` with
     * `before_cursor` for an older page (iOS `HermesREST.sessionMessages`, `HermesREST.swift:253-267`):
     * the key travels as a path segment, never spliced into a string.
     */
    data class HermesSessionMessages(
        val key: String,
        val profile: String,
        val order: String = "latest",
        val limit: Int = 100,
        val offset: Int? = null,
        val includeCompacted: Boolean = true,
        val beforeCursor: String? = null,
    ) : Endpoint(
        "/api/sessions",
        buildList {
            add("profile" to profile)
            add("order" to order)
            add("limit" to limit.toString())
            if (offset != null) add("offset" to offset.toString())
            if (includeCompacted) add("include_compacted" to "true")
            if (!beforeCursor.isNullOrBlank()) add("before_cursor" to beforeCursor)
        },
        pathSegments = listOf("api", "sessions", key, "messages"),
    )
    data class SessionsSearch(val query: String, val content: Boolean, val depth: Int) : Endpoint(
        "/api/sessions/search",
        listOf("q" to query, "content" to content.asIosQueryFlag(), "depth" to depth.toString()),
    )
    /**
     * One Profile of a Hermes host's session search, `GET /api/sessions/search?q=&profile=&limit=`
     * (iOS `HermesREST.swift:586-600`). The `sources` item is what makes the second call the
     * Scheduled list's; `exclude_sources` leaves out the sources the list itself never shows, so
     * a search never finds a row the list can't display.
     */
    data class HermesSessionsSearch(
        val query: String,
        val profile: String,
        val limit: Int,
        val scheduled: Boolean = false,
    ) : Endpoint(
        "/api/sessions/search",
        listOf(
            "q" to query,
            "profile" to profile,
            "limit" to limit.toString(),
            "sources" to "cron".takeIf { scheduled },
            "exclude_sources" to if (scheduled) {
                "kanban,oneshot,subagent,tool"
            } else {
                "cron,kanban,oneshot,subagent,tool"
            },
        ),
        escapesPlusInQuery = true,
    )
    data class Session(
        val id: String,
        val includeMessages: Boolean,
        val messageLimit: Int? = null,
        val messageBefore: Int? = null,
        val expandRenderable: Boolean = false,
    ) : Endpoint(
        "/api/session",
        listOf(
            "session_id" to id,
            "messages" to if (includeMessages) "1" else "0",
            "msg_limit" to messageLimit?.toString(),
            "msg_before" to messageBefore?.toString(),
            "expand_renderable" to expandRenderable.asIosQueryFlagOrNull(),
        ),
    )
    data class SessionStatus(val id: String) : Endpoint("/api/session/status", listOf("session_id" to id))
    data object ImportCliSession : Endpoint("/api/session/import_cli")
    data class SessionUsage(val id: String) : Endpoint("/api/session/usage", listOf("session_id" to id))
    data object NewSession : Endpoint("/api/session/new")
    data object RenameSession : Endpoint("/api/session/rename")
    data object DeleteSession : Endpoint("/api/session/delete")
    data object ClearSession : Endpoint("/api/session/clear")
    data object PinSession : Endpoint("/api/session/pin")
    data object ArchiveSession : Endpoint("/api/session/archive")
    data object BranchSession : Endpoint("/api/session/branch")
    data object DuplicateSession : Endpoint("/api/session/duplicate")
    data object CompressSession : Endpoint("/api/session/compress")
    data object UndoSession : Endpoint("/api/session/undo")
    data object RetrySession : Endpoint("/api/session/retry")
    data object TruncateSession : Endpoint("/api/session/truncate")
    data object UpdateSession : Endpoint("/api/session/update")
    data object MoveSession : Endpoint("/api/session/move")
    data class SessionYolo(val sessionId: String?) : Endpoint("/api/session/yolo", listOf("session_id" to sessionId))
    data class ExportSession(val sessionId: String, val format: String) : Endpoint(
        "/api/session/export",
        listOf("session_id" to sessionId, "format" to format),
    )
    data object Projects : Endpoint("/api/projects")
    data object CreateProject : Endpoint("/api/projects/create")
    data object RenameProject : Endpoint("/api/projects/rename")
    data object DeleteProject : Endpoint("/api/projects/delete")
    data object ChatStart : Endpoint("/api/chat/start")
    data class ChatStream(val streamId: String, val replayAfterSeq: Int? = null) : Endpoint(
        "/api/chat/stream",
        listOf(
            "stream_id" to streamId,
            "replay" to replayAfterSeq?.let { "1" },
            "after_seq" to replayAfterSeq?.coerceAtLeast(0)?.toString(),
        ),
    )
    data class ChatCancel(val streamId: String) : Endpoint("/api/chat/cancel", listOf("stream_id" to streamId))
    data class ChatStreamStatus(val streamId: String) : Endpoint("/api/chat/stream/status", listOf("stream_id" to streamId))
    data object ChatSteer : Endpoint("/api/chat/steer")
    data object SubmitGoal : Endpoint("/api/goal")
    data class ApprovalPending(val sessionId: String) : Endpoint("/api/approval/pending", listOf("session_id" to sessionId))
    data class ApprovalStream(val sessionId: String) : Endpoint("/api/approval/stream", listOf("session_id" to sessionId))
    data object ApprovalRespond : Endpoint("/api/approval/respond")
    data class ClarifyPending(val sessionId: String) : Endpoint("/api/clarify/pending", listOf("session_id" to sessionId))
    data class ClarifyStream(val sessionId: String) : Endpoint("/api/clarify/stream", listOf("session_id" to sessionId))
    data object ClarifyRespond : Endpoint("/api/clarify/respond")
    data object Btw : Endpoint("/api/btw")
    data object Background : Endpoint("/api/background")
    data class BackgroundStatus(val sessionId: String) : Endpoint("/api/background/status", listOf("session_id" to sessionId))
    data object Workspaces : Endpoint("/api/workspaces")
    data class WorkspaceSuggestions(val prefix: String) : Endpoint("/api/workspaces/suggest", listOf("prefix" to prefix))
    data object WorkspaceAdd : Endpoint("/api/workspaces/add")
    data object WorkspaceRemove : Endpoint("/api/workspaces/remove")
    data object WorkspaceRename : Endpoint("/api/workspaces/rename")
    data object WorkspaceReorder : Endpoint("/api/workspaces/reorder")
    data class DirectoryList(val sessionId: String, val pathValue: String?) : Endpoint(
        "/api/list",
        listOf("session_id" to sessionId, "path" to pathValue),
    )
    data class File(val sessionId: String, val pathValue: String) : Endpoint("/api/file", listOf("session_id" to sessionId, "path" to pathValue))
    data class RawFile(val sessionId: String, val pathValue: String) : Endpoint("/api/file/raw", listOf("session_id" to sessionId, "path" to pathValue))
    data class Media(val sessionId: String, val pathValue: String) : Endpoint(
        "/api/media",
        listOf("session_id" to sessionId, "path" to pathValue),
    )
    data class GitInfo(val sessionId: String) : Endpoint("/api/git-info", listOf("session_id" to sessionId))
    data class GitStatus(val sessionId: String) : Endpoint("/api/git/status", listOf("session_id" to sessionId))
    data class GitBranches(val sessionId: String) : Endpoint("/api/git/branches", listOf("session_id" to sessionId))
    data class GitDiff(val sessionId: String, val pathValue: String, val kind: String) : Endpoint(
        "/api/git/diff",
        listOf("session_id" to sessionId, "path" to pathValue, "kind" to kind),
    )
    /**
     * The repository's summary at its root, `GET /api/git/status?path=<repository>` (iOS
     * `HermesREST.gitStatus`, `.gitStatus(repository:)`): what This Branch reads for the branch
     * name and detached flag.
     */
    data class GitHostStatus(val repository: String) : Endpoint(
        "/api/git/status",
        listOf("path" to repository),
    )
    /**
     * Review rows for one range, `GET /api/git/review/list?path=<repository>&scope=<scope>`
     * (iOS `HermesREST.gitChanges` / `.gitBranchChanges`, #1386): `scope=branch` lists what the
     * branch committed since its merge-base, which the host picks itself.
     */
    data class GitReviewList(val repository: String, val scope: String) : Endpoint(
        "/api/git/review/list",
        listOf("path" to repository, "scope" to scope),
    )
    /**
     * One file's diff over a range, `GET /api/git/review/diff?path=<repository>&file=<file>&scope=<scope>`
     * (iOS `HermesREST.gitDiff` / `.gitBranchDiff`, #1386). The host hands `file` to git as a path.
     */
    data class GitReviewDiff(val repository: String, val file: String, val scope: String) : Endpoint(
        "/api/git/review/diff",
        listOf("path" to repository, "file" to file, "scope" to scope),
    )
    data object GitFetch : Endpoint("/api/git/fetch")
    data object GitPull : Endpoint("/api/git/pull")
    data object GitPush : Endpoint("/api/git/push")
    data object GitCheckout : Endpoint("/api/git/checkout")
    data object GitStashCheckout : Endpoint("/api/git/stash-checkout")
    data object GitStage : Endpoint("/api/git/stage")
    data object GitUnstage : Endpoint("/api/git/unstage")
    data object GitDiscard : Endpoint("/api/git/discard")
    data object GitCommit : Endpoint("/api/git/commit")
    data object GitCommitSelected : Endpoint("/api/git/commit-selected")
    data object GitCommitMessage : Endpoint("/api/git/commit-message")
    data object GitCommitMessageSelected : Endpoint("/api/git/commit-message-selected")
    /**
     * The checked-out branch's pull request (#1391, iOS `HermesREST.gitShipInfo`):
     * `GET /api/git/review/ship-info?path=<repository>`, asking the host's `gh`.
     */
    data class GitShipInfo(val repository: String) : Endpoint(
        "/api/git/review/ship-info",
        listOf("path" to repository),
    )
    /**
     * Creates a GitHub pull request from the checked-out branch (#1873, iOS
     * `HermesREST.gitCreatePullRequest`): `POST /api/git/review/create-pr` with `{path}`.
     */
    data object GitCreatePullRequest : Endpoint("/api/git/review/create-pr")
    data object Models : Endpoint("/api/models")
    data object ModelsLive : Endpoint("/api/models/live")
    data object Commands : Endpoint("/api/commands")
    data object DefaultModel : Endpoint("/api/default-model")
    data class Reasoning(val model: String? = null, val provider: String? = null) : Endpoint(
        "/api/reasoning",
        listOf("model" to model, "provider" to provider),
    )
    data object Personalities : Endpoint("/api/personalities")
    data object SetPersonality : Endpoint("/api/personality/set")
    data object Profiles : Endpoint("/api/profiles")
    data object SwitchProfile : Endpoint("/api/profile/switch")
    data object CreateProfile : Endpoint("/api/profile/create")
    /**
     * Deletes one Profile on the host, `DELETE /api/profiles/{name}` (iOS
     * `HermesREST.swift:453-456`). The name is added as a path segment, never spliced
     * into a string, so a name with spaces or a slash travels escaped.
     */
    data class DeleteProfile(val name: String) : Endpoint(
        "/api/profiles/$name",
        pathSegments = listOf("api", "profiles", name),
    )
    data object Providers : Endpoint("/api/providers")
    data object Settings : Endpoint("/api/settings")
    data object UpdatesCheck : Endpoint("/api/updates/check")
    data object UpdatesApply : Endpoint("/api/updates/apply")
    data class Insights(val days: Int) : Endpoint("/api/insights", listOf("days" to days.toString()))
    /**
     * One provider's subscription limits or prepaid credits (#415/#433, iOS `Endpoints.swift`
     * `providerQuota`): `GET /api/provider/quota?provider=<id>`, with `refresh=1` only from an
     * explicit gesture — it bypasses the server's 45 s cache and re-probes the upstream account.
     */
    data class ProviderQuota(val provider: String, val refresh: Boolean = false) : Endpoint(
        "/api/provider/quota",
        listOf("provider" to provider, "refresh" to if (refresh) "1" else null),
    )
    data object Crons : Endpoint("/api/crons")
    data object CronCreate : Endpoint("/api/crons/create")
    data object CronUpdate : Endpoint("/api/crons/update")
    data object CronDelete : Endpoint("/api/crons/delete")
    data object CronRun : Endpoint("/api/crons/run")
    data class CronRunDetail(val jobId: String, val filename: String) : Endpoint(
        "/api/crons/run",
        listOf("job_id" to jobId, "filename" to filename),
    )
    data object CronPause : Endpoint("/api/crons/pause")
    data object CronResume : Endpoint("/api/crons/resume")
    data class CronCancel(val jobId: String) : Endpoint(
        "/api/cron/jobs/$jobId/cancel",
        pathSegments = listOf("api", "cron", "jobs", jobId, "cancel"),
    )
    data class CronStatus(val jobId: String? = null) : Endpoint("/api/crons/status", listOf("job_id" to jobId))
    data class CronOutput(val jobId: String, val limit: Int? = null) : Endpoint(
        "/api/crons/output",
        listOf("job_id" to jobId, "limit" to limit?.toString()),
    )
    data class CronHistory(val jobId: String, val offset: Int? = null, val limit: Int? = null) : Endpoint(
        "/api/crons/history",
        listOf("job_id" to jobId, "offset" to offset?.toString(), "limit" to limit?.toString()),
    )
    data object CronDeliveryOptions : Endpoint("/api/crons/delivery-options")
    data object KanbanConfig : Endpoint("/api/kanban/config")
    /**
     * `GET /api/kanban/model-options` (#575, iOS `HermesREST.kanban(base, ["model-options"])`
     * via the kanban helper): the models and providers a Card's Model override can pick from.
     * Hermes dashboard hosts answer the same shape under `/api/plugins/kanban/model-options`.
     */
    data object KanbanModelOptions : Endpoint("/api/kanban/model-options")
    data object KanbanBoards : Endpoint("/api/kanban/boards")
    data class KanbanBoardBySlug(val slug: String) : Endpoint(
        "/api/kanban/boards/$slug",
        pathSegments = listOf("api", "kanban", "boards", slug),
    )
    data class KanbanBoardSwitch(val slug: String) : Endpoint(
        "/api/kanban/boards/$slug/switch",
        pathSegments = listOf("api", "kanban", "boards", slug, "switch"),
    )
    data class KanbanDispatch(val board: String, val dryRun: Boolean, val maximum: Int = 8) : Endpoint(
        "/api/kanban/dispatch",
        listOf("board" to board, "dry_run" to dryRun.toString(), "max" to maximum.coerceIn(1, 8).toString()),
    )
    data class KanbanBoard(
        val board: String,
        val tenant: String? = null,
        val assignee: String? = null,
        val includeArchived: Boolean = false,
        val onlyMine: Boolean = false,
        val since: Int? = null,
    ) : Endpoint(
        "/api/kanban/board",
        listOf(
            "board" to board,
            "tenant" to tenant,
            "assignee" to assignee,
            "include_archived" to includeArchived.takeIf { it }?.toString(),
            "only_mine" to onlyMine.takeIf { it }?.toString(),
            "since" to since?.toString(),
        ),
    )
    data class KanbanStats(val board: String) : Endpoint("/api/kanban/stats", listOf("board" to board))
    data class KanbanAssignees(val board: String) : Endpoint("/api/kanban/assignees", listOf("board" to board))
    data class KanbanEvents(val board: String, val since: Int, val limit: Int = 200) : Endpoint(
        "/api/kanban/events",
        listOf("board" to board, "since" to since.coerceAtLeast(0).toString(), "limit" to limit.coerceIn(1, 200).toString()),
    )
    data class KanbanEventsStream(val board: String, val since: Int) : Endpoint(
        "/api/kanban/events/stream",
        listOf("board" to board, "since" to since.coerceAtLeast(0).toString()),
    )
    data class KanbanCard(val cardId: String, val board: String) : Endpoint(
        "/api/kanban/tasks/$cardId",
        listOf("board" to board),
        listOf("api", "kanban", "tasks", cardId),
    )
    data class KanbanCardLog(val cardId: String, val board: String, val tailBytes: Int = 65_536) : Endpoint(
        "/api/kanban/tasks/$cardId/log",
        listOf("board" to board, "tail" to tailBytes.coerceIn(1, 2_000_000).toString()),
        listOf("api", "kanban", "tasks", cardId, "log"),
    )
    data class KanbanCardComments(val cardId: String, val board: String) : Endpoint(
        "/api/kanban/tasks/$cardId/comments",
        listOf("board" to board),
        listOf("api", "kanban", "tasks", cardId, "comments"),
    )
    data class KanbanCardBlock(val cardId: String, val board: String) : Endpoint(
        "/api/kanban/tasks/$cardId/block",
        listOf("board" to board),
        listOf("api", "kanban", "tasks", cardId, "block"),
    )
    data class KanbanCardReclaim(val cardId: String, val board: String) : Endpoint(
        "/api/kanban/tasks/$cardId/reclaim",
        listOf("board" to board),
        listOf("api", "kanban", "tasks", cardId, "reclaim"),
    )
    data class KanbanRunTerminate(val runId: Int, val board: String) : Endpoint(
        "/api/kanban/runs/$runId/terminate",
        listOf("board" to board),
        listOf("api", "kanban", "runs", runId.toString(), "terminate"),
    )
    data class KanbanCardUnblock(val cardId: String, val board: String) : Endpoint(
        "/api/kanban/tasks/$cardId/unblock",
        listOf("board" to board),
        listOf("api", "kanban", "tasks", cardId, "unblock"),
    )
    data class KanbanCards(val board: String) : Endpoint("/api/kanban/tasks", listOf("board" to board))
    data class KanbanCardsBulk(val board: String) : Endpoint("/api/kanban/tasks/bulk", listOf("board" to board))
    data class KanbanLinks(val board: String) : Endpoint("/api/kanban/links", listOf("board" to board))
    data class KanbanLinksDelete(val board: String) : Endpoint("/api/kanban/links/delete", listOf("board" to board))
    data object Memory : Endpoint("/api/memory")
    data object MemoryWrite : Endpoint("/api/memory/write")
    data object Skills : Endpoint("/api/skills")
    data class SkillContent(val name: String, val file: String? = null) : Endpoint(
        "/api/skills/content",
        listOf("name" to name, "file" to file),
    )
    data object ToggleSkill : Endpoint("/api/skills/toggle")
    data object Upload : Endpoint("/api/upload")
    /**
     * iOS `HermesREST.uploadImage` (`HermesREST.swift:457-463`): `POST /api/chat/image-upload?profile=`
     * with `{filename, data_url}`. The host stores the photo in that Profile's image folder and
     * answers `{ok, path, mime_type}`; a canonical send then names the path in `prompt.submit`'s
     * `attachments` (#1644/#404).
     */
    data class ChatImageUpload(val profile: String) : Endpoint(
        "/api/chat/image-upload",
        listOf("profile" to profile),
    )
    data object Transcribe : Endpoint("/api/transcribe")
    data object Tts : Endpoint("/api/tts")
    /**
     * hermex-screen's mounted routes (#157), as iOS `HermesREST.screenRoute`
     * (`HermesREST.swift:884-886`): `GET /capabilities` classifies the plugin, the rest read and
     * move the lease. A 404's body says why it's missing (`ScreenPlugin.State`).
     */
    data object ScreenCapabilities : Endpoint("/api/plugins/hermex-screen/capabilities")
    data object ScreenStatus : Endpoint("/api/plugins/hermex-screen/status")
    data object ScreenObserve : Endpoint("/api/plugins/hermex-screen/observe")
    data object ScreenLeaseAcquire : Endpoint("/api/plugins/hermex-screen/lease/acquire")
    data object ScreenLeaseRelease : Endpoint("/api/plugins/hermex-screen/lease/release")

    fun url(relativeTo: HttpUrl): HttpUrl {
        val basePath = relativeTo.encodedPath.trimEnd('/')
        val endpointPath = path.trimStart('/')
        val resolvedPath = if (basePath.isEmpty()) "/$endpointPath" else "$basePath/$endpointPath"
        val builder = relativeTo.newBuilder().encodedQuery(null)
        if (pathSegments == null) {
            builder.encodedPath(resolvedPath)
        } else {
            builder.encodedPath(basePath.ifEmpty { "/" })
            pathSegments.forEach(builder::addPathSegment)
        }
        queryItems.forEach { (name, value) ->
            if (!value.isNullOrBlank()) builder.addQueryParameter(name, value)
        }
        val url = builder.build()
        if (!escapesPlusInQuery) return url
        val query = url.encodedQuery ?: return url
        return url.newBuilder().encodedQuery(query.replace("+", "%2B")).build()
    }
}

private fun Boolean.asIosQueryFlag(): String = if (this) "1" else "0"

private fun Boolean.asIosQueryFlagOrNull(): String? = if (this) "1" else null
