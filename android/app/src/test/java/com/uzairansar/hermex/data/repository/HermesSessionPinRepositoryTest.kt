package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.network.ApiError
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #551: a Hermes host's pin is `PATCH /api/sessions/{key}` carrying `{"pinned": …, "profile": …}`
 * (iOS `HermesREST.updateSession(.pinned)`), never hermes-webui's `POST /api/session/pin`, which
 * a Hermes host answers 404. #558: the host commits the write only under its fence — `request_id`
 * and the row's `runtime_revision` (`expected_generation` when the row has one), so hermes-agent
 * 1.0.6 refuses a pin as `409 client_upgrade_required` without it. The confirmed write mirrors into the
 * offline cache; a refused one leaves the cache alone.
 */
class HermesSessionPinRepositoryTest {

    @Test
    fun `a pin reads the row's fence and PATCHes the stored key with its profile`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"id":"chat-1","title":"Plan","runtime_revision":4,"runtime_generation":1}"""))
            server.enqueue(json("""{"ok":true,"id":"chat-1"}"""))
            val dao = RecordingCacheDao()
            val repository = repository(server, dao)

            repository.setHermesSessionPinned("work", "chat-1", true)

            val read = server.takeRequest()
            assertEquals("GET", read.method)
            assertEquals("/api/sessions/chat-1", read.url.encodedPath)
            assertEquals("work", read.url.queryParameter("profile"))

            val request = server.takeRequest()
            assertEquals("PATCH", request.method)
            assertEquals("/api/sessions/chat-1", request.url.encodedPath)
            assertEquals(null, request.url.queryParameter("profile"))
            val body = Json.parseToJsonElement(request.body?.utf8().orEmpty()).jsonObject
            assertEquals(true, body["pinned"]?.jsonPrimitive?.booleanOrNull)
            assertEquals("work", body["profile"]?.jsonPrimitive?.contentOrNull)
            assertTrue(UUID_PATTERN.matches(body["request_id"]?.jsonPrimitive?.contentOrNull.orEmpty()))
            assertEquals(4, body["expected_revision"]?.jsonPrimitive?.intOrNull)
            assertEquals(1, body["expected_generation"]?.jsonPrimitive?.intOrNull)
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
    fun `an unpin sends the same fenced PATCH with the flag cleared`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"id":"chat-1","runtime_revision":5}"""))
            server.enqueue(json("""{"ok":true}"""))
            val dao = RecordingCacheDao()
            val repository = repository(server, dao)

            repository.setHermesSessionPinned("personal", "chat-1", false)

            server.takeRequest()
            val request = server.takeRequest()
            assertEquals("PATCH", request.method)
            assertEquals("/api/sessions/chat-1", request.url.encodedPath)
            val body = Json.parseToJsonElement(request.body?.utf8().orEmpty()).jsonObject
            assertEquals(false, body["pinned"]?.jsonPrimitive?.booleanOrNull)
            assertEquals("personal", body["profile"]?.jsonPrimitive?.contentOrNull)
            assertEquals(5, body["expected_revision"]?.jsonPrimitive?.intOrNull)
            assertNotNull(body["request_id"]?.jsonPrimitive?.contentOrNull)
            assertFalse(body.containsKey("expected_generation"))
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
            server.enqueue(json("""{"id":"chat-1","runtime_revision":2}"""))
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
            val patch = server.takeRequest()
            assertEquals("GET", patch.method)
            val request = server.takeRequest().body?.utf8().orEmpty()
            assertEquals(2, Json.parseToJsonElement(request).jsonObject["expected_revision"]?.jsonPrimitive?.intOrNull)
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

    private companion object {
        val UUID_PATTERN = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    }
}
