package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.SseStreamClient
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.data.repository.ChatRepository
import com.uzairansar.hermex.data.repository.RecordingCacheDao
import com.uzairansar.hermex.data.transport.FakeChatHostTransport
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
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
 * `/sessions`, `/resume <name>` and `/yolo` (#346, iOS `SlashCommandCatalog` 224-251,
 * `hermesSessionList(searching:)`, `resumeHermesSession(named:)`, `toggleHermesApprovalBypassFromSlashCommand`
 * #1053 / #1036).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SlashSessionsResumeYoloTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    /**
     * `/yolo` turns this session's approval bypass on and says so, then turns it back off and says
     * that too; both answers go to `POST /api/session/yolo` with the flag toggled.
     */
    @Test
    fun yoloTogglesTheSessionApprovalBypassAndSaysSo() = runTest {
        val posts = CopyOnWriteArrayList<String>()
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/api/session" -> json(
                        """{"session":{"session_id":"session-1","title":"Chat","profile":"default","messages":[]}}""",
                    )
                    "/api/models" -> json("""{"models":[]}""")
                    "/api/profiles" -> json("""{"profiles":[]}""")
                    "/api/workspaces" -> json("""{"workspaces":[]}""")
                    "/api/reasoning" -> json("""{"supported_efforts":[]}""")
                    "/api/commands" -> json("""{"commands":[]}""")
                    "/api/skills" -> json("""{"skills":[]}""")
                    "/api/session/yolo" -> if (request.method == "POST") {
                        val body = request.body?.utf8().orEmpty()
                        posts += body
                        val enabled = body.contains("\"enabled\":true")
                        json("""{"yolo_enabled":$enabled}""")
                    } else {
                        json("""{"yolo_enabled":false}""")
                    }
                    else -> json("{}")
                }
            }
            server.start()

            val repository = webuiRepository(server)
            val viewModel = ChatViewModel(
                sessionId = "session-1",
                repository = repository,
                pendingStateStore = InMemoryPendingStateStore(),
            ).also { mainDispatcherRule.trackViewModel(it) }

            viewModel.load()
            awaitUntil { viewModel.state.value.sessionProfile == "default" }

            viewModel.updateDraft("/yolo")
            viewModel.send()
            awaitUntil { viewModel.state.value.notice != null }

            assertTrue(viewModel.state.value.isSessionApprovalBypassEnabled)
            assertEquals(
                "Approvals are skipped in this chat. Run /yolo again to turn them back on.",
                viewModel.state.value.notice,
            )

            viewModel.updateDraft("/yolo")
            viewModel.send()
            awaitUntil { viewModel.state.value.notice == "Approvals are back on in this chat." }

            assertFalse(viewModel.state.value.isSessionApprovalBypassEnabled)
            assertEquals(2, posts.size)
            assertTrue(posts[0].contains("\"enabled\":true"))
            assertTrue(posts[1].contains("\"enabled\":false"))
        } finally {
            server.close()
        }
    }

    /**
     * In a Hermes chat `/sessions` asks the route to leave for the Sessions list, `/resume <name>`
     * opens the one session titled exactly that (ignoring case) and an ambiguous, empty or missing
     * title falls to the Sessions list instead of opening the wrong chat.
     */
    @Test
    fun sessionsAndResumeRouteToTheSessionsListOrOneTitleMatch() = runTest {
        val searches = CopyOnWriteArrayList<String>()
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/api/session" -> json(
                        """{"session":{"session_id":"session-1","title":"Chat","profile":"default","messages":[]}}""",
                    )
                    "/api/models" -> json("""{"models":[]}""")
                    "/api/profiles" -> json("""{"profiles":[]}""")
                    "/api/workspaces" -> json("""{"workspaces":[]}""")
                    "/api/reasoning" -> json("""{"supported_efforts":[]}""")
                    "/api/commands" -> json("""{"commands":[]}""")
                    "/api/skills" -> json("""{"skills":[]}""")
                    "/api/session/yolo" -> json("""{"yolo_enabled":false}""")
                    "/api/sessions/search" -> {
                        val query = request.url.queryParameter("q").orEmpty()
                        searches += query
                        when (query.lowercase()) {
                            "alpha" -> json("""{"results":[{"session_id":"abc","title":"Alpha","profile":"default"}]}""")
                            "multi" -> json(
                                """{"results":[{"session_id":"one","title":"Multi","profile":"default"},""" +
                                    """{"session_id":"two","title":"Multi","profile":"default"}]}""",
                            )
                            else -> json("""{"results":[]}""")
                        }
                    }
                    else -> json("{}")
                }
            }
            server.start()

            val transport = canonicalTransport()
            val repository = canonicalRepository(server, transport, backgroundScope)
            val viewModel = ChatViewModel(
                sessionId = "session-1",
                repository = repository,
                pendingStateStore = InMemoryPendingStateStore(),
            ).also { mainDispatcherRule.trackViewModel(it) }

            viewModel.load()
            awaitUntil { viewModel.state.value.sessionProfile == "default" }
            viewModel.loadComposerConfig()
            awaitUntil { transport.opened == 1 }
            transport.ready(canonical = true)
            awaitUntil { viewModel.state.value.isHostSessionCanonical }

            viewModel.updateDraft("/sessions")
            viewModel.send()
            awaitUntil { viewModel.state.value.openSessionsList }
            assertEquals("", viewModel.state.value.draft)
            viewModel.consumeOpenSessionsList()
            assertFalse(viewModel.state.value.openSessionsList)

            viewModel.updateDraft("/resume Alpha")
            viewModel.send()
            awaitUntil { viewModel.state.value.openSessionId == "abc" }
            assertEquals("Alpha", searches.last())
            viewModel.consumeOpenSession()

            viewModel.updateDraft("/resume multi")
            viewModel.send()
            awaitUntil { viewModel.state.value.openSessionsList }
            assertFalse("two matches must not open a chat", viewModel.state.value.openSessionId == "one" || viewModel.state.value.openSessionId == "two")
            viewModel.consumeOpenSessionsList()

            viewModel.updateDraft("/resume missing")
            viewModel.send()
            awaitUntil { viewModel.state.value.openSessionsList }
            viewModel.consumeOpenSessionsList()

            viewModel.updateDraft("/resume")
            viewModel.send()
            awaitUntil { viewModel.state.value.openSessionsList }
        } finally {
            server.close()
        }
    }

    /** A chat with no host socket (a webui server) answers like iOS's unsupported command. */
    @Test
    fun sessionsOnAWebuiChatAnswersUnsupported() = runTest {
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/api/session" -> json(
                        """{"session":{"session_id":"session-1","title":"Chat","profile":"default","messages":[]}}""",
                    )
                    "/api/models" -> json("""{"models":[]}""")
                    "/api/profiles" -> json("""{"profiles":[]}""")
                    "/api/workspaces" -> json("""{"workspaces":[]}""")
                    "/api/reasoning" -> json("""{"supported_efforts":[]}""")
                    "/api/commands" -> json("""{"commands":[]}""")
                    "/api/skills" -> json("""{"skills":[]}""")
                    "/api/session/yolo" -> json("""{"yolo_enabled":false}""")
                    else -> json("{}")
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

            viewModel.updateDraft("/sessions")
            viewModel.send()

            assertFalse(viewModel.state.value.openSessionsList)
            assertEquals("This command is not available in the mobile app.", viewModel.state.value.error)
        } finally {
            server.close()
        }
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

    private fun canonicalTransport(): FakeChatHostTransport = FakeChatHostTransport().apply {
        answer = { method, id ->
            when (method) {
                HermesMethod.SessionResume -> HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject {
                        put("session_id", "session-1")
                        put("subscription_id", "sub-1")
                        put("running", false)
                        put("revision", 1)
                        put("execution_generation", 1)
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
