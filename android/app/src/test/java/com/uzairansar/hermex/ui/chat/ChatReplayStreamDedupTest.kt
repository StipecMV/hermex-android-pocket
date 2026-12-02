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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CyclicBarrier
import kotlin.concurrent.thread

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
                // The word drain may still be flushing when `isStreaming` flips false, so wait for
                // the content itself; a tail that never arrives still fails the timeout.
                withTimeout(5_000) {
                    viewModel.state.first { state -> state.messages.map { it.content } == expected }
                }
            }
            // The reveal queue paces the last part of the replayed token onto the row with
            // `delay`, which lands on this rule's scheduler rather than on runTest's; pump that
            // scheduler so the row settles before it is sampled (#87 — this used to be a race
            // between the pacing job and `isStreaming` flipping).
            val scheduler = mainDispatcherRule.dispatcher.scheduler
            val settleDeadline = System.currentTimeMillis() + 5_000
            while (
                viewModel.state.value.messages.map { it.content } != expected &&
                System.currentTimeMillis() < settleDeadline
            ) {
                scheduler.advanceTimeBy(100)
                scheduler.runCurrent()
                Thread.sleep(5)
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

    /**
     * #97: the terminal apply and the reveal tick the pacing job had already scheduled both empty
     * the pace buffer, and the old buffer let the tick draw the tail the flush had just drawn
     * ("… And so on And "). Taking the slice out of the buffer is what closes that window.
     */
    @Test
    fun aRevealTickThatRunsAfterTheTerminalFlushDrawsNothing() {
        val buffer = StreamingRevealBuffer()
        val drawn = StringBuilder()
        buffer.append(" And so on")

        // The terminal apply (`flushPendingStreamingAssistant`) draws the whole tail.
        assertTrue(buffer.revealAll { drawn.append(it) })
        assertEquals(" And so on", drawn.toString())
        // The tick the pacing job had already scheduled now runs; nothing is left to draw.
        assertFalse(buffer.revealPaced(cadenceMillis = 48, maximumLagMillis = 1_000) { drawn.append(it) })
        assertEquals(" And so on", drawn.toString())
        assertEquals("", buffer.pendingText())
    }

    /** Whatever order paced ticks and terminal applies interleave in, no character is drawn twice. */
    @Test
    fun pacedTicksAndTerminalFlushesNeverDrawTheSameTextTwice() {
        repeat(200) {
            val buffer = StreamingRevealBuffer()
            val drawn = StringBuilder()
            buffer.append(" And so on")

            buffer.revealPaced(cadenceMillis = 48, maximumLagMillis = 1_000) { drawn.append(it) }
            buffer.revealAll { drawn.append(it) }
            buffer.revealPaced(cadenceMillis = 48, maximumLagMillis = 1_000) { drawn.append(it) }
            buffer.revealAll { drawn.append(it) }

            assertEquals(" And so on", drawn.toString())
        }
    }

    /**
     * The dedup/drain boundary as one loop: the replay token is matched against the row plus the
     * pending pace buffer, and every tick removes what it draws from that same buffer, so the next
     * replay of the token finds the text already in the row — and after 200 replays the row still
     * holds the tail exactly once.
     */
    @Test
    fun everyReplayOfTheTokenDrawsItsNewTailExactlyOnce() {
        val shown = "The report is ready."

        repeat(200) {
            val deduper = StreamingReplayDeduper(isReplayConnection = true)
            val buffer = StreamingRevealBuffer()
            var row = shown

            repeat(3) {
                buffer.append(deduper.assistantToken("ready. And so on", row + buffer.pendingText()))
                buffer.revealPaced(cadenceMillis = 48, maximumLagMillis = 1_000) { row += it }
            }
            buffer.revealAll { row += it }

            assertEquals("$shown And so on", row)
        }
    }

    /**
     * The same boundary across threads, which is how #97 fails in the harness: the SSE collector
     * resumes on the OkHttp reader thread while the pace job ticks on the test thread. The two
     * callers may interleave freely; the row they draw must still be the tail once, in order.
     *
     * The window is narrow, so the race is replayed 2,000 times: against the old snapshot-then-
     * write buffer this fails a few dozen times, with the fix it never does.
     */
    @Test
    fun aTerminalFlushRacingARevealTickNeverDrawsTheTailTwice() {
        repeat(2_000) { iteration ->
            val buffer = StreamingRevealBuffer()
            buffer.append(" And so on")
            val drawn = StringBuffer()
            val gate = CyclicBarrier(2)

            val flush = thread {
                gate.await()
                buffer.revealAll { drawn.append(it) }
            }
            val tick = thread {
                gate.await()
                buffer.revealPaced(cadenceMillis = 48, maximumLagMillis = 1_000) { drawn.append(it) }
            }
            flush.join()
            tick.join()

            assertEquals("iteration $iteration", " And so on", drawn.toString())
        }
    }

    private fun json(body: String): MockResponse =
        MockResponse.Builder()
            .code(200)
            .setHeader("Content-Type", "application/json")
            .body(body)
            .build()
}
