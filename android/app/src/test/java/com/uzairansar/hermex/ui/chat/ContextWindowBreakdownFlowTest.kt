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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicReference
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The context ring's breakdown read (#572, iOS #1933 `HermesChatTurnCoordinator.readContextBreakdown`
 * / `ChatViewModel.loadContextBreakdown`): a Hermes chat without usage reads
 * `session.context_breakdown`, seeds its estimate from `context_used`/`context_max`, and a bare or
 * failed reply still leaves the usage totals readable.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ContextWindowBreakdownFlowTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun openingTheContextPopoverReadsTheBreakdownOnceAndSeedsAChatWithoutUsage() = runTest {
        val harness = harness()
        try {
            harness.attach()
            assertNull(harness.viewModel.state.value.contextWindowSnapshot)
            val loaded = harness.viewModel.loadContextBreakdown()
            val breakdown = requireNotNull(loaded)

            val sent = requireNotNull(harness.transport.sentOf(HermesMethod.SessionContextBreakdown))
            assertEquals("runtime-1", sent.params["session_id"]?.jsonPrimitive?.content)
            assertEquals("default", sent.params["profile"]?.jsonPrimitive?.content)
            assertEquals(1, harness.transport.sent.count { it.method == HermesMethod.SessionContextBreakdown })

            assertEquals(breakdown.categories.sumOf { it.tokens }, breakdown.estimatedTotal)
            assertEquals(11424, breakdown.estimatedTotal)
            assertEquals(listOf("SOUL.md"), breakdown.files.map { it.label })
            assertEquals(11424, harness.viewModel.state.value.contextWindowSnapshot?.tokensUsed)
            assertEquals(256000, harness.viewModel.state.value.contextWindowSnapshot?.contextLength)
        } finally {
            harness.close()
        }
    }

    @Test
    fun aBareOrFailedBreakdownStillShowsTheTotals() = runTest {
        val harness = harness()
        try {
            harness.attach()
            harness.breakdownResult = null
            assertNull(harness.viewModel.loadContextBreakdown())
            assertNull(harness.viewModel.state.value.contextWindowSnapshot)

            harness.breakdownResult = buildJsonObject {
                put("context_used", 5_000)
                put("context_max", 100_000)
            }
            val loaded = harness.viewModel.loadContextBreakdown()
            val bare = requireNotNull(loaded)
            assertTrue(bare.categories.isEmpty())
            assertTrue(bare.files.isEmpty())
            assertEquals(5_000, harness.viewModel.state.value.contextWindowSnapshot?.tokensUsed)
            assertEquals(100_000, harness.viewModel.state.value.contextWindowSnapshot?.contextLength)
            assertEquals(0.05, harness.viewModel.state.value.contextWindowSnapshot?.percentage ?: -1.0, 0.0001)
        } finally {
            harness.close()
        }
    }

    @Test
    fun aLaterReadReplacesOnlyTheSeededEstimate() = runTest {
        val harness = harness()
        try {
            harness.attach()
            harness.breakdownResult = breakdownReply(contextUsed = 11424, contextMax = 256000)
            requireNotNull(harness.viewModel.loadContextBreakdown())
            assertEquals(11424, harness.viewModel.state.value.contextWindowSnapshot?.tokensUsed)

            harness.breakdownResult = breakdownReply(contextUsed = 5000, contextMax = 100000)
            requireNotNull(harness.viewModel.loadContextBreakdown())
            assertEquals(5000, harness.viewModel.state.value.contextWindowSnapshot?.tokensUsed)
            assertEquals(100000, harness.viewModel.state.value.contextWindowSnapshot?.contextLength)
        } finally {
            harness.close()
        }
    }

    private class Harness(
        val viewModel: ChatViewModel,
        val transport: FakeChatHostTransport,
        val scheduler: kotlinx.coroutines.test.TestCoroutineScheduler,
        private val server: MockWebServer,
        private val breakdownResultRef: AtomicReference<JsonObject?>,
    ) {
        var breakdownResult: JsonObject?
            get() = breakdownResultRef.get()
            set(value) { breakdownResultRef.set(value) }

        fun attach() {
            val deadline = System.currentTimeMillis() + 5_000
            while (transport.opened == 0 && System.currentTimeMillis() < deadline) Thread.sleep(5)
            check(transport.opened > 0) { "the chat never opened the host socket" }
            transport.ready(canonical = true)
            awaitUntil {
                val state = viewModel.state.value
                state.hostAttached && state.hostSessionId != null && state.hostSessionProfile != null
            }
        }

        fun awaitUntil(condition: () -> Boolean) {
            val deadline = System.currentTimeMillis() + 5_000
            while (!condition() && System.currentTimeMillis() < deadline) {
                scheduler.runCurrent()
                Thread.sleep(5)
            }
            scheduler.runCurrent()
            assertTrue("the awaited state did not arrive", condition())
        }

        fun close() {
            viewModel.viewModelScope.cancel()
            server.close()
        }
    }

    private fun harness(): Harness {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/session" -> json(
                    """{"session":{"session_id":"session-1","title":"Live","profile":"default","messages":[]}}""",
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

        val breakdownResult = AtomicReference<JsonObject?>(breakdownReply(contextUsed = 11424, contextMax = 256000))
        val transport = FakeChatHostTransport().apply {
            answer = { method, id ->
                when (method) {
                    HermesMethod.SessionResume -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put("session_id", "runtime-1")
                            put("subscription_id", "sub-1")
                        },
                    )
                    HermesMethod.SessionContextBreakdown -> breakdownResult.get()?.let { result ->
                        HermesServerFrame.Response(id = id, result = result)
                    } ?: HermesServerFrame.Failure(
                        id = id,
                        error = buildJsonObject {
                            put("code", 5000)
                            put("message", "context breakdown unavailable")
                        },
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
            hostSocketsEnabled = true,
        )
        val viewModel = ChatViewModel("session-1", repository)
            .also { mainDispatcherRule.trackViewModel(it) }
        return Harness(viewModel, transport, mainDispatcherRule.dispatcher.scheduler, server, breakdownResult)
    }

    private fun json(body: String): MockResponse = MockResponse.Builder()
        .code(200)
        .setHeader("Content-Type", "application/json")
        .body(body)
        .build()
}

private fun breakdownReply(contextUsed: Int, contextMax: Int): JsonObject =
    buildJsonObject {
        put("categories", Json.parseToJsonElement(
            """[{"id":"system_prompt","label":"System prompt","tokens":2596,"color":"fixture"},
                {"id":"tool_definitions","label":"Tool definitions","tokens":7172},
                {"id":"subagent_definitions","label":"Subagent definitions","tokens":1131},
                {"id":"conversation","label":"Conversation","tokens":525}]""",
        ))
        put("context_estimated", true)
        put("context_files", Json.parseToJsonElement(
            """[{"chars":663,"est_tokens":167,"label":"SOUL.md","loaded":true,"path":"/fixture/path"}]""",
        ))
        put("context_max", contextMax)
        put("context_used", contextUsed)
        put("estimated_total", 11424)
    }
