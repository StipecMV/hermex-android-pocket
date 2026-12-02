package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.SseStreamClient
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.data.repository.ChatRepository
import com.uzairansar.hermex.data.repository.RecordingCacheDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * iOS 2.2.0 ebb376bf: attaching to a running stream is a replay, so the text it re-sends is
 * matched against what is already on screen instead of being appended a second time.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatReplayStreamDedupTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun reconnectReplayRestartsMidTokenWithoutDuplicatingTheOverlap() = runTest {
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/api/session" -> json(
                        """
                        {"session":{"session_id":"session-1","title":"Live","is_streaming":true,
                        "active_stream_id":"stream-1",
                        "messages":[{"role":"user","content":"go"},
                        {"role":"assistant","content":"The report is ready."}]}}
                        """.trimIndent(),
                    )
                    "/api/chat/stream" -> MockResponse.Builder()
                        .code(200)
                        .addHeader("Content-Type", "text/event-stream")
                        .body(
                            """
                            event: token
                            data: {"text":"ready. And so on"}

                            event: stream_end
                            data: {}

                            """.trimIndent(),
                        )
                        .build()
                    else -> json("""{}"""")
                }
            }
            server.start()
            val viewModel = ChatViewModel("session-1", repository(server))
                .also { mainDispatcherRule.trackViewModel(it) }

            val expected = listOf("go", "The report is ready. And so on")
            viewModel.load()
            withContext(Dispatchers.Default) {
                withTimeout(5_000) { viewModel.state.first { state -> state.isStreaming } }
                withTimeout(5_000) { viewModel.state.first { state -> !state.isStreaming } }
                // The reveal queue hands the last paced token to the transcript row after the
                // stream itself has ended, so wait for the settled row instead of sampling it
                // the instant `isStreaming` flips (a race that failed this test spuriously, #87).
                runCatching {
                    withTimeout(5_000) {
                        viewModel.state.first { state ->
                            state.messages.map { message -> message.content } == expected
                        }
                    }
                }
            }

            assertEquals(expected, viewModel.state.value.messages.map { it.content })
        } finally {
            server.close()
        }
    }

    private fun repository(server: MockWebServer) = ChatRepository(
        client = HermesApiClient(server.url("/"), OkHttpClient()),
        cacheDao = RecordingCacheDao(),
        cacheOwnership = ServerCacheOwnership(),
        sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
    )

    private fun json(body: String): MockResponse =
        MockResponse.Builder()
            .code(200)
            .setHeader("Content-Type", "application/json")
            .body(body)
            .build()
}
