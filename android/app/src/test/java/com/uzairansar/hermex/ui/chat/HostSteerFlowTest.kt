package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.SseStreamClient
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.data.preferences.StreamingSendBehavior
import com.uzairansar.hermex.data.repository.ChatRepository
import com.uzairansar.hermex.data.repository.RecordingCacheDao
import com.uzairansar.hermex.data.transport.FakeChatHostTransport
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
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

/**
 * Issue #639: mid-run Steer on a canonical Hermes host must call `session.steer` on the host
 * socket, never POST the WebUI-only `/api/chat/steer` (405). A queued receipt clears the draft;
 * a rejection/refusal/uncertain receipt queues the text once and never loses it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HostSteerFlowTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun steeringACanonicalHostSendsSessionSteerAndConsumesTheDraft() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(
                server,
                backgroundScope,
                steerReply = { id -> response(id, buildJsonObject { put("status", "queued") }) },
            )
            val viewModel = harness.viewModel
            assertEquals("personal", viewModel.state.value.hostSessionProfile)
            assertEquals(2, viewModel.state.value.hostSessionGeneration)

            viewModel.updateDraft("steer this")
            viewModel.submitStreamingDraft(StreamingSendBehavior.Steer)

            awaitUntil { harness.transport.sent.any { it.method == HermesMethod.SessionSteer } }
            val sent = harness.transport.sent.last { it.method == HermesMethod.SessionSteer }
            assertEquals("session-1", (sent.params["session_id"] as? JsonPrimitive)?.content)
            assertEquals("steer this", (sent.params["text"] as? JsonPrimitive)?.content)
            assertEquals("personal", (sent.params["profile"] as? JsonPrimitive)?.content)
            assertEquals(2, (sent.params["execution_generation"] as? JsonPrimitive)?.intOrNull)

            awaitUntil {
                viewModel.state.value.draft.isEmpty() &&
                    viewModel.state.value.notice == "Steering sent."
            }
            assertFalse(viewModel.state.value.isRunningSessionAction)
            assertTrue(
                "never the WebUI-only REST steer route: ${harness.requestedPaths}",
                harness.requestedPaths.none { it == "/api/chat/steer" },
            )
        } finally {
            server.close()
        }
    }

    @Test
    fun aRejectedSteerThatWasNotDeliveredQueuesTheTextOnce() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(
                server,
                backgroundScope,
                steerReply = { id ->
                    response(
                        id,
                        buildJsonObject {
                            put("status", "rejected")
                            put("delivered", false)
                        },
                    )
                },
            )
            val viewModel = harness.viewModel
            viewModel.updateDraft("steer this")
            viewModel.submitStreamingDraft(StreamingSendBehavior.Steer)
            awaitUntil { harness.transport.sent.any { it.method == HermesMethod.SessionSteer } }
            awaitUntil { queuedOccurrences(viewModel.state.value, "steer this") == 1 }
            awaitUntil { viewModel.state.value.notice?.contains("Queued for the next turn") == true }

            val state = viewModel.state.value
            assertEquals(1, queuedOccurrences(state, "steer this"))
            assertFalse(state.isRunningSessionAction)
            assertTrue(
                harness.requestedPaths.none { it == "/api/chat/steer" },
            )
        } finally {
            server.close()
        }
    }

    @Test
    fun aRefusedSteerQueuesTheTextOnceWithTheHostsReason() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(
                server,
                backgroundScope,
                steerReply = { id ->
                    HermesServerFrame.Failure(
                        id = id,
                        error = buildJsonObject {
                            put("code", 4002)
                            put("message", "the turn had already ended")
                        },
                    )
                },
            )
            val viewModel = harness.viewModel
            viewModel.updateDraft("steer this")
            viewModel.submitStreamingDraft(StreamingSendBehavior.Steer)
            awaitUntil { harness.transport.sent.any { it.method == HermesMethod.SessionSteer } }
            awaitUntil { queuedOccurrences(viewModel.state.value, "steer this") == 1 }

            val state = viewModel.state.value
            assertEquals(1, queuedOccurrences(state, "steer this"))
            assertEquals(
                SteerFallbackPolicy.notice("the turn had already ended"),
                state.notice,
            )
            assertFalse(state.isRunningSessionAction)
            assertTrue(harness.requestedPaths.none { it == "/api/chat/steer" })
        } finally {
            server.close()
        }
    }

    @Test
    fun aMissingGenerationFenceQueuesTheTextAndSendsNothing() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(server, backgroundScope, generation = null)
            val viewModel = harness.viewModel
            assertEquals(null, viewModel.state.value.hostSessionGeneration)

            viewModel.updateDraft("steer this")
            viewModel.submitStreamingDraft(StreamingSendBehavior.Steer)
            awaitUntil { queuedOccurrences(viewModel.state.value, "steer this") == 1 }

            val state = viewModel.state.value
            assertEquals(1, queuedOccurrences(state, "steer this"))
            assertEquals(SteerFallbackPolicy.notice(null), state.notice)
            assertFalse(state.isRunningSessionAction)
            assertTrue(
                "no session.steer without a generation fence: ${harness.transport.sent.map { it.method }}",
                harness.transport.sent.none { it.method == HermesMethod.SessionSteer },
            )
            assertTrue(harness.requestedPaths.none { it == "/api/chat/steer" })
        } finally {
            server.close()
        }
    }

    // ── harness ────────────────────────────────────────────────────────────────────────────────

    private class Harness(
        val viewModel: ChatViewModel,
        val transport: FakeChatHostTransport,
        val requestedPaths: List<String>,
    )

    private fun TestScope.harness(
        server: MockWebServer,
        scope: CoroutineScope,
        generation: Int? = 2,
        steerReply: (Long) -> HermesServerFrame? = { id ->
            response(id, buildJsonObject { put("status", "queued") })
        },
    ): Harness {
        val paths = CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                paths += request.url.encodedPath
                return when (request.url.encodedPath) {
                    "/api/profiles/active" ->
                        json("""{"active":"personal","current":"personal"}""")
                    "/api/profiles" -> json(
                        """{"profiles":[{"name":"personal","display_name":"Personal","is_active":true}],"active":"personal"}""",
                    )
                    "/api/sessions/session-1/messages" -> json(
                        """{"session_id":"session-1","profile":"personal","messages":[
                            {"id":"u1","message_id":"u1","role":"user","content":"run the check","timestamp":20.0}
                        ]}""",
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
                        put("running", true)
                        put("revision", 1)
                        generation?.let { put("execution_generation", it) }
                        put("turn_started_at", 20.0)
                        put(
                            "inflight",
                            buildJsonObject {
                                put("user", "run the check")
                                put("assistant", "Let me check.")
                                put("started_at", 20.0)
                            },
                        )
                        put("messages", JsonArray(emptyList()))
                        put("pending", JsonArray(emptyList()))
                    },
                )
                HermesMethod.SessionSteer -> steerReply(id)
                else -> null
            }
        }
        val repository = ChatRepository(
            client = HermesApiClient(server.url("/"), OkHttpClient(), isHermesHost = { true }),
            cacheDao = RecordingCacheDao(),
            cacheOwnership = ServerCacheOwnership(),
            sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
            hostTransport = transport,
            hostSocketsEnabled = true,
            hostSessionScope = scope,
            isHermesHost = true,
        )
        val viewModel = ChatViewModel("session-1", repository)
            .also { mainDispatcherRule.trackViewModel(it) }

        awaitUntil { transport.opened > 0 }
        transport.ready(canonical = true)
        awaitUntil { viewModel.state.value.hostAttached && viewModel.state.value.hostSessionId == "session-1" }
        awaitUntil { viewModel.state.value.isHostSessionCanonical && viewModel.state.value.isStreaming }
        return Harness(viewModel, transport, paths)
    }

    private fun response(id: Long, result: kotlinx.serialization.json.JsonObject): HermesServerFrame =
        HermesServerFrame.Response(id = id, result = result)

    private fun queuedOccurrences(state: ChatUiState, text: String): Int =
        state.messages.count { it.role == "user" && it.displayText.trim() == text } +
            state.queuedPrompts.count { it.text.trim() == text } +
            state.queuedDrafts.count { it.text.trim() == text }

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
}
