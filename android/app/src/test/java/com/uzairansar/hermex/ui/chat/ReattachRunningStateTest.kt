package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.model.ChatMessage
import com.uzairansar.hermex.core.model.ToolCall
import com.uzairansar.hermex.core.model.ToolCallFunction
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.SseStreamClient
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.data.repository.ChatRepository
import com.uzairansar.hermex.data.repository.RecordingCacheDao
import com.uzairansar.hermex.data.transport.FakeChatHostTransport
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Issue #630: re-entering a chat whose turn the host is still running must rebuild the running
 * state from `session.resume` (stop state, running tool card, working row) and keep it across the
 * REST transcript refresh that follows; a prompt the host queues is drawn once (one bubble +
 * Queued chip), never twice.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReattachRunningStateTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun aRunningReattachRebuildsRunningToolsFromTheLocalTranscriptWhenMessagesAreOmitted() {
        val state = ChatUiState(
            messages = listOf(
                ChatMessage(id = "u1", messageId = "u1", role = "user", content = "run the check", timestamp = 20.0),
                ChatMessage(
                    id = "a1",
                    messageId = "a1",
                    role = "assistant",
                    content = "",
                    timestamp = 21.0,
                    toolCalls = listOf(
                        ToolCall(
                            id = "call-9",
                            type = "function",
                            function = ToolCallFunction(name = "terminal", arguments = "{\"command\":\"cd /work\"}"),
                        ),
                    ),
                ),
            ),
        )
        val snapshot = buildJsonObject {
            put("running", true)
            put("turn_started_at", 20.0)
            put("inflight", buildJsonObject {
                put("user", "run the check")
                put("assistant", "Let me check.")
                put("started_at", 20.0)
            })
        }

        val next = state.withInflightTurn(snapshot)

        assertTrue(next.isStreaming)
        assertTrue(next.hostTurnRunning)
        assertEquals(listOf("call-9"), next.runningTools.map { it.id })
        assertEquals("terminal", next.liveToolActivity)
        assertTrue(next.liveActivitySegments.isNotEmpty())
        assertEquals(20_000L, next.activeRunStartedAtMillis)
        assertEquals(1, next.messages.count { it.role == "user" && it.displayText == "run the check" })
        assertEquals("Let me check.", next.messages.last().content)
    }

    @Test
    fun anOmitMessagesSnapshotRestoresTheRunningTurnAndSeedsTheClockFromTheTranscript() {
        val state = ChatUiState(
            messages = listOf(
                ChatMessage(id = "u1", messageId = "u1", role = "user", content = "run the check", timestamp = 20.0),
                ChatMessage(
                    id = "a1",
                    messageId = "a1",
                    role = "assistant",
                    content = "",
                    timestamp = 21.0,
                    toolCalls = listOf(
                        ToolCall(
                            id = "call-9",
                            type = "function",
                            function = ToolCallFunction(name = "terminal", arguments = "{\"command\":\"cd /work\"}"),
                        ),
                    ),
                ),
            ),
        )
        val snapshot = buildJsonObject {
            put("running", true)
            put("messages", JsonArray(emptyList()))
            put("messages_omitted", true)
        }

        val next = state.withInflightTurn(snapshot)

        assertTrue("the omitted-message snapshot still starts the run", next.isStreaming)
        assertTrue(next.hostTurnRunning)
        assertEquals(listOf("call-9"), next.runningTools.map { it.id })
        assertEquals("terminal", next.liveToolActivity)
        assertTrue(next.liveActivitySegments.isNotEmpty())
        assertEquals(20_000L, next.activeRunStartedAtMillis)

        // A bare `running: true` with no rows and no omit flag still leaves the chat alone.
        val bare = ChatUiState(messages = state.messages)
            .withInflightTurn(buildJsonObject { put("running", true) })
        assertFalse(bare.isStreaming)
        assertFalse(bare.hostTurnRunning)
    }

    @Test
    fun reattachingWithOmittedMessagesRestoresTheStopStateAndClockFromTheTranscript() = runTest {
        val messagesLoaded = CountDownLatch(1)
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/api/sessions/session-1/messages" -> {
                        messagesLoaded.countDown()
                        json(transcript())
                    }
                    "/api/profiles/active", "/api/profiles" -> {
                        // The chat must hold its transcript before it attaches, so resume carries
                        // `omit_messages: true` (the real ordering on a device).
                        messagesLoaded.await(5, TimeUnit.SECONDS)
                        Thread.sleep(150)
                        baseRoutes(request)
                    }
                    else -> baseRoutes(request)
                }
            }
            server.start()
            val transport = runningTransport(
                running = true,
                messages = JsonArray(emptyList()),
                messagesOmitted = true,
            )
            val viewModel = ChatViewModel(
                sessionId = "session-1",
                repository = hermesRepository(server, transport, backgroundScope),
                pendingStateStore = InMemoryPendingStateStore(),
            ).also { mainDispatcherRule.trackViewModel(it) }

            viewModel.load()
            awaitUntil { viewModel.state.value.messages.any { it.role == "user" } }
            viewModel.loadComposerConfig()
            awaitUntil { transport.opened == 1 }
            transport.ready(canonical = true)
            awaitUntil { viewModel.state.value.isStreaming }

            val resume = transport.sent.first { it.method == HermesMethod.SessionResume }
            assertEquals(
                "a chat holding a transcript asks the host to omit messages",
                true,
                (resume.params["omit_messages"] as? JsonPrimitive)?.booleanOrNull,
            )

            val attached = viewModel.state.value
            assertTrue(attached.isHostSessionCanonical)
            assertTrue("the reattach must show the stop state", attached.isStreaming)
            assertTrue(attached.hostTurnRunning)
            assertEquals(listOf("call-9"), attached.runningTools.map { it.id })
            assertEquals("terminal", attached.liveToolActivity)
            assertTrue("the live tool row must show", attached.liveActivitySegments.isNotEmpty())
            assertEquals(20_000L, attached.activeRunStartedAtMillis)
            assertEquals(
                1,
                attached.messages.count { it.role == "user" && it.displayText == "run the check" },
            )

            // The REST refresh that follows the attach keeps the stop state, the running tool
            // and the transcript-seeded clock.
            viewModel.load()
            awaitUntil { !viewModel.state.value.isLoading }
            val refreshed = viewModel.state.value
            assertTrue("the REST refresh must not clear the stop state", refreshed.isStreaming)
            assertTrue(refreshed.hostTurnRunning)
            assertEquals(listOf("call-9"), refreshed.runningTools.map { it.id })
            assertTrue(refreshed.liveActivitySegments.isNotEmpty())
            assertEquals(20_000L, refreshed.activeRunStartedAtMillis)
            assertEquals(
                1,
                refreshed.messages.count { it.role == "user" && it.displayText == "run the check" },
            )

            // A following delta must not restart the turn or reset the clock.
            transport.event("message.delta", buildJsonObject { put("text", " more") }, seq = 2)
            settle()
            val afterDelta = viewModel.state.value
            assertTrue(afterDelta.isStreaming)
            assertEquals(listOf("call-9"), afterDelta.runningTools.map { it.id })
            assertEquals(20_000L, afterDelta.activeRunStartedAtMillis)
        } finally {
            server.close()
        }
    }

    @Test
    fun aRunningSnapshotWithNoInflightStillRestoresTheStopState() {
        val snapshot = buildJsonObject {
            put("running", true)
            put("turn_started_at", 30.0)
            put("messages", JsonArray(listOf(
                buildJsonObject {
                    put("id", "u1")
                    put("role", "user")
                    put("content", "do the thing")
                    put("timestamp", 30.0)
                },
                buildJsonObject {
                    put("id", "a1")
                    put("role", "assistant")
                    put("timestamp", 31.0)
                    put("tool_calls", JsonArray(listOf(
                        buildJsonObject {
                            put("id", "call-2")
                            put("function", buildJsonObject { put("name", "terminal") })
                        },
                    )))
                },
            )))
        }

        val next = ChatUiState().withInflightTurn(snapshot)

        assertTrue(next.isStreaming)
        assertTrue(next.hostTurnRunning)
        assertEquals(listOf("call-2"), next.runningTools.map { it.id })
        assertEquals(30_000L, next.activeRunStartedAtMillis)
    }

    @Test
    fun theSnapshotInfoRunningFlagIsHonoured() {
        val snapshot = buildJsonObject {
            put("info", buildJsonObject { put("running", true) })
            put("turn_started_at", 40.0)
        }

        val next = ChatUiState().withInflightTurn(snapshot)

        assertTrue(next.isStreaming)
        assertTrue(next.hostTurnRunning)
        assertEquals(40_000L, next.activeRunStartedAtMillis)
    }

    @Test
    fun reattachingToARunningTurnRestoresStopAndRunningToolsAndSurvivesTheTranscriptRefresh() = runTest {
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/api/sessions/session-1/messages" -> json(transcript())
                    else -> baseRoutes(request)
                }
            }
            server.start()
            val transport = runningTransport(
                running = true,
                inflight = buildJsonObject {
                    put("user", "run the check")
                    put("assistant", "Let me check.")
                    put("started_at", 20.0)
                },
                pending = """[{"admission_id":"a2","status":"queued","text":"queued follow-up"}]""",
            )
            val viewModel = ChatViewModel(
                sessionId = "session-1",
                repository = hermesRepository(server, transport, backgroundScope),
                pendingStateStore = InMemoryPendingStateStore(),
            ).also { mainDispatcherRule.trackViewModel(it) }

            viewModel.load()
            awaitUntil { viewModel.state.value.messages.any { it.role == "user" } }
            viewModel.loadComposerConfig()
            awaitUntil { transport.opened == 1 }
            transport.ready(canonical = true)
            awaitUntil { viewModel.state.value.isStreaming }

            val attached = viewModel.state.value
            assertTrue(attached.isHostSessionCanonical)
            assertTrue("the reattached running turn must show the stop state", attached.isStreaming)
            assertTrue(attached.hostTurnRunning)
            assertEquals(listOf("call-9"), attached.runningTools.map { it.id })
            assertEquals("terminal", attached.liveToolActivity)
            assertTrue("the live tool row must show", attached.liveActivitySegments.isNotEmpty())
            assertEquals(20_000L, attached.activeRunStartedAtMillis)
            assertEquals(
                "the inflight reply must be the streaming row",
                "Let me check.",
                attached.messages.last { it.id == "streaming" }.displayText,
            )
            assertEquals(
                "the queued prompt is drawn once: ${attached.messages.map { it.displayText } + attached.queuedPrompts.map { it.text }}",
                1,
                queuedOccurrences(attached, "queued follow-up"),
            )

            // The REST refresh that lands after the attach (a plain transcript read has no stream
            // of its own): the running turn, its tool card and the stop state must survive it.
            viewModel.load()
            awaitUntil { !viewModel.state.value.isLoading }
            val refreshed = viewModel.state.value
            assertTrue("the REST refresh must not clear the stop state", refreshed.isStreaming)
            assertTrue(refreshed.hostTurnRunning)
            assertEquals(listOf("call-9"), refreshed.runningTools.map { it.id })
            assertTrue("the live tool row must survive the refresh", refreshed.liveActivitySegments.isNotEmpty())
            assertEquals("terminal", refreshed.liveToolActivity)
            assertEquals(20_000L, refreshed.activeRunStartedAtMillis)
            assertEquals(1, refreshed.messages.count { it.role == "user" && it.displayText == "run the check" })
            assertEquals(
                "Let me check.",
                refreshed.messages.last { it.id == "streaming" }.displayText,
            )
            assertEquals(1, queuedOccurrences(refreshed, "queued follow-up"))

            // A delta of the adopted turn must not restart the turn (and wipe its running cards).
            transport.event("message.delta", buildJsonObject { put("text", " more") }, seq = 2)
            assertEquals(listOf("call-9"), viewModel.state.value.runningTools.map { it.id })
            assertTrue(viewModel.state.value.isStreaming)

            // The host's message.complete settles the reattached turn.
            transport.event("message.complete", buildJsonObject { put("status", "completed") }, seq = 3)
            awaitUntil { !viewModel.state.value.isStreaming }
            val settled = viewModel.state.value
            assertFalse(settled.hostTurnRunning)
            assertTrue(settled.runningTools.isEmpty())
        } finally {
            server.close()
        }
    }

    @Test
    fun aTranscriptRefreshThatLandsAfterTheAttachDoesNotClobberTheRunningTurn() = runTest {
        val releaseMessages = CountDownLatch(1)
        val blocked = AtomicBoolean(false)
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/api/sessions/session-1/messages" -> {
                        if (blocked.compareAndSet(false, true)) releaseMessages.await(10, TimeUnit.SECONDS)
                        json(transcript())
                    }
                    else -> baseRoutes(request)
                }
            }
            server.start()
            val transport = runningTransport(
                running = true,
                inflight = buildJsonObject {
                    put("user", "run the check")
                    put("assistant", "Let me check.")
                    put("started_at", 20.0)
                },
            )
            val viewModel = ChatViewModel(
                sessionId = "session-1",
                repository = hermesRepository(server, transport, backgroundScope),
                pendingStateStore = InMemoryPendingStateStore(),
            ).also { mainDispatcherRule.trackViewModel(it) }

            awaitUntil { transport.opened == 1 }
            transport.ready(canonical = true)
            awaitUntil { viewModel.state.value.isStreaming }

            releaseMessages.countDown()
            awaitUntil { !viewModel.state.value.isLoading && viewModel.state.value.messages.any { it.role == "user" } }

            val state = viewModel.state.value
            assertTrue("the late REST refresh must not clear the stop state", state.isStreaming)
            assertTrue(state.hostTurnRunning)
            assertEquals(listOf("call-9"), state.runningTools.map { it.id })
            assertTrue(state.liveActivitySegments.isNotEmpty())
            assertEquals(20_000L, state.activeRunStartedAtMillis)
            assertEquals(1, state.messages.count { it.role == "user" && it.displayText == "run the check" })
            assertEquals("Let me check.", state.messages.last { it.id == "streaming" }.displayText)
        } finally {
            releaseMessages.countDown()
            server.close()
        }
    }

    @Test
    fun aQueuedPromptIsDrawnOnceWhileRunningAndAfterReopen() = runTest {
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/api/sessions/session-1/messages" -> json(transcript())
                    else -> baseRoutes(request)
                }
            }
            server.start()
            // The host holds the queue after a Stop: an idle-looking chat whose send is queued.
            val transport = runningTransport(running = false, queueHeld = true)
            transport.answer = wrappedAnswer(transport.answer) { method, id ->
                if (method != HermesMethod.PromptSubmit) return@wrappedAnswer null
                HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject {
                        put("admission_id", "a1")
                        put("status", "queued")
                    },
                )
            }
            val viewModel = ChatViewModel(
                sessionId = "session-1",
                repository = hermesRepository(server, transport, backgroundScope),
                pendingStateStore = InMemoryPendingStateStore(),
            ).also { mainDispatcherRule.trackViewModel(it) }

            viewModel.load()
            awaitUntil { viewModel.state.value.messages.any { it.role == "user" } }
            viewModel.loadComposerConfig()
            awaitUntil { transport.opened == 1 }
            transport.ready(canonical = true)
            awaitUntil { viewModel.state.value.queueHeld }

            viewModel.updateDraft("next please")
            viewModel.send()
            awaitUntil { viewModel.state.value.queuedPrompts.any { it.admissionId == "a1" } }

            val whileRunning = viewModel.state.value
            assertEquals(
                "the queued prompt must be drawn exactly once: " +
                    whileRunning.messages.map { it.displayText } + whileRunning.queuedPrompts.map { it.text },
                1,
                queuedOccurrences(whileRunning, "next please"),
            )
            assertTrue(
                "the optimistic bubble must be rolled back into the Queued row",
                whileRunning.messages.none { it.role == "user" && it.displayText.contains("next please") },
            )

            // Reopen: a fresh chat attaches to the running host turn with the same queued admission.
            val reopenedTransport = runningTransport(
                running = true,
                inflight = buildJsonObject {
                    put("user", "run the check")
                    put("assistant", "Let me check.")
                    put("started_at", 20.0)
                },
                pending = """[{"admission_id":"a1","status":"queued","text":"next please"}]""",
            )
            val reopened = ChatViewModel(
                sessionId = "session-1",
                repository = hermesRepository(server, reopenedTransport, backgroundScope),
                pendingStateStore = InMemoryPendingStateStore(),
            ).also { mainDispatcherRule.trackViewModel(it) }

            reopened.load()
            awaitUntil { reopened.state.value.messages.any { it.role == "user" } }
            reopened.loadComposerConfig()
            awaitUntil { reopenedTransport.opened == 1 }
            reopenedTransport.ready(canonical = true)
            awaitUntil {
                reopened.state.value.isStreaming && reopened.state.value.queuedPrompts.any { it.admissionId == "a1" }
            }

            val afterReopen = reopened.state.value
            assertEquals(
                "the queued prompt must still be drawn once after reopen: " +
                    afterReopen.messages.map { it.displayText } + afterReopen.queuedPrompts.map { it.text },
                1,
                queuedOccurrences(afterReopen, "next please"),
            )
            assertEquals(1, afterReopen.messages.count { it.role == "user" && it.displayText == "run the check" })
        } finally {
            server.close()
        }
    }

    @Test
    fun aQueuedPromptAlreadySavedAsTheLatestUserRowIsNotDrawnTwice() = runTest {
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/api/sessions/session-1/messages" -> json(
                        """{"session_id":"session-1","profile":"personal","messages":[
                            {"id":"u1","message_id":"u1","role":"user","content":"next please","timestamp":20.0}
                        ],"pagination":{"has_more":false}}""",
                    )
                    else -> baseRoutes(request)
                }
            }
            server.start()
            val transport = runningTransport(
                running = true,
                inflight = buildJsonObject {
                    put("user", "next please")
                    put("started_at", 20.0)
                },
                pending = """[{"admission_id":"a1","status":"queued","text":"next please"}]""",
            )
            val viewModel = ChatViewModel(
                sessionId = "session-1",
                repository = hermesRepository(server, transport, backgroundScope),
                pendingStateStore = InMemoryPendingStateStore(),
            ).also { mainDispatcherRule.trackViewModel(it) }

            viewModel.load()
            awaitUntil { viewModel.state.value.messages.any { it.role == "user" } }
            viewModel.loadComposerConfig()
            awaitUntil { transport.opened == 1 }
            transport.ready(canonical = true)
            awaitUntil { viewModel.state.value.isStreaming }

            val state = viewModel.state.value
            assertEquals(
                "a queued prompt the transcript already ends on is drawn once: " +
                    state.messages.map { it.displayText } + state.queuedPrompts.map { it.text },
                1,
                queuedOccurrences(state, "next please"),
            )
        } finally {
            server.close()
        }
    }

    private fun queuedOccurrences(state: ChatUiState, text: String): Int =
        state.messages.count { it.role == "user" && it.displayText.trim() == text } +
            state.queuedPrompts.count { it.text.trim() == text } +
            state.queuedDrafts.count { it.text.trim() == text }

    private fun transcript(): String = """{
        "session_id":"session-1",
        "profile":"personal",
        "messages":[
          {"id":"u1","message_id":"u1","role":"user","content":"run the check","timestamp":20.0},
          {"id":"a1","message_id":"a1","role":"assistant","content":"","timestamp":21.0,
           "tool_calls":[{"id":"call-9","type":"function",
             "function":{"name":"terminal","arguments":"{\"command\":\"cd /home/hp-z6-workstation/work\"}"}}]}
        ],
        "pagination":{"limit":100,"offset":0,"order":"latest","returned":2,"has_more":false}
    }""".trimIndent()

    private fun baseRoutes(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
        "/api/profiles/active" -> json("""{"active":"personal","current":"personal"}""")
        "/api/profiles" -> json(
            """{"profiles":[{"name":"personal","display_name":"Personal","is_active":true}],"active":"personal"}""",
        )
        else -> json("{}")
    }

    private fun runningTransport(
        running: Boolean,
        inflight: JsonObject? = null,
        pending: String? = null,
        queueHeld: Boolean? = null,
        messages: JsonArray? = null,
        messagesOmitted: Boolean? = null,
    ): FakeChatHostTransport = FakeChatHostTransport().apply {
        answer = { method, id ->
            when (method) {
                HermesMethod.SessionResume -> HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject {
                        put("session_id", "session-1")
                        put("subscription_id", "sub-1")
                        put("running", running)
                        put("revision", 1)
                        put("execution_generation", 1)
                        inflight?.let { put("inflight", it) }
                        inflight?.get("started_at")?.let { put("turn_started_at", it) }
                        pending?.let { put("pending", kotlinx.serialization.json.Json.parseToJsonElement(it)) }
                        queueHeld?.let { put("queue_held", it) }
                        messages?.let { put("messages", it) }
                        messagesOmitted?.let { put("messages_omitted", it) }
                    },
                )
                else -> null
            }
        }
    }

    private fun wrappedAnswer(
        base: (String, Long) -> HermesServerFrame?,
        extra: (String, Long) -> HermesServerFrame?,
    ): (String, Long) -> HermesServerFrame? = { method, id -> extra(method, id) ?: base(method, id) }

    private fun hermesRepository(
        server: MockWebServer,
        transport: FakeChatHostTransport,
        scope: CoroutineScope,
    ): ChatRepository = ChatRepository(
        client = HermesApiClient(server.url("/"), OkHttpClient(), isHermesHost = { true }),
        cacheDao = RecordingCacheDao(),
        cacheOwnership = ServerCacheOwnership(),
        sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
        hostTransport = transport,
        hostSocketsEnabled = true,
        hostSessionScope = scope,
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

    /** Lets the host coroutines and paced streaming work settle. */
    private fun settle(millis: Long = 300) {
        val scheduler = mainDispatcherRule.dispatcher.scheduler
        val deadline = System.currentTimeMillis() + millis
        while (System.currentTimeMillis() < deadline) {
            scheduler.runCurrent()
            Thread.sleep(5)
        }
        scheduler.runCurrent()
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
