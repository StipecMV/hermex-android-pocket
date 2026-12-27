package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.model.ChatMessage
import com.uzairansar.hermex.core.model.MessageActionContext
import com.uzairansar.hermex.core.model.MessageActionRole
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.SseStreamClient
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.data.repository.ChatRepository
import com.uzairansar.hermex.data.repository.RecordingCacheDao
import com.uzairansar.hermex.data.transport.FakeChatHostTransport
import com.uzairansar.hermex.data.transport.HermesSessionWriteReply
import com.uzairansar.hermex.data.transport.HermesSessionWriteWire
import com.uzairansar.hermex.data.transport.HermesSocketChatConfig
import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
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
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Issue #666: Edit and Regenerate on a canonical Hermes host are the fenced
 * `session.mutate {operation: "rewind", payload: {target_message_id}}` at the user prompt row
 * plus `prompt.submit` (iOS `rewindHermesTranscript`), never the webui-only
 * `truncateSessionSnapshot` REST call that answers HTTP 405 on a Hermes host.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HostMessageRewindFlowTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun editingAUserMessageRewindsAtItsRowThenSubmitsTheEditedText() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(server, backgroundScope)
            val viewModel = harness.viewModel
            val context = MessageActionContext(
                role = MessageActionRole.User,
                visibleIndex = 2,
                fullHistoryIndex = 2,
                keepCountThroughMessage = 3,
                messageId = "43",
                copyText = "second",
                listenText = null,
            )

            viewModel.editMessage(context, "edited second")
            awaitUntil { harness.hostTransport.sent.any { it.method == HermesMethod.PromptSubmit } }
            awaitUntil { viewModel.state.value.isStreaming || viewModel.state.value.error != null }

            val mutate = harness.hostTransport.sent.first { it.method == HermesMethod.SessionMutate }.params
            assertEquals("rewind", mutate.text("operation"))
            assertEquals("personal", mutate.text("profile"))
            assertEquals("session-1", mutate.text("session_id"))
            assertEquals(7, mutate.int("expected_revision"))
            assertEquals(3, mutate.int("expected_generation"))
            assertEquals(43, (mutate["payload"] as JsonObject).int("target_message_id"))

            val submit = harness.hostTransport.sent.first { it.method == HermesMethod.PromptSubmit }.params
            assertEquals("edited second", submit.text("text"))
            assertEquals("personal", submit.text("profile"))
            assertTrue(
                "the webui-only /api/session/truncate must not go out: ${harness.requestPaths}",
                harness.requestPaths.none { it.contains("truncate") },
            )
            assertEquals(null, viewModel.state.value.error)
            assertTrue(viewModel.state.value.isStreaming)
            val state = viewModel.state.value
            assertEquals("edited second", state.messages.first { it.id?.startsWith("optimistic-rewind") == true }.content)
            assertTrue("rows from the prompt on are cut", state.messages.none { it.id == "43" || it.id == "44" })
            assertEquals(listOf("41", "42"), state.messages.filter { it.id != "43" && it.id != "44" }.mapNotNull { it.id }.take(2))
        } finally {
            server.close()
        }
    }

    @Test
    fun regeneratingAnAssistantRowRewindsAtThePrecedingUserPrompt() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(server, backgroundScope)
            val viewModel = harness.viewModel
            val context = MessageActionContext(
                role = MessageActionRole.Assistant,
                visibleIndex = 3,
                fullHistoryIndex = 3,
                keepCountThroughMessage = 4,
                messageId = "44",
                copyText = "answer",
                listenText = "answer",
            )

            viewModel.regenerateAssistantResponse(context)
            awaitUntil { harness.hostTransport.sent.any { it.method == HermesMethod.PromptSubmit } }
            awaitUntil { viewModel.state.value.isStreaming || viewModel.state.value.error != null }

            val mutate = harness.hostTransport.sent.first { it.method == HermesMethod.SessionMutate }.params
            assertEquals("rewind", mutate.text("operation"))
            assertEquals(43, (mutate["payload"] as JsonObject).int("target_message_id"))
            val submit = harness.hostTransport.sent.first { it.method == HermesMethod.PromptSubmit }.params
            assertEquals("second", submit.text("text"))
            assertTrue(harness.requestPaths.none { it.contains("truncate") })
            assertEquals(null, viewModel.state.value.error)
        } finally {
            server.close()
        }
    }

    @Test
    fun aRefusedRewindChangesNothingAndShowsTheHostsReason() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(
                server,
                backgroundScope,
                mutateAnswer = { id -> HermesServerFrame.Failure(id = id, error = hostError(4018, "rewind_refused", "no cut")) },
            )
            val viewModel = harness.viewModel
            val before = viewModel.state.value.messages
            val context = MessageActionContext(
                role = MessageActionRole.User,
                visibleIndex = 2,
                fullHistoryIndex = 2,
                keepCountThroughMessage = 3,
                messageId = "43",
                copyText = "second",
                listenText = null,
            )

            viewModel.editMessage(context, "edited second")
            awaitUntil { viewModel.state.value.error != null }

            assertEquals("This message can’t be changed any more.", viewModel.state.value.error)
            assertEquals(before, viewModel.state.value.messages)
            assertFalse("nothing is sent after a refused cut", harness.hostTransport.sent.any { it.method == HermesMethod.PromptSubmit })
            assertTrue(harness.requestPaths.none { it.contains("truncate") })
            assertFalse(viewModel.state.value.isRunningSessionAction)
        } finally {
            server.close()
        }
    }

    @Test
    fun thePromptRowIsTheNearestUserRowAboveTheTappedMessageSkippingSteerRows() {
        val messages = listOf(
            ChatMessage(id = "41", role = "user", content = "first"),
            ChatMessage(id = "45", role = "user", content = "steer", displayKind = "steer"),
            ChatMessage(id = "42", role = "assistant", content = "reply"),
            ChatMessage(id = "43", role = "user", content = "second"),
            ChatMessage(id = "44", role = "assistant", content = "answer"),
        )
        assertEquals(43, HermesTranscriptRewind.promptRowId(messages, 4))
        assertEquals(41, HermesTranscriptRewind.promptRowId(messages, 2))
        assertEquals(
            "a row the host never saved has no cut target",
            null,
            HermesTranscriptRewind.promptRowId(listOf(ChatMessage(id = "optimistic-1", role = "user", content = "x")), 0),
        )
    }

    private fun hostError(code: Int, reason: String, detail: String): JsonObject = buildJsonObject {
        put("code", code)
        put("message", reason)
        put(
            "data",
            buildJsonObject {
                put("reason", reason)
                put("detail", detail)
            },
        )
    }

    private fun kotlinx.coroutines.test.TestScope.harness(
        server: MockWebServer,
        scope: CoroutineScope,
        mutateAnswer: ((Long) -> HermesServerFrame)? = null,
    ): Harness {
        val requestPaths = CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requestPaths += request.url.encodedPath
                return when (request.url.encodedPath) {
                    "/api/profiles/active" -> json("""{"active":"personal","current":"personal"}""")
                    "/api/profiles" -> json("""{"profiles":[{"name":"personal","is_default":true}]}""")
                    "/api/sessions/key-1/messages" -> json(
                        """{"session_id":"key-1","profile":"personal","messages":[""" +
                            """{"id":"41","role":"user","content":"first"},""" +
                            """{"id":"42","role":"assistant","content":"reply"},""" +
                            """{"id":"43","role":"user","content":"second"},""" +
                            """{"id":"44","role":"assistant","content":"answer"}]}""",
                    )
                    else -> MockResponse.Builder().code(404).body("""{"error":"not found"}""").build()
                }
            }
        }
        server.start()
        val configTransport = FakeChatHostTransport()
        configTransport.answer = { method, id ->
            when (method) {
                HermesMethod.ProfilesList -> HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject {
                        put(
                            "profiles",
                            JsonArray(
                                listOf(
                                    buildJsonObject {
                                        put("name", "personal")
                                        put("is_default", true)
                                        put("model", "deepseek-v4.1-flash")
                                        put("provider", "opencode-go")
                                    },
                                ),
                            ),
                        )
                    },
                )
                HermesMethod.ProjectsTree -> HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject { put("projects", JsonArray(emptyList())) },
                )
                HermesMethod.CommandsCatalog -> HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject { put("pairs", JsonArray(emptyList())) },
                )
                HermesMethod.ModelOptions -> HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject {
                        put("model", "deepseek-v4.1-flash")
                        put("provider", "opencode-go")
                        put("providers", JsonArray(emptyList()))
                    },
                )
                else -> null
            }
        }
        val hostTransport = FakeChatHostTransport()
        hostTransport.answer = { method, id ->
            when (method) {
                HermesMethod.SessionResume -> HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject {
                        put("session_id", "session-1")
                        put("stored_session_id", "key-1")
                        put("subscription_id", "sub-1")
                        put("running", false)
                        put("revision", 7)
                        put("execution_generation", 3)
                        put("messages", JsonArray(emptyList()))
                        put("pending", JsonArray(emptyList()))
                    },
                )
                HermesMethod.SessionMutate -> mutateAnswer?.invoke(id) ?: HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject {
                        put("operation", "rewind")
                        put("rewound_count", 2)
                        put("revision", 8)
                        put("execution_generation", 3)
                    },
                )
                HermesMethod.PromptSubmit -> HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject {
                        put("admission_id", "adm-1")
                        put("status", "queued")
                        put("revision", 9)
                        put("execution_generation", 4)
                    },
                )
                else -> null
            }
        }
        val writes = HostRewindWriteWire()
        val repository = ChatRepository(
            client = HermesApiClient(server.url("/"), OkHttpClient(), isHermesHost = { true }),
            cacheDao = RecordingCacheDao(),
            cacheOwnership = ServerCacheOwnership(),
            sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
            hostTransport = hostTransport,
            hostSocketsEnabled = true,
            hostSessionScope = scope,
            isHermesHost = true,
            sessionWrites = writes,
            chatConfig = HermesSocketChatConfig(openTransport = { configTransport }),
        )
        val viewModel = ChatViewModel("key-1", repository)
            .also { mainDispatcherRule.trackViewModel(it) }

        awaitUntil { configTransport.listeners.isNotEmpty() }
        configTransport.ready(canonical = true)
        awaitUntil { viewModel.state.value.modelOptions.isNotEmpty() || viewModel.state.value.selectedModel != null }
        awaitUntil { hostTransport.opened > 0 }
        hostTransport.ready(canonical = true)
        awaitUntil {
            val state = viewModel.state.value
            state.hostAttached && state.hostSessionId == "session-1" &&
                state.hostSessionRevision == 7 && state.hostSessionGeneration == 3 &&
                state.messages.any { it.id == "43" }
        }
        return Harness(viewModel, hostTransport, writes, requestPaths)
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

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() && it != "null" }

    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

    private data class Harness(
        val viewModel: ChatViewModel,
        val hostTransport: FakeChatHostTransport,
        val writes: HostRewindWriteWire,
        val requestPaths: CopyOnWriteArrayList<String>,
    )
}

private class HostRewindWriteWire : HermesSessionWriteWire {
    val requests = CopyOnWriteArrayList<HermesHostRequest>()
    override suspend fun call(request: HermesHostRequest): HermesSessionWriteReply {
        requests += request
        return HermesSessionWriteReply.Answered(JsonObject(emptyMap()))
    }
}
