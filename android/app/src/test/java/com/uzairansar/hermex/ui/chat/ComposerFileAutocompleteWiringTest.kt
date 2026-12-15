package com.uzairansar.hermex.ui.chat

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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The production path of issue #338: the composer's `@` panel reads the session's workspace (webui
 * `/api/list` or a Hermes host's `complete.path`) through [ChatViewModel], a picked row records the
 * path as a chip, and the draft's chip serializes back to the exact `@path` prompt text.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ComposerFileAutocompleteWiringTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun webuiAtPanelListsTheWorkspaceAndPickedPathSerializesAsAPrompt() = runTest {
        val listRequests = CopyOnWriteArrayList<RecordedRequest>()
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    when (request.url.encodedPath) {
                        "/api/list" -> {
                            listRequests += request
                            val path = request.url.queryParameter("path") ?: "."
                            json(
                                """
                                {"path": "$path", "entries": [
                                  {"name": "a", "path": "a", "type": "dir", "is_dir": true}
                                ]}
                                """.trimIndent(),
                            )
                        }
                        "/api/session" -> json(
                            """{"session":{"session_id":"session-abc","title":"Chat","messages":[]}}""",
                        )
                        "/api/models" -> json("""{"models":[]}""")
                        "/api/profiles" -> json("""{"profiles":[]}""")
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
            )
            val viewModel = ChatViewModel("session-abc", repository)
                .also { mainDispatcherRule.trackViewModel(it) }

            assertTrue(viewModel.state.value.offersFilePathSearch)
            viewModel.searchFilePaths("")
            awaitUntil { viewModel.state.value.filePathMatches.any { it.path == "a" } }

            val request = listRequests.single()
            assertEquals("/api/list", request.url.encodedPath)
            assertEquals("session-abc", request.url.queryParameter("session_id"))
            assertEquals(".", request.url.queryParameter("path"))

            viewModel.recordFileChipReference("a/b.md")
            viewModel.updateDraft("read @a/b.md now")
            val state = viewModel.state.value
            val catalog = ComposerChipCatalog(skills = state.skillSuggestions, filePaths = state.fileChipPaths)
            val tokens = ComposerChipTokenizer.tokens(state.draft, catalog)
            assertEquals(listOf("@a/b.md"), tokens.map { it.source })
            assertEquals("b.md", tokens.single().label)
            assertEquals(ComposerChipKind.File, tokens.single().kind)
            assertEquals(state.draft, ComposerChipTokenizer.sourceText(state.draft, tokens))
        } finally {
            server.close()
        }
    }

    @Test
    fun hermesHostAtPanelAsksCompletePathAndPickedPathBecomesAChip() = runTest {
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    when (request.url.encodedPath) {
                        "/api/session" -> json(
                            """{"session":{"session_id":"session-1","title":"Chat","profile":"default","messages":[]}}""",
                        )
                        "/api/models" -> json("""{"models":[]}""")
                        "/api/profiles" -> json("""{"profiles":[]}""")
                        "/api/workspaces" -> json("""{"workspaces":[]}""")
                        "/api/reasoning" -> json("""{"supported_efforts":[]}""")
                        "/api/commands" -> json("""{"commands":[]}""")
                        "/api/skills" -> json("""{"skills":[]}""")
                        "/api/session/yolo" -> json("""{"yolo_enabled":false}""")
                        else -> json("{}")
                    }
            }
            server.start()

            val transport = FakeChatHostTransport()
            transport.answer = { method, id ->
                when (method) {
                    HermesMethod.SessionResume -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put("session_id", "session-1")
                            put("subscription_id", "sub-1")
                            put("running", false)
                            put("messages", JsonArray(emptyList()))
                            put("pending", JsonArray(emptyList()))
                        },
                    )
                    HermesMethod.CompletePath -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put(
                                "items",
                                JsonArray(
                                    listOf(
                                        buildJsonObject {
                                            put("text", "@file:src/Chat/ChatView.swift")
                                            put("display", "ChatView.swift")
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
            val repository = ChatRepository(
                client = HermesApiClient(server.url("/"), OkHttpClient()),
                cacheDao = RecordingCacheDao(),
                cacheOwnership = ServerCacheOwnership(),
                sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
                hostTransport = transport,
                hostSocketsEnabled = true,
                hostSessionScope = backgroundScope,
            )
            val viewModel = ChatViewModel(
                sessionId = "session-1",
                repository = repository,
            ).also { mainDispatcherRule.trackViewModel(it) }

            viewModel.load()
            awaitUntil { viewModel.state.value.sessionProfile == "default" }
            viewModel.loadComposerConfig()
            awaitUntil { transport.opened == 1 }
            transport.ready(canonical = true)
            awaitUntil {
                val state = viewModel.state.value
                state.hostAttached && state.hostSessionId != null && state.hostSessionProfile != null
            }

            viewModel.searchFilePaths("View")
            awaitUntil { transport.sentOf(HermesMethod.CompletePath) != null }
            val call = transport.sentOf(HermesMethod.CompletePath)!!
            assertEquals("@file:View", call.params["word"]?.jsonPrimitive?.content)
            assertEquals("session-1", call.params["session_id"]?.jsonPrimitive?.content)
            assertEquals("default", call.params["profile"]?.jsonPrimitive?.content)

            awaitUntil {
                viewModel.state.value.filePathMatches.any { it.path == "src/Chat/ChatView.swift" }
            }
            viewModel.recordFileChipReference("src/Chat/ChatView.swift")
            viewModel.updateDraft("read @src/Chat/ChatView.swift now")
            val state = viewModel.state.value
            val catalog = ComposerChipCatalog(skills = state.skillSuggestions, filePaths = state.fileChipPaths)
            val tokens = ComposerChipTokenizer.tokens(state.draft, catalog)
            assertEquals(listOf("@src/Chat/ChatView.swift"), tokens.map { it.source })
            assertEquals("ChatView.swift", tokens.single().label)
            assertEquals(state.draft, ComposerChipTokenizer.sourceText(state.draft, tokens))
        } finally {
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
