package com.uzairansar.hermex.ui.chat

import androidx.lifecycle.viewModelScope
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
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The host frames wired into `ChatViewModel` (#1909/#1919): `queue_held` on the attach snapshot
 * and `session.info` drives the paused row and Resume, and the prompt cache deadline follows
 * `session.info`, `session.usage` and complete-usage clears.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class QueueHoldAndPromptCacheFlowTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun aHeldQueueShowsResumeAndThePromptCacheDeadlineFollowsUsageFrames() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/session" -> json(
                    """{"session":{"session_id":"session-1","title":"Live","messages":[]}}""",
                )
                "/api/profiles" -> json("""{"profiles":[{"name":"default"}],"active":"default"}""")
                "/api/models" -> json("""{"models":[]}""")
                "/api/workspaces" -> json("""{"workspaces":[]}""")
                "/api/reasoning" -> json("""{"supported_efforts":[]}""")
                "/api/commands" -> json("""{"commands":[]}""")
                "/api/skills" -> json("""{"skills":[]}""")
                "/api/session/yolo" -> json("""{"yolo_enabled":false}""")
                else -> json("{}")
            }
        }
        server.start()
        val warmUntil = 1_790_000_300L
        val transport = FakeChatHostTransport().apply {
            answer = { method, id ->
                when (method) {
                    HermesMethod.SessionResume -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put("session_id", "session-1")
                            put("subscription_id", "sub-1")
                            put(
                                "pending",
                                JsonArray(
                                    listOf(
                                        buildJsonObject {
                                            put("status", "queued")
                                            put("admission_id", "a2")
                                            put("text", "Then the tests")
                                        },
                                    ),
                                ),
                            )
                            put("queue_held", false)
                            put(
                                "info",
                                buildJsonObject {
                                    put("profile_name", "default")
                                    put(
                                        "usage",
                                        buildJsonObject {
                                            put("calls", 3)
                                            put("cache_warm_until", warmUntil)
                                        },
                                    )
                                },
                            )
                        },
                    )

                    HermesMethod.PromptResumeQueue -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject { put("session_id", "session-1") },
                    )

                    else -> null
                }
            }
        }
        val repository = ChatRepository(
            client = HermesApiClient(server.url("/"), OkHttpClient()),
            cacheDao = RecordingCacheDao(),
            cacheOwnership = ServerCacheOwnership(),
            sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
            hostTransport = transport,
        )
        val viewModel = ChatViewModel("session-1", repository)
            .also { mainDispatcherRule.trackViewModel(it) }
        try {
            awaitUntil { transport.opened > 0 }
            transport.ready(canonical = true)
            awaitUntil { viewModel.state.value.isHostSessionCanonical }
            awaitUntil { viewModel.state.value.promptCacheWarmUntilMillis == warmUntil * 1000L }

            val attached = viewModel.state.value
            assertEquals(listOf("Then the tests"), attached.queuedPrompts.map { it.text })
            assertFalse(attached.stopDiscardsQueuedPrompts)
            assertFalse(attached.stopNeedsConfirmation)
            assertNull(attached.queuePause)

            transport.event(
                "session.info",
                buildJsonObject {
                    put("running", false)
                    put("queue_held", true)
                    put(
                        "pending",
                        JsonArray(
                            listOf(
                                buildJsonObject {
                                    put("status", "queued")
                                    put("admission_id", "a2")
                                    put("text", "Then the tests")
                                },
                            ),
                        ),
                    )
                },
            )
            awaitUntil { viewModel.state.value.queuePause != null }
            assertEquals(QueuePause(isResuming = false), viewModel.state.value.queuePause)

            // Stop on a host that holds the queue: session.interrupt carries hold_queue and the
            // queued admission is never withdrawn with prompt.cancel (#1909).
            transport.deliver(
                HermesServerFrame.Event(
                    type = "message.start",
                    payload = buildJsonObject { put("session_id", "session-1") },
                    raw = buildJsonObject { put("admission_id", "a1") },
                ),
            )
            awaitUntil { viewModel.state.value.isStreaming }
            viewModel.cancel()
            awaitUntil { transport.sentOf(HermesMethod.SessionInterrupt) != null }
            val interrupt = requireNotNull(transport.sentOf(HermesMethod.SessionInterrupt))
            assertEquals("true", interrupt.params["hold_queue"]?.jsonPrimitive?.content)
            assertEquals("default", interrupt.params["profile"]?.jsonPrimitive?.content)
            assertNull(transport.sentOf(HermesMethod.PromptCancel))
            awaitUntil { !viewModel.state.value.isStreaming }
            assertEquals(listOf("Then the tests"), viewModel.state.value.queuedPrompts.map { it.text })

            viewModel.resumeQueue()
            awaitUntil { transport.sentOf(HermesMethod.PromptResumeQueue) != null }
            val resume = requireNotNull(transport.sentOf(HermesMethod.PromptResumeQueue))
            assertEquals("default", resume.params["profile"]?.jsonPrimitive?.content)
            assertEquals("session-1", resume.params["session_id"]?.jsonPrimitive?.content)
            awaitUntil { !viewModel.state.value.isResumingQueue }

            transport.event(
                "session.info",
                buildJsonObject {
                    put("running", false)
                    put("queue_held", false)
                    put("pending", JsonArray(emptyList()))
                },
            )
            awaitUntil { viewModel.state.value.queuePause == null }

            transport.event("session.usage", buildJsonObject { put("compression_count", 1) })
            assertEquals(warmUntil * 1000L, viewModel.state.value.promptCacheWarmUntilMillis)

            transport.event("session.usage", buildJsonObject { put("prompt_cache_warm_until", 0) })
            awaitUntil { viewModel.state.value.promptCacheWarmUntilMillis == 0L }

            transport.event(
                "session.usage",
                buildJsonObject { put("usage", buildJsonObject { put("calls", 4) }) },
            )
            awaitUntil { viewModel.state.value.promptCacheWarmUntilMillis == null }
            assertNotNull(viewModel.state.value)
        } finally {
            viewModel.viewModelScope.cancel()
            server.close()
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
}
