package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.core.network.SseStreamClient
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.data.repository.ChatRepository
import com.uzairansar.hermex.data.repository.RecordingCacheDao
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
 * The production path of issue #337: an Ask Hermex selection adds a quote to the composer, the
 * send serializes it ahead of the typed text as a Markdown blockquote, and the quote clears from
 * the state and the persisted draft on send. Fails before the port: selected passages had no
 * composer model and the send went out as the typed text alone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ComposerQuoteWiringTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun askHermexQuoteIsSentAsBlockquoteAndClearedOnSend() = runTest {
        val startRequests = CopyOnWriteArrayList<RecordedRequest>()
        val server = MockWebServer()
        try {
            server.dispatcher = testDispatcher(startRequests)
            server.start()
            val store = InMemoryPendingStateStore()
            val repository = ChatRepository(
                client = HermesApiClient(server.url("/"), OkHttpClient()),
                cacheDao = RecordingCacheDao(),
                cacheOwnership = ServerCacheOwnership(),
                sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
            )
            val viewModel = ChatViewModel("session-abc", repository, pendingStateStore = store)
                .also { mainDispatcherRule.trackViewModel(it) }

            viewModel.updateDraft("What does this mean?")
            viewModel.addSelectedPassage("First line\nSecond line")
            viewModel.addSelectedPassage("Repeated")

            assertEquals(2, viewModel.state.value.quotes.size)
            assertEquals(
                listOf("First line\nSecond line", "Repeated"),
                viewModel.state.value.quotes.map { it.text },
            )
            assertEquals(2, store.state.quotes.size)

            viewModel.send()
            awaitUntil { startRequests.isNotEmpty() }
            awaitUntil { viewModel.state.value.quotes.isEmpty() && viewModel.state.value.draft.isEmpty() }

            val message = HermesJson.parseToJsonElement(startRequests.single().body?.utf8().orEmpty())
                .jsonObject["message"]
                ?.jsonPrimitive
                ?.content
            assertEquals(
                "> First line\n> Second line\n\n> Repeated\n\nWhat does this mean?",
                message,
            )
            assertTrue(store.state.quotes.isEmpty())
            assertEquals("", store.state.draft)
        } finally {
            server.close()
        }
    }

    @Test
    fun quoteOnlyDraftSendsAndRemoveQuoteDropsOneChip() = runTest {
        val startRequests = CopyOnWriteArrayList<RecordedRequest>()
        val server = MockWebServer()
        try {
            server.dispatcher = testDispatcher(startRequests)
            server.start()
            val store = InMemoryPendingStateStore()
            val repository = ChatRepository(
                client = HermesApiClient(server.url("/"), OkHttpClient()),
                cacheDao = RecordingCacheDao(),
                cacheOwnership = ServerCacheOwnership(),
                sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
            )
            val viewModel = ChatViewModel("session-abc", repository, pendingStateStore = store)
                .also { mainDispatcherRule.trackViewModel(it) }

            viewModel.addSelectedPassage("Keep this passage")
            viewModel.addSelectedPassage("Remove this passage")
            val removed = viewModel.state.value.quotes.last()
            viewModel.removeQuote(removed.id)
            assertEquals(listOf("Keep this passage"), viewModel.state.value.quotes.map { it.text })
            assertEquals(1, store.state.quotes.size)

            viewModel.send()
            awaitUntil { startRequests.isNotEmpty() }
            awaitUntil { viewModel.state.value.quotes.isEmpty() }

            val message = HermesJson.parseToJsonElement(startRequests.single().body?.utf8().orEmpty())
                .jsonObject["message"]
                ?.jsonPrimitive
                ?.content
            assertEquals("> Keep this passage", message)
            assertTrue(store.state.quotes.isEmpty())
        } finally {
            server.close()
        }
    }

    private fun testDispatcher(startRequests: CopyOnWriteArrayList<RecordedRequest>) =
        object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/chat/start" -> {
                    startRequests += request
                    json("""{"stream_id":"stream-1"}""")
                }
                "/api/chat/stream" -> MockResponse.Builder()
                    .code(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .body("")
                    .build()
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

    private class InMemoryPendingStateStore(
        @Volatile var state: PersistedChatPendingState = PersistedChatPendingState(),
    ) : ChatPendingStatePersisting {
        override fun load(): PersistedChatPendingState = state

        override fun save(state: PersistedChatPendingState, durable: Boolean) {
            this.state = state
        }

        override fun clear() {
            state = PersistedChatPendingState()
        }
    }
}
