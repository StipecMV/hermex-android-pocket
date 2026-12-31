package com.uzairansar.hermex.ui.chat

import androidx.lifecycle.viewModelScope
import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.SseStreamClient
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.data.repository.ChatRepository
import com.uzairansar.hermex.data.repository.RecordingCacheDao
import com.uzairansar.hermex.data.transport.FakeChatHostTransport
import com.uzairansar.hermex.transport.HermesEvent
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/**
 * The live clarify card's Skip (#712): a canonical prompt the host pushed as a `clarify.request`
 * event is answered with `clarify.respond {answer: ""}` — the same skip the projected
 * server-request card sends, offered without leaving and re-entering the chat.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ClarifySkipFlowTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun theLiveClarifyCardsSkipAnswersWithAnEmptyClarifyRespond() = runTest {
        val harness = harness()
        try {
            harness.attach(canonical = true)
            harness.viewModel.applyHostEvent(
                HermesEvent.PromptRequest(
                    HermesEvent.PromptRequest.Kind.Clarify,
                    Json.parseToJsonElement(
                        """{"prompt_id":"c-7","execution_generation":4,"question":"Which branch?",
                           "choices":[],"multi_select":false}""",
                    ).jsonObject,
                ),
            )
            assertEquals("c-7", harness.viewModel.state.value.pendingClarification?.clarifyId)

            harness.viewModel.skipPendingClarification()

            val sent = requireNotNull(harness.transport.sentOf(HermesMethod.ClarifyRespond))
            assertEquals("c-7", sent.params["prompt_id"]?.jsonPrimitive?.content)
            assertEquals("", sent.params["answer"]?.jsonPrimitive?.content)
            assertEquals(4, sent.params["execution_generation"]?.jsonPrimitive?.content?.toInt())
            assertNull("the card leaves with the skip", harness.viewModel.state.value.pendingClarification)
            assertNull("and nothing is left to answer", harness.viewModel.state.value.hostPrompt)
        } finally {
            harness.close()
        }
    }

    /** A prompt with no `prompt_id` (the legacy dashboard shape) has no canonical skip to send. */
    @Test
    fun aLegacyClarificationPromptSendsNoClarifyRespond() = runTest {
        val harness = harness()
        try {
            harness.attach(canonical = true)
            harness.viewModel.applyHostEvent(
                HermesEvent.PromptRequest(
                    HermesEvent.PromptRequest.Kind.Clarify,
                    Json.parseToJsonElement("""{"request_id":"legacy-1","question":"Which branch?"}""").jsonObject,
                ),
            )

            harness.viewModel.skipPendingClarification()

            assertNull(harness.transport.sentOf(HermesMethod.ClarifyRespond))
        } finally {
            harness.close()
        }
    }

    private class Harness(
        val viewModel: ChatViewModel,
        val transport: FakeChatHostTransport,
        private val server: MockWebServer,
    ) {
        fun attach(canonical: Boolean) {
            val deadline = System.currentTimeMillis() + 5_000
            while (transport.opened == 0 && System.currentTimeMillis() < deadline) Thread.sleep(5)
            check(transport.opened > 0) { "the chat never opened the host socket" }
            transport.ready(canonical = canonical)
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
                    """{"session":{"session_id":"session-1","title":"Live","messages":[]}}""",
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

                    HermesMethod.ClarifyRespond -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject { put("status", "resolved") },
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
        val viewModel = ChatViewModel(
            "session-1",
            repository,
            hostPromptSender = HostPromptSender { method, params -> repository.sendOnHostSocket(method, params) },
        ).also { mainDispatcherRule.trackViewModel(it) }
        return Harness(viewModel = viewModel, transport = transport, server = server)
    }

    private fun json(body: String): MockResponse = MockResponse.Builder()
        .code(200)
        .setHeader("Content-Type", "application/json")
        .body(body)
        .build()
}
