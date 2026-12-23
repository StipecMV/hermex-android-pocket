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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Queued prompt actions on a gateway Webapp host (iOS #1935 / #574): Edit, Steer Now and Delete
 * need the row's own controls and a Webapp host; every write names that admission only, a Save
 * mints one submission id, a refusal names the moved prompt, and the list follows `pending`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class QueuedPromptActionsTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun eachQueuedPromptOffersTheActionsItsRowAllowsAndARunningTurnAddsSteerNow() = runTest {
        openChat(webapp = true, rows = pendingRows()) { viewModel, transport ->
            fun actions(admissionId: String): List<QueuedPrompt.Action> =
                viewModel.state.value.queuedPromptActions
                    .getValue(queuedPromptRowId(admissionId))

            assertEquals(
                listOf(QueuedPrompt.Action.Edit, QueuedPrompt.Action.Delete),
                actions("adm-first"),
            )
            assertEquals(listOf(QueuedPrompt.Action.Delete), actions("adm-second"))
            assertEquals(listOf(QueuedPrompt.Action.Delete), actions("adm-third"))

            transport.deliver(
                HermesServerFrame.Event(
                    type = "message.start",
                    payload = buildJsonObject { put("session_id", "session-1") },
                    raw = buildJsonObject { put("admission_id", "running") },
                ),
            )
            awaitUntil { viewModel.state.value.isStreaming }

            assertEquals(
                listOf(QueuedPrompt.Action.Edit, QueuedPrompt.Action.SteerNow, QueuedPrompt.Action.Delete),
                actions("adm-first"),
            )
            assertEquals(
                listOf(QueuedPrompt.Action.SteerNow, QueuedPrompt.Action.Delete),
                actions("adm-second"),
            )
            assertEquals(listOf(QueuedPrompt.Action.Delete), actions("adm-third"))
        }
    }

    @Test
    fun aDashboardHostOffersNoQueuedPromptActionsEvenWithControls() = runTest {
        openChat(webapp = false, rows = pendingRows()) { viewModel, transport ->
            transport.deliver(
                HermesServerFrame.Event(
                    type = "message.start",
                    payload = buildJsonObject { put("session_id", "session-1") },
                    raw = buildJsonObject { put("admission_id", "running") },
                ),
            )
            awaitUntil { viewModel.state.value.isStreaming }

            assertEquals(3, viewModel.state.value.queuedPrompts.size)
            assertTrue(viewModel.state.value.queuedPromptActions.isEmpty())
            assertEquals(
                emptyList<QueuedPrompt.Action>(),
                viewModel.state.value.queuedPromptActions.values.flatten(),
            )
        }
    }

    @Test
    fun queuedPromptWritesNameOnlyTheirOwnAdmissionAndTheListFollowsPending() = runTest {
        openChat(
            webapp = true,
            rows = pendingRows(),
            answer = { method, id ->
                when (method) {
                    HermesMethod.PromptSteerQueued -> HermesServerFrame.Response(
                        id,
                        buildJsonObject { put("admission_id", "adm-second") },
                    )

                    HermesMethod.PromptReplaceQueued -> HermesServerFrame.Response(
                        id,
                        buildJsonObject { put("admission_id", "replacement") },
                    )

                    HermesMethod.PromptCancel -> HermesServerFrame.Response(
                        id,
                        buildJsonObject { put("status", "cancelled") },
                    )

                    else -> null
                }
            },
        ) { viewModel, transport ->
            val attached = viewModel.state.value
            val first = attached.queuedPrompts.first { it.admissionId == "adm-first" }
            val second = attached.queuedPrompts.first { it.admissionId == "adm-second" }

            viewModel.steerQueuedPrompt(second)
            awaitUntil { transport.sent.count { it.method == HermesMethod.PromptSteerQueued } == 1 }
            val steer = requireNotNull(transport.sentOf(HermesMethod.PromptSteerQueued))
            assertEquals(
                setOf("profile", "session_id", "admission_id"),
                steer.params.keys,
            )
            assertEquals("adm-second", steer.params["admission_id"]?.jsonPrimitive?.content)
            assertEquals(attached.hostSessionProfile, steer.params["profile"]?.jsonPrimitive?.content)
            assertEquals(attached.hostSessionId, steer.params["session_id"]?.jsonPrimitive?.content)

            viewModel.replaceQueuedPrompt(first, "Then the lint @file:/a/notes.txt")
            awaitUntil { transport.sent.count { it.method == HermesMethod.PromptReplaceQueued } == 1 }
            val replace = requireNotNull(transport.sentOf(HermesMethod.PromptReplaceQueued))
            assertEquals(
                setOf("profile", "session_id", "admission_id", "submission_id", "text"),
                replace.params.keys,
            )
            assertEquals("adm-first", replace.params["admission_id"]?.jsonPrimitive?.content)
            assertEquals("Then the lint @file:/a/notes.txt", replace.params["text"]?.jsonPrimitive?.content)
            val firstSubmission = replace.params["submission_id"]?.jsonPrimitive?.content
            assertTrue(!firstSubmission.isNullOrBlank())

            // A second Save mints a fresh submission id; receipts are keyed by it.
            viewModel.replaceQueuedPrompt(first, "Then the lint again")
            awaitUntil { transport.sent.count { it.method == HermesMethod.PromptReplaceQueued } == 2 }
            val nextReplace = transport.sent.last { it.method == HermesMethod.PromptReplaceQueued }
            assertNotEquals(firstSubmission, nextReplace.params["submission_id"]?.jsonPrimitive?.content)

            viewModel.deleteQueuedPrompt(first)
            awaitUntil { transport.sent.count { it.method == HermesMethod.PromptCancel } == 1 }
            val cancel = requireNotNull(transport.sentOf(HermesMethod.PromptCancel))
            assertEquals(
                setOf("profile", "session_id", "admission_id"),
                cancel.params.keys,
            )
            assertEquals("adm-first", cancel.params["admission_id"]?.jsonPrimitive?.content)
            assertNull(viewModel.state.value.error)

            // Nothing was removed locally: the host's next `pending` is the list.
            assertEquals(
                listOf("adm-first", "adm-second", "adm-third"),
                viewModel.state.value.queuedPrompts.map { it.admissionId },
            )
            transport.event(
                "session.info",
                buildJsonObject {
                    put("running", false)
                    put(
                        "pending",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("status", "queued")
                                    put("admission_id", "adm-second")
                                    put("text", "And the docs")
                                    put(
                                        "controls",
                                        buildJsonArray {
                                            add(JsonPrimitive("steer"))
                                            add(JsonPrimitive("replace"))
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            )
            awaitUntil {
                viewModel.state.value.queuedPrompts.map { it.admissionId } == listOf("adm-second")
            }
        }
    }

    @Test
    fun aRefusedQueuedPromptWriteSaysThePromptMoved() = runTest {
        openChat(
            webapp = true,
            rows = pendingRows(),
            answer = { method, id ->
                if (method == HermesMethod.PromptSteerQueued) {
                    HermesServerFrame.Failure(
                        id = id,
                        error = buildJsonObject {
                            put("code", 4001)
                            put("message", "admission_started")
                            put(
                                "data",
                                buildJsonObject { put("reason", "admission_started") },
                            )
                        },
                    )
                } else {
                    null
                }
            },
        ) { viewModel, _ ->
            val prompt = viewModel.state.value.queuedPrompts.first()
            viewModel.steerQueuedPrompt(prompt)

            awaitUntil {
                viewModel.state.value.error == "This prompt has already started or changed."
            }
        }
    }

    private suspend fun openChat(
        webapp: Boolean,
        rows: String,
        answer: (String, Long) -> HermesServerFrame? = { _, _ -> null },
        block: suspend (ChatViewModel, FakeChatHostTransport) -> Unit,
    ) {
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
            this.answer = { method, id ->
                when (method) {
                    HermesMethod.SessionResume -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put("session_id", "session-1")
                            put("subscription_id", "sub-1")
                            put("pending", Json.parseToJsonElement(rows) as JsonArray)
                        },
                    )

                    else -> answer(method, id)
                }
            }
        }
        val repository = ChatRepository(
            client = HermesApiClient(server.url("/"), OkHttpClient()),
            cacheDao = RecordingCacheDao(),
            cacheOwnership = ServerCacheOwnership(),
            sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
            hostTransport = transport,
            isHermesWebapp = webapp,
        )
        val viewModel = ChatViewModel("session-1", repository)
            .also { mainDispatcherRule.trackViewModel(it) }
        try {
            awaitUntil { transport.opened > 0 }
            transport.ready(canonical = true)
            awaitUntil {
                viewModel.state.value.isHostSessionCanonical &&
                    viewModel.state.value.queuedPrompts.isNotEmpty()
            }
            block(viewModel, transport)
        } finally {
            viewModel.viewModelScope.cancel()
            server.close()
        }
    }

    private fun pendingRows(): String =
        """
        [
          {"status":"queued","admission_id":"adm-first","text":"Then the tests","controls":["steer","replace"]},
          {"status":"queued","admission_id":"adm-second","text":"And the docs","controls":["steer"]},
          {"status":"queued","admission_id":"adm-third","text":"Plain","controls":[]}
        ]
        """.trimIndent()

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
