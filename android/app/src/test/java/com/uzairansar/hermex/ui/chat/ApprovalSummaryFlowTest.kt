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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The chat approval card's optional AI summary is wired to the Settings opt-in and the host's
 * `llm.oneshot` call, one request per host approval (iOS `ApprovalSummary.swift`,
 * `HermesChatRequests.summaryPresentation`, `ApprovalRequestInset.swift:222-224`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ApprovalSummaryFlowTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun aHostApprovalSummaryLoadsOnlyWhenEnabledAndClearsWhenTurnedOff() = runTest {
        val harness = harness()
        try {
            harness.attach(canonical = false)
            harness.viewModel.applyHostEvent(
                HermesEvent.PromptRequest(
                    HermesEvent.PromptRequest.Kind.Approval,
                    Json.parseToJsonElement(
                        """{"prompt_id":"p-1","title":"Shell","body":"recursive delete; rm -rf build",
                           "command":"rm -rf build","cwd":"/work/project",
                           "pattern_keys":["rm -rf build"],"choices":["once","session","always","deny"]}""",
                    ).jsonObject,
                ),
            )

            // Off by default: no model call is made for the approval.
            assertNull(harness.transport.sentOf(HermesMethod.LlmOneshot))
            assertNull(harness.viewModel.state.value.approvalSummary)

            harness.viewModel.setExplainApprovals(true)
            val ready = withContext(Dispatchers.Default) {
                withTimeout(5_000) {
                    harness.viewModel.state.first { it.approvalSummary is ApprovalSummaryState.Ready }
                }
            }
            assertEquals(ApprovalSummaryState.Ready("Deletes the build folder."), ready.approvalSummary)
            assertEquals(ready.pendingApproval?.stableId, ready.approvalSummaryApprovalId)

            val sent = requireNotNull(harness.transport.sentOf(HermesMethod.LlmOneshot))
            assertEquals(
                "Command: rm -rf build",
                sent.params["input"]!!.jsonPrimitive.content.lineSequence()
                    .first { it.startsWith("Command: ") },
            )
            assertTrue(sent.params["input"]!!.jsonPrimitive.content.startsWith("Why it was flagged: recursive delete; rm -rf build\n"))
            assertTrue(sent.params["input"]!!.jsonPrimitive.content.contains("Working directory: /work/project"))
            assertEquals("personal", sent.params["profile"]!!.jsonPrimitive.content)
            assertTrue(
                sent.params["instructions"]!!.jsonPrimitive.content
                    .startsWith("Explain this flagged shell command in one or two short, plain sentences in "),
            )

            val prompt = requireNotNull(harness.viewModel.state.value.hostPrompt)
            assertEquals(
                "Allow session covers every “%@” in this chat; Always allow covers it for this Profile from now on.",
                prompt.scopeLine?.template,
            )
            assertEquals(listOf("rm -rf build"), prompt.scopeLine?.arguments)

            harness.viewModel.setExplainApprovals(false)
            assertNull(harness.viewModel.state.value.approvalSummary)
            assertNull(harness.viewModel.state.value.approvalSummaryApprovalId)
        } finally {
            harness.close()
        }
    }

    @Test
    fun aBlankReplyIsUnavailableAndNoSecondCallIsMade() = runTest {
        val harness = harness(replyText = "   ")
        try {
            harness.attach(canonical = false)
            harness.viewModel.setExplainApprovals(true)
            harness.viewModel.applyHostEvent(
                HermesEvent.PromptRequest(
                    HermesEvent.PromptRequest.Kind.Approval,
                    Json.parseToJsonElement(
                        """{"prompt_id":"p-1","command":"ls -la","choices":["once","deny"]}""",
                    ).jsonObject,
                ),
            )

            val state = withContext(Dispatchers.Default) {
                withTimeout(5_000) {
                    harness.viewModel.state.first {
                        it.approvalSummary == ApprovalSummaryState.Unavailable &&
                            it.approvalSummaryApprovalId != null
                    }
                }
            }
            assertEquals(ApprovalSummaryState.Unavailable, state.approvalSummary)
            assertNotNull(harness.transport.sentOf(HermesMethod.LlmOneshot))
            assertEquals(1, harness.transport.sent.count { it.method == HermesMethod.LlmOneshot })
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

    private fun harness(replyText: String = "  Deletes the build folder.  "): Harness {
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

                    HermesMethod.LlmOneshot -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject { put("text", replyText) },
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
        return Harness(viewModel = viewModel, transport = transport, server = server)
    }

    private fun json(body: String): MockResponse = MockResponse.Builder()
        .code(200)
        .setHeader("Content-Type", "application/json")
        .body(body)
        .build()
}
