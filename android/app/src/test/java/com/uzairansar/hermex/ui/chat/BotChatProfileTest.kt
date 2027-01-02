package com.uzairansar.hermex.ui.chat

import androidx.lifecycle.viewModelScope
import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.SseStreamClient
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.data.repository.ChatRepository
import com.uzairansar.hermex.data.repository.RecordingCacheDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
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
import java.util.concurrent.CopyOnWriteArrayList

/**
 * #715: a bot chat opened from the Bots roster must read its transcript under the bot's
 * Profile. A Hermes host scopes `GET /api/sessions/{key}/messages` to `?profile=`: reading the
 * chat with the host's active Profile answers `404 {"detail":"Session not found"}`, which the
 * app showed as "Untitled Session / Could Not Load Messages — The server endpoint was not found".
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BotChatProfileTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun botChatLoadsTheTranscriptUnderTheBotsProfile() = runTest {
        val requestedProfiles = CopyOnWriteArrayList<String?>()
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.url.encodedPath
                    return when {
                        path.startsWith("/api/sessions/") && path.endsWith("/messages") -> {
                            val profile = request.url.queryParameter("profile")
                            requestedProfiles.add(profile)
                            if (profile == "udrzbar") {
                                json(
                                    """{"session_id":"local-af9","profile":"udrzbar","messages":[""" +
                                        """{"id":1,"session_id":"local-af9","role":"user","content":"ahoj"}]}""",
                                )
                            } else {
                                MockResponse.Builder()
                                    .code(404)
                                    .body("""{"detail":"Session not found"}""")
                                    .build()
                            }
                        }
                        path == "/api/profiles/active" -> json("""{"current":"default","active":"default"}""")
                        path == "/api/profiles" -> json("""{"profiles":[]}""")
                        path == "/api/models" -> json("""{"models":[]}""")
                        else -> MockResponse.Builder().code(404).body("""{"detail":"No such API endpoint"}""").build()
                    }
                }
            }
            server.start()
            val client = HermesApiClient(
                baseUrl = server.url("/"),
                client = OkHttpClient(),
                isHermesHost = { true },
            )
            val repository = ChatRepository(
                client = client,
                cacheDao = RecordingCacheDao(),
                cacheOwnership = ServerCacheOwnership(),
                sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
                isHermesHost = true,
            )
            val viewModel = ChatViewModel("local-af9", repository, initialProfile = "udrzbar")
                .also { mainDispatcherRule.trackViewModel(it) }

            viewModel.load()
            val state = withContext(Dispatchers.Default) {
                withTimeout(5_000) { viewModel.state.first { !it.isLoading && it.messages.isNotEmpty() } }
            }

            assertFalse(state.transcriptLoadFailed)
            assertEquals("udrzbar", state.sessionProfile)
            assertEquals("ahoj", state.messages.single().displayText)
            assertTrue("expected the bot's profile in $requestedProfiles", requestedProfiles.contains("udrzbar"))
            assertFalse("the active profile must not be asked", requestedProfiles.contains("default"))
            viewModel.viewModelScope.cancel()
        } finally {
            server.close()
        }
    }

    private fun json(body: String): MockResponse =
        MockResponse.Builder()
            .code(200)
            .setHeader("Content-Type", "application/json")
            .body(body)
            .build()
}
