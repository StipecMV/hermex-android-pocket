package com.uzairansar.hermex.ui.panels

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.data.repository.PanelsRepository
import com.uzairansar.hermex.data.settings.HermesHostRpc
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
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

/** Issue #531: a Hermes-host Panels refresh shows no red banners and real analytics. */
@OptIn(ExperimentalCoroutinesApi::class)
class HermesPanelsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private class CountingRpc(private val reply: JsonObject) : HermesHostRpc {
        var calls = 0
        override suspend fun call(method: String, params: JsonObject, timeoutMillis: Long): JsonObject {
            calls += 1
            return reply
        }
    }

    private fun json(body: String, code: Int = 200): MockResponse =
        MockResponse.Builder()
            .code(code)
            .addHeader("Content-Type", "application/json")
            .body(body)
            .build()

    private fun jobJson(id: String, latestStatus: String?): String =
        """
        {"id":"$id","profile":"research","name":"Digest $id","prompt":"Summarize","schedule":{"kind":"cron","expr":"0 9 * * *"},
         "schedule_display":"0 9 * * *","enabled":true,"state":"scheduled","deliver":"local","skills":[],
         "next_run_at":"2026-12-20T09:00:00+01:00","latest_execution":${latestStatus?.let { "{\"status\":\"$it\"}" } ?: "null"},
         "live_execution":null}
        """.trimIndent()

    @Test
    fun hermesRefreshLandsWithoutErrorsAndDerivesRunningFromJobState() = runTest {
        val server = MockWebServer()
        val paths = CopyOnWriteArrayList<String>()
        val profileHome = "/Users/a+b/.hermes/profiles/research"
        val notes = "Prefers short PRs"
        val dataUrl = "data:text/markdown;base64," + Base64.getEncoder().encodeToString(notes.toByteArray())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                paths += request.url.encodedPath
                return when (request.url.encodedPath) {
                    "/api/profiles/active" -> json("""{"active":"default","current":"research"}""")
                    "/api/profiles" -> json(
                        """{"profiles":[{"name":"research","path":"$profileHome","is_default":true}]}""",
                    )
                    "/api/cron/jobs" -> json("[${jobJson("a1", "running")},${jobJson("b2", "completed")}]")
                    "/api/cron/delivery-targets" -> json("""{"targets":[{"id":"local","name":"Local"}]}""")
                    "/api/skills" -> json("""[{"name":"arxiv","enabled":true},{"name":"retired","enabled":false}]""")
                    "/api/config" -> json("""{"memory":{"memory_enabled":true,"user_profile_enabled":true}}""")
                    "/api/profiles/research/soul" -> json("""{"content":"Be direct.","exists":true}""")
                    "/api/files/read" -> when (request.url.queryParameter("path")) {
                        "$profileHome/memories/MEMORY.md" -> json("""{"data_url":"$dataUrl"}""")
                        else -> json("""{"detail":"File not found"}""", code = 404)
                    }
                    "/api/analytics/usage" -> json(
                        """{"daily":[],"by_model":[],"by_task":[],"period_days":30,
                            "totals":{"total_input":300,"total_output":100,"total_cache_read":900,
                            "total_estimated_cost":1.25,"total_sessions":4},"skills":{},"tools":[]}""",
                    )
                    "/api/analytics/models" -> json(
                        """{"models":[{"model":"gpt-5","provider":"openai","input_tokens":300,
                            "output_tokens":100,"cache_read_tokens":900,"estimated_cost":1.25,"sessions":4}],
                            "totals":{},"period_days":30}""",
                    )
                    else -> json("""{"detail":"not found"}""", code = 404)
                }
            }
        }
        server.start()
        try {
            val rpc = CountingRpc(HermesJson.parseToJsonElement("""{"days":30,"sessions":4,"messages":37}""").jsonObject)
            val repository = PanelsRepository(
                HermesApiClient(server.url("/"), OkHttpClient(), isHermesHost = { true }),
                rpc,
            )
            val viewModel = PanelsViewModel(repository).also { mainDispatcherRule.trackViewModel(it) }

            val state = withContext(Dispatchers.Default) {
                withTimeout(8_000) { viewModel.state.first { !it.isLoading } }
            }

            assertTrue("Unexpected refresh errors: ${state.refreshErrors}", state.refreshErrors.isEmpty())
            assertEquals(listOf("a1", "b2"), state.crons.map { it.jobId })
            assertEquals(setOf("a1"), state.runningCrons.keys)
            assertEquals(listOf("arxiv", "retired"), state.skills.map { it.name })
            assertEquals(notes, (state.memory?.memory as kotlinx.serialization.json.JsonPrimitive).content)
            assertEquals(4, state.insights?.totalSessions)
            assertEquals(37, state.insights?.totalMessages)
            assertEquals(400, state.insights?.totalTokens)
            assertEquals(InsightsDataSource.Server, state.insightsDataSource)
            assertTrue(state.insightSessions.isEmpty())
            assertEquals(1, rpc.calls)
            assertFalse(paths.contains("/api/crons"))
            assertFalse(paths.contains("/api/crons/status"))
            assertFalse(paths.contains("/api/sessions"))
        } finally {
            server.close()
        }
    }

    @Test
    fun hermesInsightsFailureDoesNotFallBackToSessions() = runTest {
        val server = MockWebServer()
        val paths = CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                paths += request.url.encodedPath
                return when (request.url.encodedPath) {
                    "/api/analytics/usage" -> json("""{"detail":"Service unavailable"}""", code = 503)
                    else -> json("""{"detail":"not found"}""", code = 404)
                }
            }
        }
        server.start()
        try {
            val repository = PanelsRepository(
                HermesApiClient(server.url("/"), OkHttpClient(), isHermesHost = { true }),
            )
            val viewModel = PanelsViewModel(repository).also { mainDispatcherRule.trackViewModel(it) }

            val state = withContext(Dispatchers.Default) {
                withTimeout(8_000) { viewModel.state.first { !it.isLoading } }
            }

            assertTrue(state.refreshErrors.containsKey("Insights"))
            assertTrue(state.insightSessions.isEmpty())
            assertEquals(InsightsDataSource.Local, state.insightsDataSource)
            assertFalse(paths.contains("/api/sessions"))
            assertFalse(paths.contains("/api/insights"))
        } finally {
            server.close()
        }
    }
}
