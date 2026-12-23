package com.uzairansar.hermex.ui.chat

import androidx.lifecycle.viewModelScope
import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.SseStreamClient
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.data.repository.ChatRepository
import com.uzairansar.hermex.data.repository.RecordingCacheDao
import com.uzairansar.hermex.transport.HermesEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * iOS `ChatViewModel.CompletedReply` capture (#1936): a live host `message.complete` captures
 * the normalized reply text and its run before a queued next turn starts; failed or stopped
 * completions capture nothing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatCompletedReplyCaptureTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun aLiveHostCompletionCapturesTheNormalizedReplyAndItsRun() = runTest {
        val harness = harness()
        try {
            harness.viewModel.applyHostEvent(HermesEvent.MessageStart("a1", buildJsonObject {}))
            val runId = harness.viewModel.state.value.activeRunId
            assertNotNull("message.start opens a watched run", runId)

            harness.viewModel.applyHostEvent(complete("a1", status = "completed", text = "`Done` now."))

            val reply = harness.viewModel.state.value.completedReply
            assertEquals("Done now.", reply?.text)
            assertEquals(runId, reply?.runId)
            assertNull("the settled turn is no longer active", harness.viewModel.state.value.activeRunId)
        } finally {
            harness.close()
        }
    }

    @Test
    fun eachQueuedTurnCapturesItsOwnReplyAndAFailedTurnCapturesNone() = runTest {
        val harness = harness()
        try {
            harness.viewModel.applyHostEvent(HermesEvent.MessageStart("a1", buildJsonObject {}))
            harness.viewModel.applyHostEvent(complete("a1", status = "completed", text = "First."))
            val first = requireNotNull(harness.viewModel.state.value.completedReply)

            harness.viewModel.applyHostEvent(HermesEvent.MessageStart("a2", buildJsonObject {}))
            harness.viewModel.applyHostEvent(complete("a2", status = "completed", text = "Second."))
            val second = requireNotNull(harness.viewModel.state.value.completedReply)
            assertNotEquals(first.runId, second.runId)
            assertEquals("Second.", second.text)

            harness.viewModel.applyHostEvent(HermesEvent.MessageStart("a3", buildJsonObject {}))
            harness.viewModel.applyHostEvent(complete("a3", status = "error", text = "partial"))
            assertNull(harness.viewModel.state.value.completedReply)

            harness.viewModel.applyHostEvent(HermesEvent.MessageStart("a4", buildJsonObject {}))
            harness.viewModel.applyHostEvent(complete("a4", status = "interrupted", text = "partial"))
            assertNull(harness.viewModel.state.value.completedReply)
        } finally {
            harness.close()
        }
    }

    private fun complete(admissionId: String, status: String, text: String): HermesEvent.MessageComplete =
        HermesEvent.MessageComplete(
            admissionId = admissionId,
            hasGeneration = true,
            payload = buildJsonObject {
                put("status", status)
                put("text", text)
            },
        )

    private class Harness(
        val viewModel: ChatViewModel,
        private val server: MockWebServer,
    ) {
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
                    """{"session":{"session_id":"session-1","title":"Live","profile":"personal","messages":[]}}""",
                )
                "/api/profiles" -> json("""{"profiles":[{"name":"personal"}],"active":"personal"}""")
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
        val repository = ChatRepository(
            client = HermesApiClient(server.url("/"), OkHttpClient()),
            cacheDao = RecordingCacheDao(),
            cacheOwnership = ServerCacheOwnership(),
            sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
            hostTransport = null,
            hostSocketsEnabled = true,
        )
        val viewModel = ChatViewModel("session-1", repository)
            .also { mainDispatcherRule.trackViewModel(it) }
        viewModel.load()
        awaitUntil { viewModel.state.value.sessionProfile == "personal" }
        return Harness(viewModel, server)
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
