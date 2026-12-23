package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.model.KanbanBulkActionRequestBody
import com.uzairansar.hermex.core.model.KanbanCapabilityUnavailable
import com.uzairansar.hermex.core.model.KanbanContractViolation
import com.uzairansar.hermex.core.model.KanbanCreateBoardRequest
import com.uzairansar.hermex.core.model.KanbanCreateCardRequestBody
import com.uzairansar.hermex.core.model.KanbanDependencyRequestBody
import com.uzairansar.hermex.core.model.KanbanEditBoardRequest
import com.uzairansar.hermex.core.model.KanbanEditCardRequestBody
import com.uzairansar.hermex.core.model.KanbanModelOption
import com.uzairansar.hermex.core.model.KanbanOverrideChange
import com.uzairansar.hermex.core.network.ApiError
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.core.network.KanbanEventStreamingClient
import com.uzairansar.hermex.core.network.KanbanStreamFrame
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Hermes dashboard's Kanban backend (#532): every Kanban call travels the bundled plugin
 * mount `/api/plugins/kanban`, decodes the plugin's slimmer shapes tolerantly, and reports an
 * absent plugin as a capability state instead of the incompatible-response banner.
 */
class KanbanHermesHostTest {
    private fun hermesClient(server: MockWebServer): HermesApiClient =
        HermesApiClient(server.url("/"), OkHttpClient(), isHermesHost = { true })

    private fun hermesRepository(server: MockWebServer): KanbanRepository =
        KanbanRepository(hermesClient(server))

    @Test
    fun handshakeUsesPluginMountAdoptsSnapshotColumnsAndDefaultsReadOnlyFalse() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                json("""{"default_tenant":"","lane_by_profile":true,"include_archived_by_default":false,"render_markdown":true}"""),
            )
            server.enqueue(json("""{"boards":[{"slug":"main","name":"Main"}],"current":"main"}"""))
            server.enqueue(
                json(
                    """
                    {
                      "columns": [
                        {"name":"triage","tasks":[
                          {"id":"c1","title":"Card","status":"triage","assignee":"alice",
                           "workspace_path":"/srv/secret","worker_pid":"123","claim_lock":"lock"}
                        ]},
                        {"name":"todo","tasks":[]}
                      ],
                      "tenants": ["default"],
                      "assignees": ["alice"],
                      "latest_event_id": 12,
                      "now": 1700000000
                    }
                    """.trimIndent(),
                ),
            )

            val report = hermesRepository(server).compatibilityHandshake()

            assertEquals(listOf("triage", "todo"), report.configuration.columns)
            assertEquals(listOf("alice"), report.snapshot.assignees)
            assertEquals(false, report.configuration.readOnly)
            assertEquals(false, report.boardsReadOnly)
            assertEquals(false, report.currentBoard.readOnly)
            assertEquals(false, report.snapshot.readOnly)
            assertNull(report.snapshot.changed)
            assertEquals(12, report.snapshot.latestEventId)
            val card = report.snapshot.columns.orEmpty().flatMap { it.cards.orEmpty() }.single()
            assertEquals("c1", card.cardId)
            assertNull("host-only workspace_path is stripped", card.workspacePath)
            assertNull("host-only worker_pid is stripped", card.workerId)
            assertNull("host-only claim_lock is stripped", card.claimLock)
            assertTrue(report.warnings.isEmpty())

            val configRequest = server.takeRequest()
            assertEquals("/api/plugins/kanban/config", configRequest.url.encodedPath)
            val boardsRequest = server.takeRequest()
            assertEquals("/api/plugins/kanban/boards", boardsRequest.url.encodedPath)
            val boardRequest = server.takeRequest()
            assertEquals("/api/plugins/kanban/board", boardRequest.url.encodedPath)
            assertEquals("main", boardRequest.url.queryParameter("board"))
            assertNull(boardRequest.url.queryParameter("changed"))
        } finally {
            runCatching { server.close() }
        }
    }

    @Test
    fun pluginAbsentConfig404BecomesCapabilityUnavailableNotIncompatibleContract() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(errorJson(404, """{"detail":"Not Found"}"""))

            val error = runCatching { hermesRepository(server).compatibilityHandshake() }.exceptionOrNull()

            assertTrue("expected capability unavailable, got $error", error is KanbanCapabilityUnavailable)
            assertEquals("/api/plugins/kanban/config", server.takeRequest().url.encodedPath)
        } finally {
            runCatching { server.close() }
        }
    }

    @Test
    fun cardDetail404ProbesPluginAndReportsUnavailableWhenConfigAlso404s() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(errorJson(404, """{"detail":"Not Found"}"""))
            server.enqueue(errorJson(404, """{"detail":"Not Found"}"""))

            val error = runCatching { hermesRepository(server).cardDetail("c1", "main") }.exceptionOrNull()

            assertTrue("expected capability unavailable, got $error", error is KanbanCapabilityUnavailable)
            val taskRequest = server.takeRequest()
            assertEquals("/api/plugins/kanban/tasks/c1", taskRequest.url.encodedPath)
            assertEquals("main", taskRequest.url.queryParameter("board"))
            assertEquals("/api/plugins/kanban/config", server.takeRequest().url.encodedPath)
        } finally {
            runCatching { server.close() }
        }
    }

    @Test
    fun cardDetail404WithPluginPresentStaysMissingCard() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(errorJson(404, """{"detail":"task c1 not found"}"""))
            server.enqueue(json("""{"default_tenant":"","lane_by_profile":true}"""))

            val error = runCatching { hermesRepository(server).cardDetail("c1", "main") }.exceptionOrNull()

            assertTrue("expected ApiError.Http 404, got $error", error is ApiError.Http)
            assertEquals(404, (error as ApiError.Http).statusCode)
            val taskRequest = server.takeRequest()
            assertEquals("/api/plugins/kanban/tasks/c1", taskRequest.url.encodedPath)
            assertEquals("main", taskRequest.url.queryParameter("board"))
            assertEquals("/api/plugins/kanban/config", server.takeRequest().url.encodedPath)
        } finally {
            runCatching { server.close() }
        }
    }

    @Test
    fun boardSnapshotFiltersAssigneeLocallyAndReadsStatsAssigneesLogAndDetailFromPlugin() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                json(
                    """
                    {
                      "columns": [
                        {"name":"todo","tasks":[
                          {"id":"c1","title":"Mine","status":"todo","assignee":"alice"},
                          {"id":"c2","title":"Theirs","status":"todo","assignee":"bob"}
                        ]}
                      ],
                      "assignees": ["alice","bob"],
                      "tenants": ["team"],
                      "latest_event_id": 7
                    }
                    """.trimIndent(),
                ),
            )
            server.enqueue(json("""{"total":2,"by_status":{"todo":2},"by_assignee":{"alice":1}}"""))
            server.enqueue(json("""{"assignees":["alice","bob"]}"""))
            server.enqueue(
                json("""{"task_id":"c1","path":"/srv/log","exists":true,"size_bytes":11,"content":"hello world","truncated":false}"""),
            )
            server.enqueue(
                json(
                    """
                    {
                      "task":{"id":"c1","title":"Mine","status":"todo","workspace_path":"/srv/x","claim_lock":"lock"},
                      "comments":[{"id":1,"task_id":"c1","author":"me","body":"hi","created_at":1700000000}],
                      "events":[],
                      "links":{"parents":[],"children":[]},
                      "runs":[]
                    }
                    """.trimIndent(),
                ),
            )
            val repository = hermesRepository(server)

            val snapshot = repository.boardSnapshot(
                board = "release",
                filters = KanbanBrowseFilters(profile = "alice", tenant = "team", includeArchived = true),
            )
            val stats = repository.stats("release")
            val assignees = repository.assignees("release")
            val log = repository.workerLog("c1", "release")
            val detail = repository.cardDetail("c1", "release")

            val cards = snapshot.columns.orEmpty().flatMap { it.cards.orEmpty() }
            assertEquals(listOf("c1"), cards.map { it.cardId })
            assertEquals(false, snapshot.readOnly)
            assertNull(snapshot.changed)
            val boardRequest = server.takeRequest()
            assertEquals("/api/plugins/kanban/board", boardRequest.url.encodedPath)
            assertEquals("release", boardRequest.url.queryParameter("board"))
            assertEquals("team", boardRequest.url.queryParameter("tenant"))
            assertEquals("true", boardRequest.url.queryParameter("include_archived"))
            assertNull("plugin has no assignee query", boardRequest.url.queryParameter("assignee"))
            assertNull("plugin has no only_mine query", boardRequest.url.queryParameter("only_mine"))

            assertEquals(2, stats.total)
            val statsRequest = server.takeRequest()
            assertEquals("/api/plugins/kanban/stats", statsRequest.url.encodedPath)
            assertEquals("release", statsRequest.url.queryParameter("board"))

            assertEquals(listOf("alice", "bob"), assignees.names)
            val assigneesRequest = server.takeRequest()
            assertEquals("/api/plugins/kanban/assignees", assigneesRequest.url.encodedPath)
            assertEquals("release", assigneesRequest.url.queryParameter("board"))

            assertEquals("c1", log.cardId)
            assertEquals(true, log.exists)
            val logRequest = server.takeRequest()
            assertEquals("/api/plugins/kanban/tasks/c1/log", logRequest.url.encodedPath)
            assertEquals("release", logRequest.url.queryParameter("board"))
            assertEquals("65536", logRequest.url.queryParameter("tail"))

            assertEquals(false, detail.readOnly)
            assertEquals("c1", detail.card?.cardId)
            assertNull("host-only workspace_path is stripped", detail.card?.workspacePath)
            assertNull("host-only claim_lock is stripped", detail.card?.claimLock)
            assertEquals("hi", detail.comments?.single()?.body)
            val detailRequest = server.takeRequest()
            assertEquals("/api/plugins/kanban/tasks/c1", detailRequest.url.encodedPath)
            assertEquals("release", detailRequest.url.queryParameter("board"))
        } finally {
            runCatching { server.close() }
        }
    }

    @Test
    fun pluginMutationsUsePluginPathsAndAdaptedDefaults() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"task":{"id":"c9","title":"New","status":"todo"}}"""))
            server.enqueue(json("""{"task":{"id":"c9","title":"New","status":"done"}}"""))
            server.enqueue(json("""{"task":{"id":"c9","title":"New","status":"blocked"}}"""))
            server.enqueue(json("""{"task":{"id":"c9","title":"New","status":"ready"}}"""))
            server.enqueue(json("""{"ok":true}"""))
            server.enqueue(json("""{"ok":true}"""))
            server.enqueue(json("""{"ok":true,"comment_id":null}"""))
            val repository = hermesRepository(server)

            val created = repository.createCard(
                board = "release",
                body = KanbanCreateCardRequestBody(
                    title = "New",
                    body = "Body",
                    status = "triage",
                    priority = 2,
                    assignee = "alice",
                    tenant = "team",
                    workspaceKind = "scratch",
                    workspacePath = null,
                    skills = listOf("android"),
                    maxRuntimeSeconds = 60,
                    parents = listOf("p1"),
                    idempotencyKey = "idem-1",
                ),
            )
            val status = repository.setCardStatus("c9", "release", "done", result = "done it")
            val blocked = repository.blockCard("c9", "release", reason = "waiting")
            val unblocked = repository.unblockCard("c9", "release")
            val reclaimed = repository.reclaimKanbanCard("c9", "release")
            val terminated = repository.terminateKanbanRun(42, "release")
            val comment = repository.addComment("c9", "release", "hello")

            assertEquals(false, created.readOnly)
            assertEquals("c9", created.card?.cardId)
            assertEquals(false, status.readOnly)
            assertEquals("done", status.card?.status)
            assertEquals("blocked", blocked.card?.status)
            assertEquals("ready", unblocked.card?.status)
            assertEquals(true, reclaimed.ok)
            assertEquals(true, terminated.ok)
            assertEquals(true, comment.ok)

            val create = server.takeRequest()
            assertEquals("POST", create.method)
            assertEquals("/api/plugins/kanban/tasks", create.url.encodedPath)
            assertEquals("release", create.url.queryParameter("board"))
            val createBody = parseObject(create.body?.utf8().orEmpty())
            assertEquals("New", createBody["title"]?.jsonPrimitive?.content)
            assertEquals("Body", createBody["body"]?.jsonPrimitive?.content)
            assertEquals("alice", createBody["assignee"]?.jsonPrimitive?.content)
            assertEquals("team", createBody["tenant"]?.jsonPrimitive?.content)
            assertEquals(true, createBody["triage"]?.jsonPrimitive?.boolean)
            assertEquals("scratch", createBody["workspace_kind"]?.jsonPrimitive?.content)
            assertEquals("android", createBody["skills"]?.jsonArray?.single()?.jsonPrimitive?.content)
            assertEquals("p1", createBody["parents"]?.jsonArray?.single()?.jsonPrimitive?.content)
            assertEquals("idem-1", createBody["idempotency_key"]?.jsonPrimitive?.content)
            assertFalse("plugin has no status field", createBody.containsKey("status"))

            val patch = server.takeRequest()
            assertEquals("PATCH", patch.method)
            assertEquals("/api/plugins/kanban/tasks/c9", patch.url.encodedPath)
            assertEquals("release", patch.url.queryParameter("board"))
            val patchBody = parseObject(patch.body?.utf8().orEmpty())
            assertEquals("done", patchBody["status"]?.jsonPrimitive?.content)
            assertEquals("done it", patchBody["result"]?.jsonPrimitive?.content)

            val block = server.takeRequest()
            assertEquals("PATCH", block.method)
            assertEquals("/api/plugins/kanban/tasks/c9", block.url.encodedPath)
            val blockBody = parseObject(block.body?.utf8().orEmpty())
            assertEquals("blocked", blockBody["status"]?.jsonPrimitive?.content)
            assertEquals("waiting", blockBody["block_reason"]?.jsonPrimitive?.content)

            val unblock = server.takeRequest()
            assertEquals("PATCH", unblock.method)
            val unblockBody = parseObject(unblock.body?.utf8().orEmpty())
            assertEquals("ready", unblockBody["status"]?.jsonPrimitive?.content)

            val reclaim = server.takeRequest()
            assertEquals("POST", reclaim.method)
            assertEquals("/api/plugins/kanban/tasks/c9/reclaim", reclaim.url.encodedPath)
            assertEquals("release", reclaim.url.queryParameter("board"))
            assertEquals("Reclaimed from Hermex", parseObject(reclaim.body?.utf8().orEmpty())["reason"]?.jsonPrimitive?.content)

            val terminate = server.takeRequest()
            assertEquals("POST", terminate.method)
            assertEquals("/api/plugins/kanban/runs/42/terminate", terminate.url.encodedPath)
            assertEquals("release", terminate.url.queryParameter("board"))

            val commentRequest = server.takeRequest()
            assertEquals("POST", commentRequest.method)
            assertEquals("/api/plugins/kanban/tasks/c9/comments", commentRequest.url.encodedPath)
            assertEquals("release", commentRequest.url.queryParameter("board"))
            assertEquals("hello", parseObject(commentRequest.body?.utf8().orEmpty())["body"]?.jsonPrimitive?.content)
        } finally {
            runCatching { server.close() }
        }
    }

    @Test
    fun pluginModelOptionsReadsProviderGroupsAndSkipsUnavailableRows() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                json(
                    """
                    {
                      "providers": [
                        {"slug": "anthropic", "label": "Anthropic",
                         "models": ["claude-opus-5-5", "claude-sonnet-5-5", "claude-opus-5-5", "retired"],
                         "unavailable_models": ["retired"]},
                        {"slug": "anthropic", "name": "Duplicate", "models": ["dup"]},
                        {"slug": "hidden", "authenticated": false, "models": ["secret"]},
                        {"slug": "empty", "models": []},
                        {"slug": "custom", "name": "Custom Name", "label": "Custom Label", "models": ["hermex-stub"]},
                        {"slug": "labelonly", "label": "Label Only", "models": ["m1"]}
                      ]
                    }
                    """.trimIndent(),
                ),
            )

            val groups = hermesRepository(server).kanbanModelOptions()

            assertEquals(listOf("anthropic", "custom", "labelonly"), groups.map { it.id })
            assertEquals("Anthropic", groups[0].name)
            assertEquals("anthropic", groups[0].providerId)
            assertEquals(listOf("claude-opus-5-5", "claude-sonnet-5-5"), groups[0].models.map { it.id })
            assertEquals(listOf("anthropic", "anthropic"), groups[0].models.map { it.providerId })
            assertEquals(listOf("claude-opus-5-5", "claude-sonnet-5-5"), groups[0].models.map { it.displayName })
            assertEquals("Custom Name", groups[1].name)
            assertEquals("Label Only", groups[2].name)
            val request = server.takeRequest()
            assertEquals("GET", request.method)
            assertEquals("/api/plugins/kanban/model-options", request.url.encodedPath)
            assertNull(request.url.query)
        } finally {
            runCatching { server.close() }
        }
    }

    @Test
    fun pluginCardOverridesSendOnlyChangedFields() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            repeat(4) { server.enqueue(json("""{"task":{"id":"c9","status":"ready"}}""")) }
            val repository = hermesRepository(server)
            val opus = KanbanModelOption("claude-opus-5-5", "claude-opus-5-5", "anthropic")
            val sonnet = KanbanModelOption("claude-sonnet-5-5", "claude-sonnet-5-5", "anthropic")

            repository.createCard(
                "release",
                KanbanCreateCardRequestBody(
                    title = "New",
                    status = "triage",
                    workspaceKind = "scratch",
                    idempotencyKey = "idem-1",
                    modelOverride = opus.id,
                    providerOverride = opus.providerId,
                    reasoningEffort = "high",
                ),
            )
            repository.editCard(
                "c9",
                "release",
                KanbanEditCardRequestBody(
                    title = "Renamed",
                    body = "",
                    tenant = null,
                    priority = 0,
                    assignee = null,
                    status = null,
                    modelOverride = KanbanOverrideChange.Set(sonnet),
                    reasoningEffort = KanbanOverrideChange.Set("none"),
                ),
            )
            repository.editCard(
                "c9",
                "release",
                KanbanEditCardRequestBody(
                    title = "Renamed",
                    body = "",
                    tenant = null,
                    priority = 0,
                    assignee = null,
                    status = null,
                    modelOverride = KanbanOverrideChange.Inherit,
                    reasoningEffort = KanbanOverrideChange.Inherit,
                ),
            )
            repository.editCard(
                "c9",
                "release",
                KanbanEditCardRequestBody(
                    title = "Renamed",
                    body = "",
                    tenant = null,
                    priority = 0,
                    assignee = null,
                    status = null,
                ),
            )

            val create = server.takeRequest()
            assertEquals("POST", create.method)
            assertEquals("/api/plugins/kanban/tasks", create.url.encodedPath)
            val created = parseObject(create.body?.utf8().orEmpty())
            assertEquals("claude-opus-5-5", created["model_override"]?.jsonPrimitive?.content)
            assertEquals("anthropic", created["provider_override"]?.jsonPrimitive?.content)
            assertEquals("high", created["reasoning_effort"]?.jsonPrimitive?.content)

            val changed = server.takeRequest()
            assertEquals("PATCH", changed.method)
            assertEquals("/api/plugins/kanban/tasks/c9", changed.url.encodedPath)
            val changedBody = parseObject(changed.body?.utf8().orEmpty())
            assertEquals("claude-sonnet-5-5", changedBody["model_override"]?.jsonPrimitive?.content)
            assertEquals("anthropic", changedBody["provider_override"]?.jsonPrimitive?.content)
            assertEquals("none", changedBody["reasoning_effort"]?.jsonPrimitive?.content)
            assertFalse(changedBody.containsKey("clear_model_override"))
            assertFalse(changedBody.containsKey("clear_reasoning_effort"))

            val cleared = parseObject(server.takeRequest().body?.utf8().orEmpty())
            assertEquals(true, cleared["clear_model_override"]?.jsonPrimitive?.boolean)
            assertEquals(true, cleared["clear_reasoning_effort"]?.jsonPrimitive?.boolean)
            assertFalse(cleared.containsKey("model_override"))
            assertFalse(cleared.containsKey("provider_override"))
            assertFalse(cleared.containsKey("reasoning_effort"))

            val untouched = parseObject(server.takeRequest().body?.utf8().orEmpty())
            listOf(
                "model_override",
                "provider_override",
                "reasoning_effort",
                "clear_model_override",
                "clear_reasoning_effort",
            ).forEach { key -> assertFalse("title-only edit omits $key", untouched.containsKey(key)) }
        } finally {
            runCatching { server.close() }
        }
    }

    @Test
    fun pluginLinksBulkBoardManagementAndDispatchUsePluginContracts() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"ok":true,"gated":false}"""))
            server.enqueue(json("""{"ok":true}"""))
            server.enqueue(json("""{"results":[{"id":"c9","ok":true}]}"""))
            server.enqueue(
                json(
                    """{"spawned":[],"promoted":[],"reclaimed":[],"skipped_unassigned":[],"skipped_nonspawnable":[],"auto_blocked":[],"timed_out":[],"crashed":[]}""",
                ),
            )
            server.enqueue(json("""{"board":{"slug":"new"},"current":"new"}"""))
            server.enqueue(json("""{"board":{"slug":"new"}}"""))
            server.enqueue(json("""{"result":"archived","current":"main"}"""))
            server.enqueue(json("""{"current":"main"}"""))
            val repository = hermesRepository(server)

            val link = repository.addDependency("release", KanbanDependencyRequestBody("p1", "c9"))
            val unlink = repository.removeDependency("release", KanbanDependencyRequestBody("p1", "c9"))
            val bulk = repository.performBulkAction(
                "release",
                KanbanBulkActionRequestBody(ids = listOf("c9"), status = "ready"),
            )
            val dispatch = repository.dispatch("release", dryRun = false)
            val createdBoard = repository.createBoard(
                KanbanCreateBoardRequest("new", "New", "Desc", "🚀", "#ff8800"),
            )
            val editedBoard = repository.editBoard(
                KanbanEditBoardRequest("new", "New 2", "Desc 2", "✓", "#00aa00"),
            )
            val archivedBoard = repository.archiveBoard("new")
            val activeBoard = repository.makeBoardActive("main")

            assertEquals(true, link.ok)
            assertEquals("p1", link.prerequisiteId)
            assertEquals("c9", link.dependentId)
            assertEquals(false, link.readOnly)
            assertEquals(true, unlink.ok)
            assertEquals("p1", unlink.prerequisiteId)
            assertEquals("c9", unlink.dependentId)
            assertEquals(false, bulk.readOnly)
            assertEquals("c9", bulk.results?.single()?.cardId)
            assertEquals(0, dispatch.spawned)
            assertEquals(false, createdBoard.readOnly)
            assertEquals("new", createdBoard.current)
            assertEquals(false, editedBoard.readOnly)
            assertEquals(false, archivedBoard.readOnly)
            assertEquals("main", archivedBoard.current)
            assertEquals(false, activeBoard.readOnly)
            assertEquals("main", activeBoard.current)

            val addLink = server.takeRequest()
            assertEquals("POST", addLink.method)
            assertEquals("/api/plugins/kanban/links", addLink.url.encodedPath)
            assertEquals("release", addLink.url.queryParameter("board"))
            val addLinkBody = parseObject(addLink.body?.utf8().orEmpty())
            assertEquals("p1", addLinkBody["parent_id"]?.jsonPrimitive?.content)
            assertEquals("c9", addLinkBody["child_id"]?.jsonPrimitive?.content)

            val removeLink = server.takeRequest()
            assertEquals("DELETE", removeLink.method)
            assertEquals("/api/plugins/kanban/links", removeLink.url.encodedPath)
            assertEquals("release", removeLink.url.queryParameter("board"))
            assertEquals("p1", removeLink.url.queryParameter("parent_id"))
            assertEquals("c9", removeLink.url.queryParameter("child_id"))
            assertEquals(0L, removeLink.bodySize)

            val bulkRequest = server.takeRequest()
            assertEquals("POST", bulkRequest.method)
            assertEquals("/api/plugins/kanban/tasks/bulk", bulkRequest.url.encodedPath)
            assertEquals("release", bulkRequest.url.queryParameter("board"))
            val bulkBody = parseObject(bulkRequest.body?.utf8().orEmpty())
            assertEquals("c9", bulkBody["ids"]?.jsonArray?.single()?.jsonPrimitive?.content)
            assertEquals("ready", bulkBody["status"]?.jsonPrimitive?.content)

            val dispatchRequest = server.takeRequest()
            assertEquals("POST", dispatchRequest.method)
            assertEquals("/api/plugins/kanban/dispatch", dispatchRequest.url.encodedPath)
            assertEquals("release", dispatchRequest.url.queryParameter("board"))
            assertEquals("false", dispatchRequest.url.queryParameter("dry_run"))
            assertEquals("8", dispatchRequest.url.queryParameter("max"))
            assertEquals("{}", dispatchRequest.body?.utf8())

            val createBoard = server.takeRequest()
            assertEquals("POST", createBoard.method)
            assertEquals("/api/plugins/kanban/boards", createBoard.url.encodedPath)
            val createBoardBody = parseObject(createBoard.body?.utf8().orEmpty())
            assertEquals("new", createBoardBody["slug"]?.jsonPrimitive?.content)
            assertEquals("New", createBoardBody["name"]?.jsonPrimitive?.content)
            assertEquals("Desc", createBoardBody["description"]?.jsonPrimitive?.content)
            assertEquals("🚀", createBoardBody["icon"]?.jsonPrimitive?.content)
            assertEquals("#ff8800", createBoardBody["color"]?.jsonPrimitive?.content)

            val editBoard = server.takeRequest()
            assertEquals("PATCH", editBoard.method)
            assertEquals("/api/plugins/kanban/boards/new", editBoard.url.encodedPath)
            val editBoardBody = parseObject(editBoard.body?.utf8().orEmpty())
            assertEquals("New 2", editBoardBody["name"]?.jsonPrimitive?.content)
            assertEquals("Desc 2", editBoardBody["description"]?.jsonPrimitive?.content)

            val archiveBoard = server.takeRequest()
            assertEquals("DELETE", archiveBoard.method)
            assertEquals("/api/plugins/kanban/boards/new", archiveBoard.url.encodedPath)
            assertEquals("false", archiveBoard.url.queryParameter("delete"))

            val activateBoard = server.takeRequest()
            assertEquals("POST", activateBoard.method)
            assertEquals("/api/plugins/kanban/boards/main/switch", activateBoard.url.encodedPath)
        } finally {
            runCatching { server.close() }
        }
    }

    @Test
    fun pollingFallbackReadsPluginBoardAndStreamUrlIsPluginWebSocket() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"columns":[{"name":"todo","tasks":[]}],"latest_event_id":12}"""))
            server.enqueue(json("""{"columns":[{"name":"todo","tasks":[]}],"latest_event_id":12}"""))
            var recorded: HttpUrl? = null
            val client = hermesClient(server)
            val repository = KanbanRepository(
                client = client,
                streamingClient = object : KanbanEventStreamingClient {
                    override fun stream(url: HttpUrl): Flow<KanbanStreamFrame> {
                        recorded = url
                        return emptyFlow()
                    }
                },
            )

            val envelope = repository.events("release", since = 5, limit = 200)
            val caughtUp = repository.events("release", since = 20, limit = 200)
            repository.eventStream("release", 12).toList()

            assertEquals(emptyList<Any>(), envelope.events)
            assertEquals(12, envelope.cursor)
            assertEquals(12, envelope.latestEventId)
            assertEquals(20, caughtUp.cursor)
            val poll = server.takeRequest()
            assertEquals("/api/plugins/kanban/board", poll.url.encodedPath)
            assertEquals("release", poll.url.queryParameter("board"))
            server.takeRequest()

            assertEquals("http", recorded?.scheme)
            assertEquals("/api/plugins/kanban/events", recorded?.encodedPath)
            assertEquals("release", recorded?.queryParameter("board"))
            assertEquals("12", recorded?.queryParameter("since"))
        } finally {
            runCatching { server.close() }
        }
    }

    @Test
    fun hermesConfigDoesNotRequireWebuiColumnsAndStillRejectsEmptySnapshot() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"default_tenant":"","lane_by_profile":true}"""))
            server.enqueue(json("""{"boards":[{"slug":"main"}],"current":"main"}"""))
            server.enqueue(json("""{"columns":[],"latest_event_id":0}"""))

            val error = runCatching { hermesRepository(server).compatibilityHandshake() }.exceptionOrNull()

            assertTrue(error is KanbanContractViolation.MissingBoardSnapshot)
        } finally {
            runCatching { server.close() }
        }
    }

    private fun json(body: String): MockResponse = MockResponse.Builder()
        .code(200)
        .addHeader("Content-Type", "application/json")
        .body(body)
        .build()

    private fun errorJson(code: Int, body: String): MockResponse = MockResponse.Builder()
        .code(code)
        .addHeader("Content-Type", "application/json")
        .body(body)
        .build()

    private fun parseObject(body: String): JsonObject =
        HermesJson.parseToJsonElement(body).jsonObject
}
