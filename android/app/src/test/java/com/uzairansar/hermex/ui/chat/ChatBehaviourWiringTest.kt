package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.model.ModelSummary
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.SseStreamClient
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.data.preferences.ModelFavoriteKey
import com.uzairansar.hermex.data.preferences.ModelPreset
import com.uzairansar.hermex.data.preferences.ModelPresetPersisting
import com.uzairansar.hermex.data.repository.ChatRepository
import com.uzairansar.hermex.data.repository.RecordingCacheDao
import com.uzairansar.hermex.data.transport.FakeChatHostTransport
import com.uzairansar.hermex.transport.HermesEvent
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * v2.5.0 chat behaviour wiring: `/resume <id>` (#1798), session.updated fences (#1796), and
 * per-model Thinking/Fast presets (#1770/#1775). Each test fails without its code path.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatBehaviourWiringTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun resumeOpensAnExactSessionIdBeforeAnyTitleMatch() = runTest {
        val searches = CopyOnWriteArrayList<String>()
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when {
                    request.url.encodedPath == "/api/sessions/k-19" -> json(
                        """{"id":"k-19","title":"K-19","profile":"default"}""",
                    )
                    request.url.encodedPath == "/api/sessions" -> json("""{}""")
                    request.url.encodedPath == "/api/sessions/search" -> {
                        searches += request.url.queryParameter("q").orEmpty()
                        json(
                            """{"results":[{"session_id":"k-81","title":"K-19","profile":"default"}]}""",
                        )
                    }
                    else -> baseRoutes(request)
                }
            }
            server.start()
            val transport = canonicalTransport(running = false, generation = 1, revision = 1)
            val viewModel = ChatViewModel(
                sessionId = "session-1",
                repository = canonicalRepository(server, transport, backgroundScope),
                pendingStateStore = InMemoryPendingStateStore(),
            ).also { mainDispatcherRule.trackViewModel(it) }
            viewModel.load()
            awaitUntil { viewModel.state.value.sessionProfile == "default" }
            viewModel.loadComposerConfig()
            awaitUntil { transport.opened == 1 }
            transport.ready(canonical = true)
            awaitUntil { viewModel.state.value.isHostSessionCanonical }

            viewModel.updateDraft("/resume k-19")
            viewModel.send()
            awaitUntil { viewModel.state.value.openSessionId == "k-19" }
            assertTrue("an exact id must not fall back to a title search: $searches", searches.isEmpty())
        } finally {
            server.close()
        }
    }

    @Test
    fun sessionUpdatedAdoptsTheExecutionGenerationInItsPayload() = runTest {
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = baseRoutes(request)
            }
            server.start()
            val transport = canonicalTransport(running = false, generation = 1, revision = 1)
            val viewModel = ChatViewModel(
                sessionId = "session-1",
                repository = canonicalRepository(server, transport, backgroundScope),
                pendingStateStore = InMemoryPendingStateStore(),
            ).also { mainDispatcherRule.trackViewModel(it) }
            viewModel.load()
            awaitUntil { viewModel.state.value.sessionProfile == "default" }
            viewModel.loadComposerConfig()
            awaitUntil { transport.opened == 1 }
            transport.ready(canonical = true)
            awaitUntil { viewModel.state.value.hostSessionGeneration == 1 }

            viewModel.applyHostEvent(
                HermesEvent.Other(
                    "session.updated",
                    buildJsonObject {
                        put("operation", "reasoning")
                        put("revision", 2)
                        put("execution_generation", 2)
                    },
                ),
            )

            assertEquals(2, viewModel.state.value.hostSessionGeneration)
            assertEquals(2, viewModel.state.value.hostSessionRevision)
        } finally {
            server.close()
        }
    }

    @Test
    fun hostNoticesAndCompactingReachTheChatState() = runTest {
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = baseRoutes(request)
            }
            server.start()
            val transport = canonicalTransport(running = false, generation = 1, revision = 1)
            val viewModel = ChatViewModel(
                sessionId = "session-1",
                repository = canonicalRepository(server, transport, backgroundScope),
                pendingStateStore = InMemoryPendingStateStore(),
            ).also { mainDispatcherRule.trackViewModel(it) }
            viewModel.load()
            awaitUntil { viewModel.state.value.sessionProfile == "default" }
            viewModel.loadComposerConfig()
            awaitUntil { transport.opened == 1 }
            transport.ready(canonical = true)
            awaitUntil { viewModel.state.value.isHostSessionCanonical }

            viewModel.applyHostEvent(
                HermesEvent.Other(
                    "notification.show",
                    buildJsonObject {
                        put("key", "model_switch.dropped")
                        put("level", "warn")
                        put("text", "This model switch was dropped.")
                    },
                ),
            )
            assertEquals("This model switch was dropped.", viewModel.state.value.hostNotice?.text)
            assertEquals(
                HermesHostNotices.Notice.Level.Warning,
                viewModel.state.value.hostNotice?.level,
            )
            viewModel.dismissHostNotice()
            assertTrue(viewModel.state.value.hostNotice == null)

            viewModel.applyHostEvent(
                HermesEvent.Other(
                    "status.update",
                    buildJsonObject { put("kind", "compacting") },
                ),
            )
            assertTrue(viewModel.state.value.isCompacting)
            viewModel.applyHostEvent(
                HermesEvent.Other(
                    "status.update",
                    buildJsonObject { put("kind", "compacted") },
                ),
            )
            assertFalse(viewModel.state.value.isCompacting)
        } finally {
            server.close()
        }
    }

    @Test
    fun pickingAModelAppliesItsRememberedThinkingAndRemembersAChange() = runTest {
        val reasoningBodies = CopyOnWriteArrayList<String>()
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/api/session/update" -> json(
                        """{"session":{"session_id":"session-1","title":"Chat","profile":"default","model":"strong-model","model_provider":"p","messages":[]}}""",
                    )
                    "/api/reasoning" -> {
                        if (request.method == "POST") {
                            val body = request.method + " " + request.body?.utf8().orEmpty()
                            reasoningBodies += body
                            json("""{"effort":"low","supported_efforts":["low","high"],"supports_reasoning_effort":true}""")
                        } else {
                            json("""{"effort":"high","supported_efforts":["low","high"],"supports_reasoning_effort":true}""")
                        }
                    }
                    else -> baseRoutes(request)
                }
            }
            server.start()
            val presets = FakePresetStore(
                mutableMapOf(ModelFavoriteKey("strong-model", "p") to ModelPreset(effort = "low")),
            )
            val repository = webuiRepository(server)
            val viewModel = ChatViewModel(
                sessionId = "session-1",
                repository = repository,
                pendingStateStore = InMemoryPendingStateStore(),
                modelPresets = presets,
            ).also { mainDispatcherRule.trackViewModel(it) }
            viewModel.load()
            awaitUntil { viewModel.state.value.sessionProfile == "default" }
            viewModel.loadComposerConfig()
            awaitUntil { viewModel.state.value.modelOptions.any { it.id == "strong-model" } }
            awaitUntil { viewModel.state.value.showsReasoningControl }

            viewModel.selectModel(ModelSummary(id = "strong-model", name = "strong-model", provider = "p"))
            awaitUntil { viewModel.state.value.selectedModel?.id == "strong-model" }
            awaitUntil {
                reasoningBodies.any { it.contains("\"effort\":\"low\"") } &&
                    viewModel.state.value.selectedReasoning == "low"
            }

            assertEquals("low", viewModel.state.value.selectedReasoning)
            assertTrue(
                "the pick sends the remembered effort: $reasoningBodies",
                reasoningBodies.any { it.contains("\"effort\":\"low\"") },
            )

            viewModel.selectReasoning("high")
            awaitUntil {
                reasoningBodies.any { it.contains("\"effort\":\"high\"") } &&
                    presets.preset(repository.serverUrl, ModelFavoriteKey("strong-model", "p"))?.effort == "high"
            }
            assertEquals("high", presets.preset(repository.serverUrl, ModelFavoriteKey("strong-model", "p"))?.effort)
        } finally {
            server.close()
        }
    }

    @Test
    fun aWebuiModelPickStillReadsTheWebuiReasoningLadder() = runTest {
        // Legacy webui path: the pick's follow-up `GET /api/reasoning` still feeds the Thinking
        // ladder (#596 only removes that request on a Hermes host).
        val reasoningGetPaths = CopyOnWriteArrayList<String>()
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/api/session/update" -> json(
                        """{"session":{"session_id":"session-1","title":"Chat","profile":"default","model":"strong-model","model_provider":"p","messages":[]}}""",
                    )
                    "/api/reasoning" -> {
                        if (request.method == "GET") reasoningGetPaths += request.url.encodedPath
                        json("""{"effort":"high","supported_efforts":["low","high"],"supports_reasoning_effort":true}""")
                    }
                    else -> baseRoutes(request)
                }
            }
            server.start()
            val viewModel = ChatViewModel(
                sessionId = "session-1",
                repository = webuiRepository(server),
                pendingStateStore = InMemoryPendingStateStore(),
            ).also { mainDispatcherRule.trackViewModel(it) }
            viewModel.load()
            awaitUntil { viewModel.state.value.sessionProfile == "default" }
            viewModel.loadComposerConfig()
            awaitUntil { viewModel.state.value.modelOptions.any { it.id == "strong-model" } }

            viewModel.selectModel(ModelSummary(id = "strong-model", name = "strong-model", provider = "p"))
            awaitUntil { viewModel.state.value.notice != null || viewModel.state.value.error != null }
            awaitUntil { viewModel.state.value.supportedReasoningEfforts == listOf("low", "high") }

            assertTrue("a webui pick still reads /api/reasoning: $reasoningGetPaths", reasoningGetPaths.isNotEmpty())
            val state = viewModel.state.value
            assertEquals(null, state.error)
            assertEquals("Model set to strong-model.", state.notice)
            assertEquals(listOf("low", "high"), state.supportedReasoningEfforts)
            assertEquals(true, state.supportsReasoningEffort)
            assertEquals("high", state.selectedReasoning)
        } finally {
            server.close()
        }
    }

    @Test
    fun aMissingReasoningEndpointNeverOverwritesAWebuiModelPicksNotice() = runTest {
        // A webui that lacks `/api/reasoning` (404) must not turn a healthy pick into the
        // "Could Not Load Messages" error state (#596).
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/api/session/update" -> json(
                        """{"session":{"session_id":"session-1","title":"Chat","profile":"default","model":"strong-model","model_provider":"p","messages":[]}}""",
                    )
                    "/api/reasoning" -> MockResponse.Builder()
                        .code(404)
                        .body("""{"error":"No such API endpoint"}""")
                        .build()
                    else -> baseRoutes(request)
                }
            }
            server.start()
            val viewModel = ChatViewModel(
                sessionId = "session-1",
                repository = webuiRepository(server),
                pendingStateStore = InMemoryPendingStateStore(),
            ).also { mainDispatcherRule.trackViewModel(it) }
            viewModel.load()
            awaitUntil { viewModel.state.value.sessionProfile == "default" }
            viewModel.loadComposerConfig()
            awaitUntil { viewModel.state.value.modelOptions.any { it.id == "strong-model" } }

            viewModel.selectModel(ModelSummary(id = "strong-model", name = "strong-model", provider = "p"))
            awaitUntil { viewModel.state.value.notice != null || viewModel.state.value.error != null }
            val scheduler = mainDispatcherRule.dispatcher.scheduler
            repeat(20) {
                scheduler.runCurrent()
                Thread.sleep(5)
            }
            val state = viewModel.state.value
            assertEquals(null, state.error)
            assertEquals("Model set to strong-model.", state.notice)
            assertEquals("strong-model", state.selectedModel?.id)
        } finally {
            server.close()
        }
    }

    private fun baseRoutes(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
        "/api/session" -> json(
            """{"session":{"session_id":"session-1","title":"Chat","profile":"default","model":"fast-model","model_provider":"p","messages":[]}}""",
        )
        "/api/models" -> json(
            """{"models":[{"id":"fast-model","name":"fast-model","provider":"p"},{"id":"strong-model","name":"strong-model","provider":"p"}]}""",
        )
        "/api/profiles" -> json("""{"profiles":[{"name":"default","is_default":true}]}""")
        "/api/workspaces" -> json("""{"workspaces":[]}""")
        "/api/reasoning" -> json(
            """{"effort":"high","supported_efforts":["low","high"],"supports_reasoning_effort":true}""",
        )
        "/api/commands" -> json("""{"commands":[]}""")
        "/api/skills" -> json("""{"skills":[]}""")
        "/api/session/yolo" -> json("""{"yolo_enabled":false}""")
        else -> json("{}")
    }

    private fun webuiRepository(server: MockWebServer): ChatRepository = ChatRepository(
        client = HermesApiClient(server.url("/"), OkHttpClient()),
        cacheDao = RecordingCacheDao(),
        cacheOwnership = ServerCacheOwnership(),
        sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
        hostTransport = null,
        hostSocketsEnabled = true,
    )

    private fun canonicalRepository(
        server: MockWebServer,
        transport: FakeChatHostTransport,
        scope: kotlinx.coroutines.CoroutineScope,
    ): ChatRepository = ChatRepository(
        client = HermesApiClient(server.url("/"), OkHttpClient()),
        cacheDao = RecordingCacheDao(),
        cacheOwnership = ServerCacheOwnership(),
        sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
        hostTransport = transport,
        hostSocketsEnabled = true,
        hostSessionScope = scope,
    )

    private fun canonicalTransport(running: Boolean, generation: Int, revision: Int): FakeChatHostTransport =
        FakeChatHostTransport().apply {
            answer = { method, id ->
                when (method) {
                    HermesMethod.SessionResume -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put("session_id", "session-1")
                            put("subscription_id", "sub-1")
                            put("running", running)
                            put("revision", revision)
                            put("execution_generation", generation)
                            put("messages", JsonArray(emptyList()))
                            put("pending", JsonArray(emptyList()))
                        },
                    )
                    else -> null
                }
            }
        }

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

    private class FakePresetStore(
        private val presets: MutableMap<ModelFavoriteKey, ModelPreset>,
    ) : ModelPresetPersisting {
        override fun preset(serverUrl: String, key: ModelFavoriteKey): ModelPreset? = presets[key]
        override fun recordEffort(serverUrl: String, key: ModelFavoriteKey, effort: String) {
            presets[key] = (presets[key] ?: ModelPreset()).copy(effort = effort)
        }
        override fun recordFast(serverUrl: String, key: ModelFavoriteKey, fast: Boolean) {
            presets[key] = (presets[key] ?: ModelPreset()).copy(fast = fast)
        }
        override fun remove(serverUrl: String) {
            presets.clear()
        }
    }

    private class InMemoryPendingStateStore(
        @Volatile var state: PersistedChatPendingState = PersistedChatPendingState(),
    ) : ChatPendingStatePersisting {
        override fun load(): PersistedChatPendingState = state
        override fun save(state: PersistedChatPendingState, durable: Boolean) {
            this.state = state
        }
        override fun clear() {
            state = PersistedChatPendingState()
        }
    }
}
