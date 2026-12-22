package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.network.ApiError
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #551: a Hermes host's pin is `PATCH /api/sessions/{key}` carrying `{"pinned": …, "profile": …}`
 * (iOS `HermesREST.updateSession(.pinned)`), never hermes-webui's `POST /api/session/pin`, which
 * a Hermes host answers 404. The confirmed write mirrors into the offline cache; a refused one
 * leaves the cache alone.
 */
class HermesSessionPinRepositoryTest {

    @Test
    fun `a pin PATCHes the stored key with its profile and mirrors into the cache`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"ok":true,"id":"chat-1"}"""))
            val dao = RecordingCacheDao()
            val repository = repository(server, dao)

            repository.setHermesSessionPinned("work", "chat-1", true)

            val request = server.takeRequest()
            assertEquals("PATCH", request.method)
            assertEquals("/api/sessions/chat-1", request.url.encodedPath)
            assertEquals(null, request.url.queryParameter("profile"))
            val body = Json.parseToJsonElement(request.body?.utf8().orEmpty()).jsonObject
            assertEquals(true, body["pinned"]?.jsonPrimitive?.booleanOrNull)
            assertEquals("work", body["profile"]?.jsonPrimitive?.contentOrNull)
            assertFalse(body.containsKey("session_id"))
            assertFalse(body.containsKey("title"))
            assertEquals(
                listOf(Triple(server.url("/").toString(), "chat-1", true)),
                dao.pinnedUpdates,
            )
        } finally {
            server.close()
        }
    }

    @Test
    fun `an unpin sends the same PATCH with the flag cleared`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"ok":true}"""))
            val dao = RecordingCacheDao()
            val repository = repository(server, dao)

            repository.setHermesSessionPinned("personal", "chat-1", false)

            val request = server.takeRequest()
            assertEquals("PATCH", request.method)
            assertEquals("/api/sessions/chat-1", request.url.encodedPath)
            val body = Json.parseToJsonElement(request.body?.utf8().orEmpty()).jsonObject
            assertEquals(false, body["pinned"]?.jsonPrimitive?.booleanOrNull)
            assertEquals("personal", body["profile"]?.jsonPrimitive?.contentOrNull)
            assertEquals(
                listOf(Triple(server.url("/").toString(), "chat-1", false)),
                dao.pinnedUpdates,
            )
        } finally {
            server.close()
        }
    }

    @Test
    fun `a refused pin surfaces the host error and leaves the cache alone`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                MockResponse.Builder()
                    .code(404)
                    .addHeader("Content-Type", "application/json")
                    .body("""{"error":"not found"}""")
                    .build(),
            )
            val dao = RecordingCacheDao()
            val repository = repository(server, dao)

            val failure = try {
                repository.setHermesSessionPinned("work", "chat-1", true)
                null
            } catch (error: Throwable) {
                error
            }

            assertTrue(failure is ApiError.Http)
            assertEquals(404, (failure as ApiError.Http).statusCode)
            assertTrue(dao.pinnedUpdates.isEmpty())
        } finally {
            server.close()
        }
    }

    private fun repository(server: MockWebServer, dao: RecordingCacheDao) = SessionRepository(
        client = HermesApiClient(server.url("/"), OkHttpClient()),
        cacheDao = dao,
        cacheOwnership = ServerCacheOwnership(),
    )

    private fun json(body: String): MockResponse = MockResponse.Builder()
        .code(200)
        .addHeader("Content-Type", "application/json")
        .body(body)
        .build()
}
