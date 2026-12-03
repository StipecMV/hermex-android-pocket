package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.network.ApiError
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Duplicate is a *copy*, not a fork: `/api/session/duplicate` deep-copies messages and tool
 * calls, carries the usage counters, and leaves the copy a root session, while
 * `/api/session/branch` means "fork a child from here" and dropped all three (#209,
 * iOS `SessionMutator.swift:87-113`).
 */
class SessionDuplicateRepositoryTest {

    private fun repository(server: MockWebServer): SessionRepository = SessionRepository(
        client = HermesApiClient(server.url("/"), OkHttpClient()),
        cacheDao = RecordingCacheDao(),
        cacheOwnership = ServerCacheOwnership(),
    )

    @Test
    fun duplicatePostsOnlyTheSessionIdToTheDuplicateEndpoint() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                json(
                    """
                    {"session":{"session_id":"copy-1","title":"Plan (copy)","message_count":2,
                    "messages":[{"role":"user","content":"hi"},{"role":"assistant","content":"hello"}],
                    "tool_calls":[{"name":"read_file"}],"input_tokens":120,"output_tokens":30,
                    "estimated_cost":0.0042}}
                    """.trimIndent(),
                ),
            )

            val result = repository(server).duplicate("session-1")

            val request = server.takeRequest()
            assertEquals("/api/session/duplicate", request.url.encodedPath)
            assertEquals("POST", request.method)
            // iOS sends `SessionIDRequest` — the session id and nothing else. The server names
            // the copy itself, so a client-side title would be an invented field.
            assertEquals("""{"session_id":"session-1"}""", request.body?.utf8())

            val duplicate = requireNotNull(result.session)
            assertNull(result.errorMessage)
            assertEquals("copy-1", duplicate.sessionId)
            assertEquals("Plan (copy)", duplicate.title)
            assertEquals(2, duplicate.messageCount)
        } finally {
            server.close()
        }
    }

    @Test
    fun duplicateNeedsNoSecondFetchWhenTheResponseCarriesTheSession() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                json(
                    """{"session":{"session_id":"copy-1","title":"Plan (copy)","message_count":1}}""",
                ),
            )

            val result = repository(server).duplicate("session-1")

            val request = server.takeRequest()
            assertEquals("/api/session/duplicate", request.url.encodedPath)
            // Exactly one call: the old `/api/session/branch` + `GET /api/session` pair is gone.
            assertEquals(1, server.requestCount)
            assertNotEquals("/api/session", request.url.encodedPath)
            assertEquals("copy-1", result.session?.sessionId)
        } finally {
            server.close()
        }
    }

    @Test
    fun duplicateWithoutASessionAnswersIosEmptyCopyMessage() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"ok":true}"""))

            val result = repository(server).duplicate("session-1")

            assertNull(result.session)
            assertEquals("The server did not return the duplicated session.", result.errorMessage)
        } finally {
            server.close()
        }
    }

    @Test
    fun refusedDuplicateSurfacesTheServerMessage() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                MockResponse.Builder()
                    .code(400)
                    .addHeader("Content-Type", "application/json")
                    .body("""{"ok":false,"error":"Subagent sessions are view-only and cannot be duplicated."}""")
                    .build(),
            )

            val error = runCatching { repository(server).duplicate("session-1") }.exceptionOrNull()

            assertTrue("a refusal must not be swallowed: $error", error is ApiError.Http)
            assertEquals(400, (error as ApiError.Http).statusCode)
            assertTrue(
                "the server's own reason must reach the user: ${error.message}",
                error.message.orEmpty().contains("Subagent sessions are view-only and cannot be duplicated."),
            )
        } finally {
            server.close()
        }
    }

    private fun json(body: String): MockResponse = MockResponse.Builder()
        .code(200)
        .addHeader("Content-Type", "application/json")
        .body(body)
        .build()
}
