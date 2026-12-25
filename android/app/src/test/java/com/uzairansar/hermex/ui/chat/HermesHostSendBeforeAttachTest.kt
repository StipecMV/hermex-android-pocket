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
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Issue #634: a Hermes dashboard has no `/api/chat/start` (the root StaticFiles mount answers
 * 405 Method Not Allowed), so a Send before the host session is attached must wait for — or
 * start — the `/api/ws` attach and then submit canonically (`prompt.submit`), never the webui
 * REST route. A socket that really cannot be reached leaves a clear reconnect message instead
 * of the 405 banner. A webui keeps its REST send.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HermesHostSendBeforeAttachTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun sendBeforeAttachWaitsForResumeThenSubmitsCanonicallyWithoutChatStart() = runTest {
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    return when (request.url.encodedPath) {
                        "/api/chat/start" -> MockResponse.Builder()
                            .code(405)
                            .setHeader("Content-Type", "application/json")
                            .body("""{"detail":"Method Not Allowed"}""")
                            .build()
                        "/api/sessions/session-1/messages" -> json(
                            """{"session_id":"session-1","profile":"personal","messages":[],"pagination":{"has_more":false}}""",
                        )
                        "/api/profiles/active" -> json("""{"active":"personal","current":"personal"}""")
                        "/api/profiles" -> json(
                            """{"profiles":[{"name":"personal","display_name":"Personal","is_active":true}],"active":"personal"}""",
                        )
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
                            put("revision", 1)
                            put("execution_generation", 1)
                            put("messages", JsonArray(emptyList()))
                            put("pending", JsonArray(emptyList()))
                        },
                    )
                    HermesMethod.PromptSubmit -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put("admission_id", "a1")
                            put("status", "started")
                        },
                    )
                    else -> null
                }
            }
            val viewModel = ChatViewModel(
                sessionId = "session-1",
                repository = hermesRepository(server, transport, backgroundScope, isHermesHost = true),
                pendingStateStore = InMemoryPendingStateStore(),
            ).also { mainDispatcherRule.trackViewModel(it) }

            // The socket dial is open and waiting for the host handshake: nothing is attached yet.
            awaitUntil { transport.opened == 1 }
            assertFalse(viewModel.state.value.hostAttached)
            assertNull(transport.sentOf(HermesMethod.SessionResume))

            viewModel.updateDraft("hello")
            viewModel.send()
            scheduler().runCurrent()
            Thread.sleep(50)
            scheduler().runCurrent()

            // Held while attaching: no webui POST and no prompt yet.
            assertTrue(
                "a Hermes host send must never POST /api/chat/start: " +
                    requests.map { "${it.method} ${it.url.encodedPath}" },
                requests.none { it.url.encodedPath == "/api/chat/start" },
            )
            assertNull("the prompt waits for the attach", transport.sentOf(HermesMethod.PromptSubmit))

            transport.ready(canonical = true)
            awaitUntil { transport.sentOf(HermesMethod.PromptSubmit) != null }

            val submit = transport.sentOf(HermesMethod.PromptSubmit)!!
            assertEquals("hello", submit.params["text"]?.jsonPrimitive?.contentOrNull)
            assertEquals("session-1", submit.params["session_id"]?.jsonPrimitive?.contentOrNull)
            assertEquals("personal", submit.params["profile"]?.jsonPrimitive?.contentOrNull)
            assertTrue(
                "no webui chat start may be attempted: " +
                    requests.map { "${it.method} ${it.url.encodedPath}" },
                requests.none { it.url.encodedPath == "/api/chat/start" },
            )
            val state = viewModel.state.value
            assertNull("the 405 banner must never appear, was: ${state.error}", state.error)
            assertFalse(state.error.orEmpty().contains("405"))
            assertTrue(state.isStreaming)
            assertEquals("hello", state.messages.last { it.role == "user" }.displayText)
        } finally {
            server.close()
        }
    }

    @Test
    fun sendAfterSocketDropReattachesThenSubmitsCanonically() = runTest {
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        val server = MockWebServer()
        try {
            server.dispatcher = hermesDispatcher(requests)
            server.start()
            val transport = hermesTransport()
            val viewModel = ChatViewModel(
                sessionId = "session-1",
                repository = hermesRepository(server, transport, backgroundScope, isHermesHost = true),
                pendingStateStore = InMemoryPendingStateStore(),
            ).also { mainDispatcherRule.trackViewModel(it) }

            awaitUntil { transport.opened == 1 }
            transport.ready(canonical = true)
            awaitUntil { viewModel.state.value.hostAttached && viewModel.state.value.isHostSessionCanonical }

            transport.drop("socket failure")
            awaitUntil { !viewModel.state.value.hostAttached }

            viewModel.updateDraft("after the drop")
            viewModel.send()
            awaitUntil { transport.opened == 2 }
            transport.ready(canonical = true)
            awaitUntil { transport.sentOf(HermesMethod.PromptSubmit) != null }

            val submit = transport.sentOf(HermesMethod.PromptSubmit)!!
            assertEquals("after the drop", submit.params["text"]?.jsonPrimitive?.contentOrNull)
            assertTrue(
                "no webui chat start may be attempted: " +
                    requests.map { "${it.method} ${it.url.encodedPath}" },
                requests.none { it.url.encodedPath == "/api/chat/start" },
            )
            assertNull(viewModel.state.value.error)
        } finally {
            server.close()
        }
    }

    @Test
    fun unreachableHostShowsReconnectMessageInsteadOfRest405() = runTest {
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        val server = MockWebServer()
        try {
            server.dispatcher = hermesDispatcher(requests)
            server.start()
            val transport = FakeChatHostTransport()
            transport.answer = { method, id ->
                when (method) {
                    HermesMethod.SessionResume -> HermesServerFrame.Failure(
                        id = id,
                        error = buildJsonObject {
                            put("code", 4001)
                            put("message", "The host is restarting.")
                        },
                    )
                    else -> null
                }
            }
            val viewModel = ChatViewModel(
                sessionId = "session-1",
                repository = hermesRepository(server, transport, backgroundScope, isHermesHost = true),
                pendingStateStore = InMemoryPendingStateStore(),
            ).also { mainDispatcherRule.trackViewModel(it) }

            awaitUntil { transport.opened == 1 }
            transport.ready(canonical = true)
            awaitUntil { transport.sentOf(HermesMethod.SessionResume) != null }
            awaitUntil { !viewModel.state.value.hostAttached }

            viewModel.updateDraft("hello")
            viewModel.send()
            awaitUntil { transport.opened == 2 }
            transport.ready(canonical = true)
            awaitUntil { viewModel.state.value.error == "Reconnect to the server to send a message." }

            val state = viewModel.state.value
            assertFalse("the banner must not be the 405: ${state.error}", state.error.orEmpty().contains("405"))
            assertEquals("hello", state.draft)
            assertFalse(state.isStreaming)
            assertNull(transport.sentOf(HermesMethod.PromptSubmit))
            assertTrue(
                "no webui chat start may be attempted: " +
                    requests.map { "${it.method} ${it.url.encodedPath}" },
                requests.none { it.url.encodedPath == "/api/chat/start" },
            )
        } finally {
            server.close()
        }
    }

    @Test
    fun webuiStillSendsOverRestChatStart() = runTest {
        val startRequests = CopyOnWriteArrayList<RecordedRequest>()
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/api/chat/start" -> {
                        startRequests += request
                        json("""{"stream_id":"stream-1"}""")
                    }
                    "/api/chat/stream" -> MockResponse.Builder()
                        .code(200)
                        .setHeader("Content-Type", "text/event-stream")
                        .body("")
                        .build()
                    "/api/session" -> json(
                        """{"session":{"session_id":"session-abc","title":"Chat","messages":[]}}""",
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
            val repository = ChatRepository(
                client = HermesApiClient(server.url("/"), OkHttpClient(), isHermesHost = { false }),
                cacheDao = RecordingCacheDao(),
                cacheOwnership = ServerCacheOwnership(),
                sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
                hostSocketsEnabled = false,
                isHermesHost = false,
            )
            val viewModel = ChatViewModel(
                sessionId = "session-abc",
                repository = repository,
                pendingStateStore = InMemoryPendingStateStore(),
            ).also { mainDispatcherRule.trackViewModel(it) }

            viewModel.updateDraft("hello webui")
            viewModel.send()
            awaitUntil { startRequests.isNotEmpty() }

            val message = startRequests.single().body?.utf8().orEmpty()
            assertTrue(message.contains("hello webui"))
            assertNull(viewModel.state.value.error)
        } finally {
            server.close()
        }
    }

    private fun hermesDispatcher(requests: CopyOnWriteArrayList<RecordedRequest>) =
        object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return when (request.url.encodedPath) {
                    "/api/chat/start" -> MockResponse.Builder()
                        .code(405)
                        .setHeader("Content-Type", "application/json")
                        .body("""{"detail":"Method Not Allowed"}""")
                        .build()
                    "/api/sessions/session-1/messages" -> json(
                        """{"session_id":"session-1","profile":"personal","messages":[],"pagination":{"has_more":false}}""",
                    )
                    "/api/profiles/active" -> json("""{"active":"personal","current":"personal"}""")
                    "/api/profiles" -> json(
                        """{"profiles":[{"name":"personal","display_name":"Personal","is_active":true}],"active":"personal"}""",
                    )
                    else -> json("{}")
                }
            }
        }

    private fun hermesTransport(): FakeChatHostTransport {
        val transport = FakeChatHostTransport()
        transport.answer = { method, id ->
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
                HermesMethod.PromptSubmit -> HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject {
                        put("admission_id", "a1")
                        put("status", "started")
                    },
                )
                else -> null
            }
        }
        return transport
    }

    private fun hermesRepository(
        server: MockWebServer,
        transport: FakeChatHostTransport,
        scope: kotlinx.coroutines.CoroutineScope,
        isHermesHost: Boolean,
    ): ChatRepository = ChatRepository(
        client = HermesApiClient(server.url("/"), OkHttpClient(), isHermesHost = { isHermesHost }),
        cacheDao = RecordingCacheDao(),
        cacheOwnership = ServerCacheOwnership(),
        sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
        hostTransport = transport,
        hostSocketsEnabled = true,
        hostSessionScope = scope,
        isHermesHost = isHermesHost,
    )

    private fun scheduler() = mainDispatcherRule.dispatcher.scheduler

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
