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
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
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
 * The production `/btw` path in a Hermes session (iOS `askHermesBtw` /
 * `HermesBtwPanel.swift`, #336): `/btw` asks `prompt.btw`, opens the side panel on the wait,
 * and never writes a transcript message. Fails before the port: the old path appended a
 * `**BTW** …` assistant row and never wrote `prompt.btw`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HermesBtwPanelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun btwInAHermesSessionOpensTheSidePanelInsteadOfATranscriptMessage() = runTest {
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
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
                            put("revision", 1)
                            put("execution_generation", 1)
                            put("messages", JsonArray(emptyList()))
                            put("pending", JsonArray(emptyList()))
                        },
                    )
                    HermesMethod.PromptBtw -> HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject { put("task_id", "btw_1") },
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
            val viewModel = ChatViewModel("session-1", repository)
                .also { mainDispatcherRule.trackViewModel(it) }

            viewModel.load()
            awaitUntil { viewModel.state.value.sessionProfile == "default" }
            viewModel.loadComposerConfig()
            awaitUntil { transport.opened == 1 }
            transport.ready(canonical = true)
            awaitUntil { viewModel.state.value.hostSessionId == "session-1" }

            viewModel.updateDraft("/btw What changed?")
            viewModel.send()
            awaitUntil { transport.sentOf(HermesMethod.PromptBtw) != null }
            awaitUntil { viewModel.state.value.btw?.taskId == "btw_1" }

            val sent = transport.sentOf(HermesMethod.PromptBtw)!!
            assertEquals("session-1", sent.params["session_id"]?.jsonPrimitive?.contentOrNull)
            assertEquals("What changed?", sent.params["text"]?.jsonPrimitive?.contentOrNull)
            assertTrue("no transcript row for /btw", viewModel.state.value.messages.isEmpty())
            assertEquals("What changed?", viewModel.state.value.btw?.question)
            assertEquals(HermesBtwState.Waiting, viewModel.state.value.btw?.state)
            assertEquals("", viewModel.state.value.draft)

            transport.event(
                "btw.complete",
                buildJsonObject {
                    put("task_id", "btw_1")
                    put("text", "It is a snapshot answer.")
                },
            )
            awaitUntil { viewModel.state.value.btw?.state is HermesBtwState.Answered }
            assertEquals(
                "It is a snapshot answer.",
                (viewModel.state.value.btw?.state as HermesBtwState.Answered).text,
            )
            assertTrue("still no transcript row after the answer", viewModel.state.value.messages.isEmpty())

            viewModel.closeBtw()
            assertNull(viewModel.state.value.btw)
            transport.event(
                "btw.complete",
                buildJsonObject {
                    put("task_id", "btw_1")
                    put("text", "Late answer")
                },
            )
            mainDispatcherRule.dispatcher.scheduler.runCurrent()
            assertNull("a closed panel ignores a late answer", viewModel.state.value.btw)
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
