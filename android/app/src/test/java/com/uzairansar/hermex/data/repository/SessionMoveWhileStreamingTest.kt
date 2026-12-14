package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.network.ApiError
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #210, mirroring iOS `SessionMutator.move` (`SessionMutator.swift:71-85`): only a 503 that
 * carries the host's JSON error payload is the streaming refusal; any other 503 keeps the
 * generic connectivity copy.
 */
class SessionMoveWhileStreamingTest {
    @Test
    fun a503WithTheHostsErrorPayloadShowsTheStreamingCopy() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                MockResponse.Builder()
                    .code(503)
                    .addHeader("Content-Type", "application/json")
                    .body("""{"error":"session is still streaming"}""")
                    .build(),
            )

            val error = runCatching { repository(server).move("session-1", "project-1") }.exceptionOrNull()

            assertTrue(error is SessionMoveWhileStreaming)
            assertEquals(
                "This session is still responding, so it can't be moved yet. Try again when it finishes.",
                error?.message,
            )
        } finally {
            server.close()
        }
    }

    @Test
    fun a503WithAnEmptyBodyKeepsTheGenericCopy() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(MockResponse.Builder().code(503).body("").build())

            val error = runCatching { repository(server).move("session-1", "project-1") }.exceptionOrNull()

            assertTrue(error is ApiError.Http)
            val http = error as ApiError.Http
            assertEquals(503, http.statusCode)
            assertNull(http.serverMessage)
            assertEquals(
                "Could not connect to the server. Check that it is running and your network connection is available.",
                http.message,
            )
        } finally {
            server.close()
        }
    }

    @Test
    fun aProxy503WithANonJsonBodyKeepsTheGenericCopy() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                MockResponse.Builder()
                    .code(503)
                    .addHeader("Content-Type", "text/html")
                    .body("<html><body>503 Service Unavailable</body></html>")
                    .build(),
            )

            val error = runCatching { repository(server).move("session-1", "project-1") }.exceptionOrNull()

            assertTrue(error is ApiError.Http)
            assertNull((error as ApiError.Http).serverMessage)
        } finally {
            server.close()
        }
    }

    @Test
    fun a503JsonPayloadWithoutWordsKeepsTheGenericCopy() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            // iOS `APIError.serverErrorMessage` trims and treats a blank field as no message.
            server.enqueue(
                MockResponse.Builder()
                    .code(503)
                    .addHeader("Content-Type", "application/json")
                    .body("""{"ok":false,"error":"   ","message":null}""")
                    .build(),
            )

            val error = runCatching { repository(server).move("session-1", "project-1") }.exceptionOrNull()

            assertTrue(error is ApiError.Http)
            assertNull((error as ApiError.Http).serverMessage)
        } finally {
            server.close()
        }
    }

    private fun repository(server: MockWebServer) = SessionRepository(
        client = HermesApiClient(server.url("/"), OkHttpClient()),
        cacheDao = RecordingCacheDao(),
        cacheOwnership = ServerCacheOwnership(),
    )
}
