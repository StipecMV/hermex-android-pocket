package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.model.ModelSummary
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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Issue #651: a workspace move on a canonical Hermes host is the fenced
 * `session.mutate {operation: "workspace", payload: {cwd}}` (iOS
 * `HermesChatTurnCoordinator.moveFolder`), never the legacy `session.workspace.move` the gateway
 * answers `-32601 unknown_method`; the workspace picker's suggestions come from the host's
 * `complete.path` (with `session_id`) and the project folders, never the webui-only
 * `/api/workspaces/suggest` route.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HermesWorkspaceMoveFlowTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun aWorkspaceMoveOnACanonicalHostIsAFencedSessionMutateWithTheCwd() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(server, backgroundScope, resumeRevision = 4, resumeGeneration = 2)
            val viewModel = harness.viewModel

            viewModel.selectWorkspace("/home/hp-z6-workstation/workspace/")
            awaitUntil {
                harness.hostTransport.sent.any { it.method == HermesMethod.SessionMutate } &&
                    viewModel.state.value.notice != null
            }

            val mutate = harness.hostTransport.sent.last { it.method == HermesMethod.SessionMutate }.params
            assertEquals("personal", mutate.text("profile"))
            assertEquals("session-1", mutate.text("session_id"))
            assertEquals("workspace", mutate.text("operation"))
            assertEquals(4, mutate.int("expected_revision"))
            assertEquals(2, mutate.int("expected_generation"))
            assertFalse("the request_id is a fresh id", mutate.text("request_id").isNullOrBlank())
            val payload = mutate["payload"] as JsonObject
            assertEquals(
                "the picker's trailing slash is not part of the host cwd",
                "/home/hp-z6-workstation/workspace",
                payload.text("cwd"),
            )

            assertTrue(
                "the legacy session.workspace.move must not go out on a canonical host: " +
                    harness.hostTransport.sent.map { it.method },
                harness.hostTransport.sent.none { it.method == HermesMethod.SessionWorkspaceMove },
            )
            assertTrue("no legacy session write socket is used", harness.writes.requests.isEmpty())

            val state = viewModel.state.value
            assertEquals("/home/hp-z6-workstation/workspace", state.selectedWorkspacePath)
            assertEquals("/home/hp-z6-workstation/workspace", state.sessionWorkspacePath)
            assertEquals(5, state.hostSessionRevision)
            assertEquals(2, state.hostSessionGeneration)
            assertNull(state.error)
            assertTrue(state.notice.orEmpty().contains("Workspace set to workspace"))
        } finally {
            server.close()
        }
    }

    @Test
    fun aRevisionConflictRetriesTheMoveOnceUnderTheHostsFreshFence() = runTest {
        val server = MockWebServer()
        try {
            val mutateCalls = CopyOnWriteArrayList<JsonObject>()
            val harness = harness(
                server,
                backgroundScope,
                resumeRevision = 4,
                resumeGeneration = 2,
                mutateAnswer = { id, sent ->
                    mutateCalls += sent
                    if (mutateCalls.size == 1) {
                        HermesServerFrame.Failure(
                            id = id,
                            error = buildJsonObject {
                                put("code", 4001)
                                put("message", "revision_conflict")
                                put(
                                    "data",
                                    buildJsonObject {
                                        put("reason", "revision_conflict")
                                        put("revision", 7)
                                        put("execution_generation", 3)
                                    },
                                )
                            },
                        )
                    } else {
                        HermesServerFrame.Response(
                            id = id,
                            result = buildJsonObject {
                                put("operation", "workspace")
                                put("cwd", "/home/hp-z6-workstation/workspace")
                                put("revision", 8)
                                put("execution_generation", 3)
                            },
                        )
                    }
                },
            )
            val viewModel = harness.viewModel

            viewModel.selectWorkspace("/home/hp-z6-workstation/workspace")
            awaitUntil { viewModel.state.value.notice != null || viewModel.state.value.error != null }

            assertEquals(2, mutateCalls.size)
            assertEquals(4, mutateCalls[0].int("expected_revision"))
            assertEquals(7, mutateCalls[1].int("expected_revision"))
            assertEquals(3, mutateCalls[1].int("expected_generation"))
            assertNotEquals(
                "each attempt carries its own request_id",
                mutateCalls[0].text("request_id"),
                mutateCalls[1].text("request_id"),
            )
            assertEquals("workspace", mutateCalls[1].text("operation"))
            val state = viewModel.state.value
            assertEquals("/home/hp-z6-workstation/workspace", state.selectedWorkspacePath)
            assertEquals(8, state.hostSessionRevision)
            assertEquals(3, state.hostSessionGeneration)
            assertNull(state.error)
        } finally {
            server.close()
        }
    }

    @Test
    fun aSessionBusyRefusalShowsTheWaitCopyNotTheRawReason() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(
                server,
                backgroundScope,
                resumeRevision = 4,
                resumeGeneration = 2,
                mutateAnswer = { id, _ ->
                    HermesServerFrame.Failure(
                        id = id,
                        error = buildJsonObject {
                            put("code", 4001)
                            put("message", "session_busy")
                            put("data", buildJsonObject { put("reason", "session_busy") })
                        },
                    )
                },
            )
            val viewModel = harness.viewModel
            val previous = viewModel.state.value.selectedWorkspacePath

            viewModel.selectWorkspace("/tmp")
            awaitUntil { viewModel.state.value.error != null || viewModel.state.value.notice != null }

            val error = viewModel.state.value.error
            assertEquals("Wait for the current response to finish before changing workspace.", error)
            assertFalse(error.orEmpty().contains("session_busy"))
            assertEquals(previous, viewModel.state.value.selectedWorkspacePath)
        } finally {
            server.close()
        }
    }

    @Test
    fun aLegacyHostWithoutACanonicalSessionStillSendsSessionWorkspaceMove() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(
                server,
                backgroundScope,
                resumeRevision = 4,
                resumeGeneration = 2,
                canonical = false,
            )
            val viewModel = harness.viewModel

            viewModel.selectWorkspace("/tmp")

            awaitUntil { harness.writes.requests.isNotEmpty() }
            val request = harness.writes.requests.last()
            assertEquals(HermesMethod.SessionWorkspaceMove, request.method)
            assertEquals("/tmp", request.params.text("cwd"))
            assertEquals("key-1", request.params.text("session_key"))
            assertTrue(
                "a non-canonical host keeps the legacy write",
                harness.hostTransport.sent.none { it.method == HermesMethod.SessionMutate },
            )
        } finally {
            server.close()
        }
    }

    @Test
    fun thePickerAsksCompletePathWithTheSessionKeyOnAHermesHost() = runTest {
        val server = MockWebServer()
        try {
            val requestPaths = CopyOnWriteArrayList<String>()
            val harness = harness(server, backgroundScope, resumeRevision = 4, resumeGeneration = 2, requestPaths = requestPaths)
            val viewModel = harness.viewModel
            harness.hostTransport.answer = { method, id ->
                when (method) {
                    HermesMethod.CompletePath -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put(
                                "items",
                                JsonArray(
                                    listOf(
                                        buildJsonObject {
                                            put("text", "./")
                                            put("display", "workspace/")
                                            put("meta", "dir")
                                        },
                                        buildJsonObject {
                                            put("text", "notes.md")
                                            put("display", "notes.md")
                                            put("meta", "")
                                        },
                                    ),
                                ),
                            )
                        },
                    )
                    else -> null
                }
            }

            viewModel.loadWorkspaceSuggestions("/home/hp-z6/")
            awaitUntil { viewModel.state.value.workspaceSuggestions.isNotEmpty() }

            val complete = harness.hostTransport.sent.last { it.method == HermesMethod.CompletePath }.params
            assertEquals("/home/hp-z6/", complete.text("word"))
            assertEquals("session-1", complete.text("session_id"))
            assertEquals("personal", complete.text("profile"))
            assertEquals(listOf("/home/hp-z6/workspace/"), viewModel.state.value.workspaceSuggestions)
            assertTrue(
                "the webui-only suggestions route must not be called: $requestPaths",
                requestPaths.none { it.contains("workspaces") },
            )
            assertNull(viewModel.state.value.error)
        } finally {
            server.close()
        }
    }

    @Test
    fun thePickerOffersTheChatFolderAndProjectFoldersWithoutTypingAPath() = runTest {
        val server = MockWebServer()
        try {
            val requestPaths = CopyOnWriteArrayList<String>()
            val harness = harness(server, backgroundScope, resumeRevision = 4, resumeGeneration = 2, requestPaths = requestPaths)
            val viewModel = harness.viewModel

            viewModel.loadWorkspaceSuggestions("")
            awaitUntil { viewModel.state.value.workspaceSuggestions.isNotEmpty() }

            assertEquals(
                listOf("/home/hp-z6-workstation/workspace", "/home/hp-z6-workstation/projects"),
                viewModel.state.value.workspaceSuggestions,
            )
            viewModel.loadWorkspaceSuggestions("proj")
            awaitUntil {
                viewModel.state.value.workspaceSuggestions == listOf("/home/hp-z6-workstation/projects")
            }
            assertTrue(
                "no webui suggestions call is made: $requestPaths",
                requestPaths.none { it.contains("workspaces/suggest") },
            )
            assertTrue(
                "typing a plain word never asks complete.path",
                harness.hostTransport.sent.none { it.method == HermesMethod.CompletePath },
            )
        } finally {
            server.close()
        }
    }

    // ── harness ────────────────────────────────────────────────────────────────────────────────

    private class Harness(
        val viewModel: ChatViewModel,
        val configTransport: FakeChatHostTransport,
        val hostTransport: FakeChatHostTransport,
        val writes: WorkspaceMoveWriteWire,
    )

    private fun TestScope.harness(
        server: MockWebServer,
        scope: CoroutineScope,
        resumeRevision: Int,
        resumeGeneration: Int,
        canonical: Boolean = true,
        mutateAnswer: ((Long, JsonObject) -> HermesServerFrame)? = null,
        requestPaths: MutableList<String>? = null,
    ): Harness {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requestPaths?.add(request.url.encodedPath)
                return when (request.url.encodedPath) {
                    "/api/profiles/active" -> json("""{"active":"personal","current":"personal"}""")
                    "/api/profiles" -> json(
                        """{"profiles":[{"name":"default","is_default":true,"model":"deepseek-v4.1-flash","provider":"opencode-go"},""" +
                            """{"name":"personal","display_name":"Personal","model":"personal-go","provider":"opencode-go"}]}""",
                    )
                    "/api/sessions/key-1/messages" ->
                        json("""{"session_id":"key-1","profile":"personal","messages":[]}""")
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
                                        put("display_name", "Personal")
                                        put("model", "personal-go")
                                        put("provider", "opencode-go")
                                    },
                                ),
                            ),
                        )
                    },
                )
                HermesMethod.ProjectsTree -> HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject {
                        put(
                            "projects",
                            JsonArray(
                                listOf(
                                    buildJsonObject {
                                        put("id", "workspace")
                                        put("label", "workspace")
                                        put("path", "/home/hp-z6-workstation/workspace")
                                        put("isAuto", false)
                                    },
                                    buildJsonObject {
                                        put("id", "projects")
                                        put("label", "projects")
                                        put("path", "/home/hp-z6-workstation/projects")
                                        put("isAuto", false)
                                    },
                                ),
                            ),
                        )
                    },
                )
                HermesMethod.CommandsCatalog -> HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject { put("pairs", JsonArray(emptyList())) },
                )
                HermesMethod.ModelOptions -> HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject {
                        put("model", "personal-go")
                        put("provider", "opencode-go")
                        put(
                            "providers",
                            JsonArray(
                                listOf(
                                    buildJsonObject {
                                        put("slug", "opencode-go")
                                        put("name", "OpenCode Go")
                                        put("authenticated", true)
                                        put("models", JsonArray(listOf(JsonPrimitive("personal-go"))))
                                    },
                                ),
                            ),
                        )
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
                        put("revision", resumeRevision)
                        put("execution_generation", resumeGeneration)
                        put("messages", JsonArray(emptyList()))
                        put("pending", JsonArray(emptyList()))
                    },
                )
                HermesMethod.SessionMutate -> mutateAnswer?.invoke(id, hostTransport.sent.last { it.id == id }.params)
                    ?: HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put("operation", "workspace")
                            put("cwd", "/home/hp-z6-workstation/workspace")
                            put("revision", resumeRevision + 1)
                            put("execution_generation", resumeGeneration)
                        },
                    )
                else -> null
            }
        }
        val writes = WorkspaceMoveWriteWire()
        val chatConfig = HermesSocketChatConfig(openTransport = { configTransport })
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
            chatConfig = chatConfig,
        )
        val viewModel = ChatViewModel("key-1", repository)
            .also { mainDispatcherRule.trackViewModel(it) }

        awaitUntil { configTransport.listeners.isNotEmpty() }
        configTransport.ready(canonical = true)
        awaitUntil { viewModel.state.value.modelOptions.isNotEmpty() && viewModel.state.value.selectedModel != null }
        awaitUntil { hostTransport.opened > 0 }
        hostTransport.ready(canonical = canonical)
        awaitUntil {
            val state = viewModel.state.value
            state.hostAttached && state.hostSessionId == "session-1" &&
                state.hostSessionRevision == resumeRevision && state.hostSessionGeneration == resumeGeneration
        }
        return Harness(viewModel, configTransport, hostTransport, writes)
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
}

private class WorkspaceMoveWriteWire : HermesSessionWriteWire {
    val requests = CopyOnWriteArrayList<HermesHostRequest>()
    private val answered = AtomicInteger(0)
    override suspend fun call(request: HermesHostRequest): HermesSessionWriteReply {
        requests += request
        answered.incrementAndGet()
        return HermesSessionWriteReply.Answered(buildJsonObject { put("cwd", "/tmp") })
    }
}
