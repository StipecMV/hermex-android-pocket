package com.uzairansar.hermex.core.network

import com.uzairansar.hermex.transport.HermesSessionRefusal
import com.uzairansar.hermex.transport.HermesSessionRevision
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #558: a Hermes host (`hermes-agent` 1.0.6) commits `PATCH /api/sessions/{key}` only when the
 * body carries the session fence — `request_id` minted for this attempt and the row's
 * `runtime_revision` (plus `runtime_generation` when the row has one). Without it the host
 * answers `409 client_upgrade_required: this app is out of sync (different versions) with the
 * Hermes backend`, and a stale revision answers `409 revision_conflict`. Pin, unread, title and
 * archived all ride the one fenced route.
 */
class HermesSessionPatchFenceTest {

    @Test
    fun `a pin with the row's revision sends the fence and reads nothing first`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"ok":true}"""))
            val client = client(server)

            client.setHostSessionPinned("work", "chat-1", true, HermesSessionRevision(7, 3))

            val patch = server.takeRequest()
            assertEquals("PATCH", patch.method)
            assertEquals("/api/sessions/chat-1", patch.url.encodedPath)
            val body = body(patch.body?.utf8().orEmpty())
            assertEquals(true, body["pinned"]?.jsonPrimitive?.content?.toBoolean())
            assertEquals("work", body["profile"]?.jsonPrimitive?.content)
            assertEquals(7, body["expected_revision"]?.jsonPrimitive?.intOrNull)
            assertEquals(3, body["expected_generation"]?.jsonPrimitive?.intOrNull)
            assertTrue("request_id must be a minted id", UUID_PATTERN.matches(body["request_id"]?.jsonPrimitive?.content.orEmpty()))
            assertFalse(body.containsKey("session_id"))
            assertEquals(1, server.requestCount)
        } finally {
            server.close()
        }
    }

    @Test
    fun `a pin without a known revision reads the row's runtime_revision and fences its PATCH`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"id":"chat-1","title":"Plan","runtime_revision":4,"runtime_generation":2}"""))
            server.enqueue(json("""{"ok":true}"""))
            val client = client(server)

            client.setHostSessionPinned("work", "chat-1", true)

            val read = server.takeRequest()
            assertEquals("GET", read.method)
            assertEquals("/api/sessions/chat-1", read.url.encodedPath)
            assertEquals("work", read.url.queryParameter("profile"))

            val patch = server.takeRequest()
            assertEquals("PATCH", patch.method)
            val body = body(patch.body?.utf8().orEmpty())
            assertEquals(4, body["expected_revision"]?.jsonPrimitive?.intOrNull)
            assertEquals(2, body["expected_generation"]?.jsonPrimitive?.intOrNull)
            assertTrue(UUID_PATTERN.matches(body["request_id"]?.jsonPrimitive?.content.orEmpty()))
        } finally {
            server.close()
        }
    }

    @Test
    fun `a legacy row with no revision gets the plain body it always did`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"id":"chat-1","title":"Plan"}"""))
            server.enqueue(json("""{"ok":true}"""))
            val client = client(server)

            client.setHostSessionPinned("work", "chat-1", true)

            server.takeRequest()
            val patch = server.takeRequest()
            val body = body(patch.body?.utf8().orEmpty())
            assertEquals(true, body["pinned"]?.jsonPrimitive?.content?.toBoolean())
            assertEquals("work", body["profile"]?.jsonPrimitive?.content)
            assertFalse(body.containsKey("request_id"))
            assertFalse(body.containsKey("expected_revision"))
            assertFalse(body.containsKey("expected_generation"))
        } finally {
            server.close()
        }
    }

    @Test
    fun `unread, title and archived writes carry the same fence`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            repeat(3) { server.enqueue(json("""{"ok":true}""")) }
            val client = client(server)

            client.setHostSessionUnread("work", "chat-1", true, HermesSessionRevision(9))
            client.setHostSessionTitle("work", "chat-1", "Plan", HermesSessionRevision(10, 0))
            client.setHostSessionArchived("work", "chat-1", true, HermesSessionRevision(11))

            val unread = body(server.takeRequest().body?.utf8().orEmpty())
            assertEquals(true, unread["unread"]?.jsonPrimitive?.content?.toBoolean())
            assertEquals("work", unread["profile"]?.jsonPrimitive?.content)
            assertEquals(9, unread["expected_revision"]?.jsonPrimitive?.intOrNull)
            assertTrue(UUID_PATTERN.matches(unread["request_id"]?.jsonPrimitive?.content.orEmpty()))
            assertFalse(unread.containsKey("expected_generation"))

            val title = body(server.takeRequest().body?.utf8().orEmpty())
            assertEquals("Plan", title["title"]?.jsonPrimitive?.content)
            assertEquals(10, title["expected_revision"]?.jsonPrimitive?.intOrNull)
            assertEquals(0, title["expected_generation"]?.jsonPrimitive?.intOrNull)
            assertTrue(UUID_PATTERN.matches(title["request_id"]?.jsonPrimitive?.content.orEmpty()))

            val archived = body(server.takeRequest().body?.utf8().orEmpty())
            assertEquals(true, archived["archived"]?.jsonPrimitive?.content?.toBoolean())
            assertEquals("work", archived["profile"]?.jsonPrimitive?.content)
            assertEquals(11, archived["expected_revision"]?.jsonPrimitive?.intOrNull)
            assertTrue(UUID_PATTERN.matches(archived["request_id"]?.jsonPrimitive?.content.orEmpty()))
        } finally {
            server.close()
        }
    }

    @Test
    fun `each attempt mints a fresh request_id`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            repeat(2) { server.enqueue(json("""{"ok":true}""")) }
            val client = client(server)

            client.setHostSessionPinned("work", "chat-1", true, HermesSessionRevision(1))
            client.setHostSessionPinned("work", "chat-1", false, HermesSessionRevision(2))

            val first = body(server.takeRequest().body?.utf8().orEmpty())["request_id"]?.jsonPrimitive?.content
            val second = body(server.takeRequest().body?.utf8().orEmpty())["request_id"]?.jsonPrimitive?.content
            assertNotNull(first)
            assertNotEquals(first, second)
        } finally {
            server.close()
        }
    }

    @Test
    fun `a 409 client_upgrade_required is the update-required refusal`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                json(
                    """{"detail":"client_upgrade_required: this app is out of sync (different versions) with the Hermes backend"}""",
                    code = 409,
                ),
            )
            val client = client(server)

            val failure = refusal { client.setHostSessionPinned("work", "chat-1", true, HermesSessionRevision(1)) }

            assertTrue(failure is ApiError.SessionWriteRefused)
            failure as ApiError.SessionWriteRefused
            assertEquals(409, failure.statusCode)
            assertEquals(HermesSessionRefusal.UpdateRequired, failure.refusal)
            assertEquals("Update the host or the app to make this change.", failure.message)
        } finally {
            server.close()
        }
    }

    @Test
    fun `a 409 session_busy is the busy refusal and is not retried`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"detail":"session_busy"}""", code = 409))
            val client = client(server)

            val failure = refusal { client.setHostSessionPinned("work", "chat-1", true, HermesSessionRevision(1)) }

            failure as ApiError.SessionWriteRefused
            assertEquals(HermesSessionRefusal.Busy, failure.refusal)
            assertEquals("This chat is still responding. Try again when it finishes.", failure.message)
            assertEquals(1, server.requestCount)
        } finally {
            server.close()
        }
    }

    @Test
    fun `a 409 revision_conflict re-reads the row and retries once under a fresh request id`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"detail":"revision_conflict"}""", code = 409))
            server.enqueue(json("""{"id":"chat-1","runtime_revision":5}"""))
            server.enqueue(json("""{"ok":true}"""))
            val client = client(server)

            client.setHostSessionPinned("work", "chat-1", true, HermesSessionRevision(1))

            val firstPatch = server.takeRequest()
            val firstBody = body(firstPatch.body?.utf8().orEmpty())
            assertEquals("PATCH", firstPatch.method)
            assertEquals(1, firstBody["expected_revision"]?.jsonPrimitive?.intOrNull)

            val read = server.takeRequest()
            assertEquals("GET", read.method)
            assertEquals("/api/sessions/chat-1", read.url.encodedPath)

            val secondPatch = server.takeRequest()
            val secondBody = body(secondPatch.body?.utf8().orEmpty())
            assertEquals("PATCH", secondPatch.method)
            assertEquals(5, secondBody["expected_revision"]?.jsonPrimitive?.intOrNull)
            assertEquals(true, secondBody["pinned"]?.jsonPrimitive?.content?.toBoolean())
            assertNotEquals(
                firstBody["request_id"]?.jsonPrimitive?.content,
                secondBody["request_id"]?.jsonPrimitive?.content,
            )
            assertTrue(UUID_PATTERN.matches(secondBody["request_id"]?.jsonPrimitive?.content.orEmpty()))
        } finally {
            server.close()
        }
    }

    @Test
    fun `a conflict that outlasts the retry surfaces the changed copy`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"detail":"revision_conflict"}""", code = 409))
            server.enqueue(json("""{"id":"chat-1","runtime_revision":5}"""))
            server.enqueue(json("""{"detail":"revision_conflict"}""", code = 409))
            val client = client(server)

            val failure = refusal { client.setHostSessionTitle("work", "chat-1", "Plan", HermesSessionRevision(1)) }

            failure as ApiError.SessionWriteRefused
            assertEquals(HermesSessionRefusal.Changed, failure.refusal)
            assertEquals("This chat changed while you were editing it. Reload and try again.", failure.message)
            assertEquals(3, server.requestCount)
        } finally {
            server.close()
        }
    }

    @Test
    fun `an unmapped 409 stays the host's own HTTP error`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"detail":"agent_runtime_stale"}""", code = 409))
            val client = client(server)

            val failure = refusal { client.setHostSessionPinned("work", "chat-1", true, HermesSessionRevision(1)) }

            assertTrue(failure is ApiError.Http)
            assertFalse(failure is ApiError.SessionWriteRefused)
            assertEquals(409, (failure as ApiError.Http).statusCode)
        } finally {
            server.close()
        }
    }

    private fun client(server: MockWebServer) = HermesApiClient(server.url("/"), OkHttpClient())

    private suspend fun refusal(block: suspend () -> Unit): Throwable = try {
        block()
        throw AssertionError("expected a refusal")
    } catch (error: AssertionError) {
        throw error
    } catch (error: Throwable) {
        error
    }

    private fun body(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private fun json(body: String, code: Int = 200): MockResponse = MockResponse.Builder()
        .code(code)
        .addHeader("Content-Type", "application/json")
        .body(body)
        .build()

    private companion object {
        val UUID_PATTERN = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    }
}
