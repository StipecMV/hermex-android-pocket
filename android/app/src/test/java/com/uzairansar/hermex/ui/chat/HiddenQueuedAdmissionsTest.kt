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
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * Hermes 1.0.0 marks model-facing queued admissions `display_kind: "hidden"` (iOS
 * `HermesChatTurnCoordinator.applyPending` / `hiddenQueuedAdmissions`, #1905): no queued bubble is
 * drawn for them, but Stop still cancels them so they never start after the interrupt.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HiddenQueuedAdmissionsTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun aHiddenQueuedAdmissionIsNotDrawnButStopCancelsIt() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/session" -> json("""{"session":{"session_id":"session-1","title":"Live","messages":[]}}""")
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
        val transport = FakeChatHostTransport().apply {
            answer = { method, id ->
                when (method) {
                    HermesMethod.SessionResume -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put("session_id", "session-1")
                            put("subscription_id", "sub-1")
                        },
                    )

                    HermesMethod.PromptCancel -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject { put("status", "terminal"); put("outcome", "cancelled") },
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
            val openedBy = System.currentTimeMillis() + 5_000
            while (transport.opened == 0 && System.currentTimeMillis() < openedBy) Thread.sleep(5)
            check(transport.opened > 0) { "the chat never opened the host socket" }
            transport.ready(canonical = true)
            val attachedBy = System.currentTimeMillis() + 5_000
            while (viewModel.state.value.hostSessionProfile == null && System.currentTimeMillis() < attachedBy) Thread.sleep(5)

            viewModel.applyHostPending(
                Json.parseToJsonElement(
                    """
                    [
                      {"status":"queued","admission_id":"a1","text":"Then the tests","display_kind":"hidden"},
                      {"status":"queued","admission_id":"a2","text":"visible"}
                    ]
                    """,
                ),
            )

            assertEquals(listOf("a2"), viewModel.state.value.queuedPrompts.map { it.admissionId })

            viewModel.cancel()
            val cancelledBy = System.currentTimeMillis() + 5_000
            val cancelled = mutableSetOf<String>()
            while (cancelled.size < 2 && System.currentTimeMillis() < cancelledBy) {
                cancelled += transport.sent
                    .filter { it.method == HermesMethod.PromptCancel }
                    .mapNotNull { (it.params["admission_id"] as? JsonPrimitive)?.content }
                if (cancelled.size < 2) Thread.sleep(5)
            }

            assertEquals(setOf("a1", "a2"), cancelled)
        } finally {
            viewModel.viewModelScope.cancel()
            server.close()
        }
    }

    private fun json(body: String): MockResponse =
        MockResponse.Builder()
            .code(200)
            .addHeader("Content-Type", "application/json")
            .body(body)
            .build()
}
