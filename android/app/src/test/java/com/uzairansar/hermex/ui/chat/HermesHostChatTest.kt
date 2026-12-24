package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.model.ModelSummary
import com.uzairansar.hermex.core.model.ProfileSummary
import com.uzairansar.hermex.core.network.Endpoint
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.SseStreamClient
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.data.repository.ChatRepository
import com.uzairansar.hermex.data.repository.RecordingCacheDao
import com.uzairansar.hermex.data.repository.ResultState
import com.uzairansar.hermex.data.transport.FakeChatHostTransport
import com.uzairansar.hermex.data.transport.HermesComposerSnapshot
import com.uzairansar.hermex.data.transport.HermesSessionWriteReply
import com.uzairansar.hermex.data.transport.HermesSessionWriteWire
import com.uzairansar.hermex.data.transport.HermesSocketChatConfig
import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Issue #530: a Hermes host (hermes-agent 1.0.6) loads its transcript from
 * `GET /api/sessions/{key}/messages`, attaches its socket without depending on the webui composer
 * REST calls, applies `session.resume` messages, reads composer data over `/api/ws`, and routes
 * create/branch/model writes over the socket adapters instead of the webui `/api/session` routes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HermesHostChatTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun sessionMessagesEndpointCarriesHermesTranscriptQuery() {
        val base = "https://hermes.example.com/".toHttpUrl()
        val newest = Endpoint.HermesSessionMessages(
            key = "key-1",
            profile = "personal",
            limit = 100,
            offset = 0,
        ).url(base)
        assertEquals("/api/sessions/key-1/messages", newest.encodedPath)
        assertEquals("personal", newest.queryParameter("profile"))
        assertEquals("latest", newest.queryParameter("order"))
        assertEquals("100", newest.queryParameter("limit"))
        assertEquals("0", newest.queryParameter("offset"))
        assertEquals("true", newest.queryParameter("include_compacted"))
        assertNull(newest.queryParameter("before_cursor"))

        val older = Endpoint.HermesSessionMessages(
            key = "key-1",
            profile = "personal",
            beforeCursor = "cursor-1",
        ).url(base)
        assertEquals("cursor-1", older.queryParameter("before_cursor"))
        assertNull(older.queryParameter("offset"))
    }

    @Test
    fun transcriptLoadsFromHermesMessagesAndOlderPageUsesTheCursor() = runTest {
        val transcriptRequests = CopyOnWriteArrayList<RecordedRequest>()
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    transcriptRequests += request
                    return when (request.url.encodedPath) {
                        "/api/sessions/session-1/messages" -> {
                            if (request.url.queryParameter("before_cursor") == "cursor-1") {
                                json(
                                    """
                                    {"session_id":"session-1","profile":"personal",
                                     "messages":[{"role":"user","content":"older prompt"}],
                                     "pagination":{"limit":100,"offset":0,"order":"latest","returned":1,"has_more":false,"next_cursor":null}}
                                    """.trimIndent(),
                                )
                            } else {
                                json(
                                    """
                                    {"session_id":"session-1","profile":"personal",
                                     "messages":[
                                       {"role":"user","content":"hello"},
                                       {"role":"assistant","content":"hi there"}
                                     ],
                                     "pagination":{"limit":100,"offset":0,"order":"latest","returned":2,"has_more":true,"next_cursor":"cursor-1"}}
                                    """.trimIndent(),
                                )
                            }
                        }
                        else -> MockResponse.Builder().code(404).body("""{"error":"unexpected"}""").build()
                    }
                }
            }
            server.start()
            val repository = repository(server, isHermesHost = true)

            val first = repository.loadSessionSnapshot("session-1", profile = "personal")
            assertTrue("expected data but was $first", first is ResultState.Data)
            val snapshot = (first as ResultState.Data).value
            assertEquals(listOf("hello", "hi there"), snapshot.messages.map { it.displayText })
            assertTrue(snapshot.hasOlderMessages)
            assertEquals(2, snapshot.messagesOffset)
            assertEquals("personal", snapshot.profile)
            val newest = transcriptRequests.single()
            assertEquals("/api/sessions/session-1/messages", newest.url.encodedPath)
            assertEquals("personal", newest.url.queryParameter("profile"))
            assertEquals("latest", newest.url.queryParameter("order"))
            assertEquals("100", newest.url.queryParameter("limit"))
            assertEquals("0", newest.url.queryParameter("offset"))
            assertEquals("true", newest.url.queryParameter("include_compacted"))

            val older = repository.loadOlderSessionSnapshot(
                sessionId = "session-1",
                before = 2,
                currentMessages = snapshot.messages,
                profile = "personal",
            )
            assertEquals(listOf("older prompt", "hello", "hi there"), older.messages.map { it.displayText })
            assertFalse(older.hasOlderMessages)
            val cursorRequest = transcriptRequests.last()
            assertEquals("cursor-1", cursorRequest.url.queryParameter("before_cursor"))
            assertNull(cursorRequest.url.queryParameter("offset"))
            assertTrue(transcriptRequests.none { it.url.encodedPath == "/api/session" })
        } finally {
            server.close()
        }
    }

    @Test
    fun hostAttachesWithoutComposerConfigAndAppliesResumeMessages() = runTest {
        val requests = CopyOnWriteArrayList<String>()
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request.url.encodedPath
                    return when (request.url.encodedPath) {
                        "/api/profiles/active" -> json("""{"active":"personal","current":"personal"}""")
                        "/api/profiles" -> json(
                            """{"profiles":[{"name":"personal","display_name":"Personal","is_active":true}],"active":"personal"}""",
                        )
                        "/api/sessions/session-1/messages" ->
                            MockResponse.Builder().code(404).body("""{"error":"missing"}""").build()
                        "/api/models", "/api/workspaces" ->
                            MockResponse.Builder().code(404).body("""{"error":"not found"}""").build()
                        else -> json("{}")
                    }
                }
            }
            server.start()
            val transport = FakeChatHostTransport()
            transport.answer = { method, id ->
                when (method) {
                    HermesMethod.SessionResume -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put("session_id", "session-1")
                            put("subscription_id", "sub-1")
                            put("running", false)
                            put("pending", JsonArray(emptyList()))
                            put(
                                "messages",
                                JsonArray(
                                    listOf(
                                        buildJsonObject {
                                            put("id", "row-1")
                                            put("role", "user")
                                            put("content", "from resume")
                                        },
                                    ),
                                ),
                            )
                        },
                    )
                    else -> null
                }
            }
            val client = HermesApiClient(server.url("/"), OkHttpClient(), isHermesHost = { true })
            val repository = ChatRepository(
                client = client,
                cacheDao = RecordingCacheDao(),
                cacheOwnership = ServerCacheOwnership(),
                sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
                hostTransport = transport,
                hostSocketsEnabled = true,
            )
            val viewModel = ChatViewModel("session-1", repository)
                .also { mainDispatcherRule.trackViewModel(it) }

            awaitUntil { transport.listeners.isNotEmpty() }
            transport.ready(canonical = true)
            awaitUntil { viewModel.state.value.messages.any { it.displayText == "from resume" } }

            val state = viewModel.state.value
            assertTrue(state.hostAttached)
            assertEquals("personal", state.hostSessionProfile)
            assertNull(state.error)
            assertFalse(viewModel.state.value.isLoading)
            val resume = transport.sentOf(HermesMethod.SessionResume)
            assertEquals("personal", resume?.params?.get("profile")?.jsonPrimitive?.contentOrNull)
            assertTrue(requests.none { it == "/api/session" })
            assertTrue(requests.none { it == "/api/workspaces" })
            assertTrue(requests.none { it == "/api/models" })
        } finally {
            server.close()
        }
    }

    @Test
    fun composerConfigReadsProfilesProjectsCommandsAndModelsOverTheSocket() = runTest {
        val requestedPaths = CopyOnWriteArrayList<String>()
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requestedPaths += request.url.encodedPath
                    return when (request.url.encodedPath) {
                        "/api/profiles/active" -> json("""{"current":"personal"}""")
                        "/api/sessions/session-1/messages" ->
                            json("""{"session_id":"session-1","profile":"personal","messages":[]}""")
                        else -> MockResponse.Builder().code(404).body("""{"error":"not found"}""").build()
                    }
                }
            }
            server.start()
            val configTransport = FakeChatHostTransport()
            configTransport.answer = { method, id ->
                when (method) {
                    HermesMethod.ProfilesList -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put(
                                "profiles",
                                JsonArray(
                                    listOf(
                                        buildJsonObject {
                                            put("name", "personal")
                                            put("display_name", "Personal")
                                            put("is_active", true)
                                        },
                                    ),
                                ),
                            )
                        },
                    )
                    HermesMethod.ProjectsTree -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put(
                                "projects",
                                JsonArray(
                                    listOf(
                                        buildJsonObject {
                                            put("id", "p1")
                                            put("label", "Work")
                                            put("path", "/work/project")
                                            put("isAuto", false)
                                            put("sessionIds", JsonArray(emptyList()))
                                        },
                                    ),
                                ),
                            )
                        },
                    )
                    HermesMethod.CommandsCatalog -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put(
                                "pairs",
                                JsonArray(
                                    listOf(
                                        JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("/help"), kotlinx.serialization.json.JsonPrimitive("Show help"))),
                                        JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("/model"), kotlinx.serialization.json.JsonPrimitive("Pick a model"))),
                                        JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("/work"), kotlinx.serialization.json.JsonPrimitive("Do focused work"))),
                                    ),
                                ),
                            )
                            put("skills", buildJsonObject { put("/work", buildJsonObject { put("origin", "user") }) })
                            put("canon", buildJsonObject { put("/model", "/model") })
                        },
                    )
                    HermesMethod.ModelOptions -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put("model", "gpt-5")
                            put("provider", "openai")
                            put(
                                "providers",
                                JsonArray(
                                    listOf(
                                        buildJsonObject {
                                            put("slug", "openai")
                                            put("name", "OpenAI")
                                            put("authenticated", true)
                                            put("models", JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("gpt-5"))))
                                        },
                                    ),
                                ),
                            )
                        },
                    )
                    else -> null
                }
            }
            val chatConfig = HermesSocketChatConfig(openTransport = { configTransport })
            val client = HermesApiClient(server.url("/"), OkHttpClient(), isHermesHost = { true })
            val repository = ChatRepository(
                client = client,
                cacheDao = RecordingCacheDao(),
                cacheOwnership = ServerCacheOwnership(),
                sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
                hostSocketsEnabled = false,
                isHermesHost = true,
                chatConfig = chatConfig,
            )
            val viewModel = ChatViewModel("session-1", repository)
                .also { mainDispatcherRule.trackViewModel(it) }

            awaitUntil { configTransport.listeners.isNotEmpty() }
            configTransport.ready(canonical = true)
            awaitUntil { viewModel.state.value.modelOptions.any { it.id == "gpt-5" } }

            val state = viewModel.state.value
            assertEquals(listOf("personal"), state.profileOptions.map { it.name })
            assertEquals(listOf("/work/project"), state.workspaceRoots.map { it.path })
            assertEquals(listOf("help", "model", "work"), state.agentCommands.map { it.name })
            assertEquals(listOf("work"), state.skillSuggestions.map { it.slug })
            assertEquals("Do focused work", state.skillSuggestions.first().description)
            assertEquals("gpt-5", state.selectedModel?.id)
            assertEquals("openai", state.selectedModel?.provider)
            assertFalse(state.isLoadingComposerConfig)
            assertNull(state.error)
            assertTrue(requestedPaths.none { it == "/api/models" })
            assertTrue(requestedPaths.none { it == "/api/workspaces" })
            assertTrue(requestedPaths.none { it == "/api/commands" })
            assertTrue(configTransport.methods().containsAll(listOf(
                HermesMethod.ProfilesList,
                HermesMethod.ProjectsTree,
                HermesMethod.CommandsCatalog,
                HermesMethod.ModelOptions,
            )))
        } finally {
            server.close()
        }
    }

    @Test
    fun newChatComposerDefaultsToActiveProfileAndItsDefaultModel() = runTest {
        // Issue #552: the gateway's profiles.list names no active profile (only is_default on the
        // default row), so the composer took `default` and the first catalog model instead of the
        // active profile and its default model. The host's /api/profiles/active is the truth.
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    return when (request.url.encodedPath) {
                        "/api/profiles/active" -> json("""{"active":"personal","current":"personal"}""")
                        "/api/profiles" -> json(
                            """{"profiles":[{"name":"default","is_default":true,"model":"deepseek-v4.1-flash","provider":"opencode-go"},{"name":"personal","display_name":"Personal","model":"personal-go","provider":"opencode-go"}]}""",
                        )
                        "/api/sessions/key-1/messages" ->
                            json("""{"session_id":"key-1","profile":"personal","messages":[]}""")
                        else -> MockResponse.Builder().code(404).body("""{"error":"not found"}""").build()
                    }
                }
            }
            server.start()
            val configTransport = FakeChatHostTransport()
            configTransport.answer = { method, id ->
                when (method) {
                    HermesMethod.ProfilesList -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put(
                                "profiles",
                                JsonArray(
                                    listOf(
                                        buildJsonObject {
                                            put("name", "default")
                                            put("is_default", true)
                                            put("model", "deepseek-v4.1-flash")
                                            put("provider", "opencode-go")
                                        },
                                        buildJsonObject {
                                            put("name", "personal")
                                            put("display_name", "Personal")
                                            put("model", "personal-go")
                                            put("provider", "opencode-go")
                                        },
                                    ),
                                ),
                            )
                        },
                    )
                    HermesMethod.ProjectsTree -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject { put("projects", JsonArray(emptyList())) },
                    )
                    HermesMethod.CommandsCatalog -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject { put("pairs", JsonArray(emptyList())) },
                    )
                    HermesMethod.ModelOptions -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put("model", "personal-go")
                            put("provider", "opencode-go")
                            put(
                                "providers",
                                JsonArray(
                                    listOf(
                                        buildJsonObject {
                                            put("slug", "opencode-go")
                                            put("name", "OpenCode Go")
                                            put("authenticated", true)
                                            put(
                                                "models",
                                                JsonArray(
                                                    listOf(
                                                        kotlinx.serialization.json.JsonPrimitive("deepseek-v4.1-flash"),
                                                        kotlinx.serialization.json.JsonPrimitive("personal-go"),
                                                    ),
                                                ),
                                            )
                                        },
                                    ),
                                ),
                            )
                        },
                    )
                    else -> null
                }
            }
            val chatConfig = HermesSocketChatConfig(openTransport = { configTransport })
            val writes = RecordingWriteWire { request ->
                when (request.method) {
                    HermesMethod.ConfigSet -> HermesSessionWriteReply.Answered(
                        buildJsonObject {
                            put("key", "model")
                            put("scope", "session")
                            put("value", "deepseek-v4.1-flash --provider opencode-go --session")
                        },
                    )
                    else -> HermesSessionWriteReply.Answered(buildJsonObject {})
                }
            }
            val client = HermesApiClient(server.url("/"), OkHttpClient(), isHermesHost = { true })
            val repository = ChatRepository(
                client = client,
                cacheDao = RecordingCacheDao(),
                cacheOwnership = ServerCacheOwnership(),
                sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
                hostSocketsEnabled = false,
                isHermesHost = true,
                sessionWrites = writes,
                chatConfig = chatConfig,
            )
            val viewModel = ChatViewModel("key-1", repository)
                .also { mainDispatcherRule.trackViewModel(it) }

            awaitUntil { configTransport.listeners.isNotEmpty() }
            configTransport.ready(canonical = true)
            awaitUntil { viewModel.state.value.modelOptions.isNotEmpty() && viewModel.state.value.selectedModel != null }

            val state = viewModel.state.value
            assertEquals("personal", state.activeProfileName)
            assertEquals("personal", state.selectedProfile?.name)
            assertEquals("personal", state.sessionProfile)
            assertEquals("personal-go", state.selectedModel?.id)
            assertEquals("opencode-go", state.selectedModel?.provider)
            assertEquals(
                "personal",
                configTransport.sentOf(HermesMethod.ProjectsTree)?.params?.textField("profile"),
            )
            assertEquals(
                "personal",
                configTransport.sentOf(HermesMethod.ModelOptions)?.params?.textField("profile"),
            )

            // The user can still override the model for this chat.
            viewModel.selectModel(ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode-go"))
            awaitUntil { viewModel.state.value.selectedModel?.id == "deepseek-v4.1-flash" && writes.requests.isNotEmpty() }
            assertEquals("deepseek-v4.1-flash", viewModel.state.value.selectedModel?.id)
            val modelRequest = writes.requests.first { it.method == HermesMethod.ConfigSet }
            assertEquals("model", modelRequest.params.textField("key"))
            assertEquals("personal", modelRequest.params.textField("profile"))
        } finally {
            server.close()
        }
    }

    @Test
    fun createBranchAndModelWritesGoOverTheSocketWire() = runTest {
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    MockResponse.Builder().code(404).body("""{"error":"unexpected"}""").build()
            }
            server.start()
            val writes = RecordingWriteWire { request ->
                when (request.method) {
                    HermesMethod.SessionCreate -> HermesSessionWriteReply.Answered(
                        buildJsonObject {
                            put("session_id", "rt-new")
                            put("stored_session_id", "key-new")
                        },
                    )
                    HermesMethod.SessionBranch -> HermesSessionWriteReply.Answered(
                        buildJsonObject { put("session_id", "key-branch") },
                    )
                    HermesMethod.ConfigSet -> HermesSessionWriteReply.Answered(
                        buildJsonObject {
                            put("key", "model")
                            put("scope", "session")
                            put("value", "gpt-5 --provider openai --session")
                        },
                    )
                    HermesMethod.SessionWorkspaceMove -> HermesSessionWriteReply.Answered(
                        buildJsonObject { put("cwd", "/new/folder") },
                    )
                    else -> HermesSessionWriteReply.Answered(buildJsonObject {})
                }
            }
            val client = HermesApiClient(server.url("/"), OkHttpClient(), isHermesHost = { true })
            val repository = ChatRepository(
                client = client,
                cacheDao = RecordingCacheDao(),
                cacheOwnership = ServerCacheOwnership(),
                sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
                hostSocketsEnabled = false,
                isHermesHost = true,
                sessionWrites = writes,
            )

            val created = repository.createSession(
                workspace = "/work",
                model = ModelSummary(id = "gpt-5", provider = "openai"),
                profile = ProfileSummary(name = "personal"),
            )
            assertEquals("key-new", created?.sessionId)
            val createRequest = writes.requests.first { it.method == HermesMethod.SessionCreate }
            assertEquals("personal", createRequest.params.textField("profile"))
            assertEquals("/work", createRequest.params.textField("cwd"))
            assertEquals("gpt-5", createRequest.params.textField("model"))
            assertEquals("openai", createRequest.params.textField("provider"))

            val branch = repository.branchSession("key-new", title = "Fork", keepCount = 3)
            assertEquals("key-branch", branch.session?.sessionId)
            val branchRequest = writes.requests.first { it.method == HermesMethod.SessionBranch }
            assertEquals("key-new", branchRequest.params.textField("session_id"))
            assertEquals("Fork", branchRequest.params.textField("name"))
            assertEquals("3", branchRequest.params.textField("count"))

            val modelConfig = repository.updateHostSessionModel(
                "key-new",
                ModelSummary(id = "gpt-5", provider = "openai"),
                profile = "personal",
            )
            assertEquals("gpt-5", modelConfig.model)
            assertEquals("openai", modelConfig.modelProvider)
            val modelRequest = writes.requests.first { it.method == HermesMethod.ConfigSet }
            assertEquals("model", modelRequest.params.textField("key"))
            assertEquals("session", modelRequest.params.textField("scope"))
            assertEquals("gpt-5 --provider openai --session", modelRequest.params.textField("value"))
            assertEquals("personal", modelRequest.params.textField("profile"))

            val workspaceConfig = repository.updateHostSessionWorkspace("key-new", "/new", profile = "personal")
            assertEquals("/new/folder", workspaceConfig.workspace)
            val moveRequest = writes.requests.first { it.method == HermesMethod.SessionWorkspaceMove }
            assertEquals("key-new", moveRequest.params.textField("session_key"))
            assertEquals("/new", moveRequest.params.textField("cwd"))
            assertEquals("personal", moveRequest.params.textField("profile"))

            assertTrue(writes.requests.none { it.method == "session.new" || it.method == "session.update" })
            assertEquals("no webui REST route should be called", 0, server.requestCount)
        } finally {
            server.close()
        }
    }

    private fun repository(server: MockWebServer, isHermesHost: Boolean): ChatRepository =
        ChatRepository(
            client = HermesApiClient(
                server.url("/"),
                OkHttpClient(),
                isHermesHost = { isHermesHost },
            ),
            cacheDao = RecordingCacheDao(),
            cacheOwnership = ServerCacheOwnership(),
            sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
        )

    private fun awaitUntil(condition: () -> Boolean) {
        val scheduler = mainDispatcherRule.dispatcher.scheduler
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition() && System.currentTimeMillis() < deadline) {
            scheduler.runCurrent()
            Thread.sleep(5)
        }
        scheduler.runCurrent()
        assertTrue("the awaited state did not arrive", condition())
    }

    private fun json(body: String): MockResponse = MockResponse.Builder()
        .code(200)
        .setHeader("Content-Type", "application/json")
        .body(body)
        .build()

    private fun JsonObject.textField(key: String): String? =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
}

private class RecordingWriteWire(
    private val respond: (HermesHostRequest) -> HermesSessionWriteReply,
) : HermesSessionWriteWire {
    val requests = CopyOnWriteArrayList<HermesHostRequest>()
    override suspend fun call(request: HermesHostRequest): HermesSessionWriteReply {
        requests += request
        return respond(request)
    }
}
