package com.uzairansar.hermex.move

import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesMethod
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The production writes behind the reconcile: the title and the pin are the host's
 * `PATCH /api/sessions/{key}` (iOS `HermesREST.updateSession`), and the folder is the merged
 * `session.workspace.move` RPC (#144). Each refusal has to arrive as the [MoveWriteFailure] the
 * reconcile maps: 4017 is the missing folder, a 404 is a missing session, and a timeout or a socket
 * that never sent is settled by a re-read rather than reported.
 */
class MoveToHermesWritesTest {

    @Test
    fun `a title is a fenced PATCH on the stored key, with its profile and no session id`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"id":"chat-1","title":"Old","runtime_revision":4,"runtime_generation":2}"""))
            server.enqueue(json("""{"id":"chat-1","title":"Plan"}"""))
            val writes = writes(server)

            writes.setTitle("work", "chat-1", "Plan")

            val read = server.takeRequest()
            assertEquals("GET", read.method)
            assertEquals("/api/sessions/chat-1", read.url.encodedPath)
            assertEquals("work", read.url.queryParameter("profile"))
            val request = server.takeRequest()
            assertEquals("PATCH", request.method)
            assertEquals("/api/sessions/chat-1", request.url.encodedPath)
            assertEquals(null, request.url.queryParameter("profile"))
            val body = Json.parseToJsonElement(request.body?.utf8().orEmpty()).jsonObject
            assertEquals("Plan", body["title"]?.jsonPrimitive?.content)
            assertEquals("work", body["profile"]?.jsonPrimitive?.content)
            assertEquals(4, body["expected_revision"]?.jsonPrimitive?.content?.toIntOrNull())
            assertEquals(2, body["expected_generation"]?.jsonPrimitive?.content?.toIntOrNull())
            assertTrue(body["request_id"]?.jsonPrimitive?.content?.isNotBlank() == true)
            assertFalse(body.containsKey("session_id"))
            assertFalse(body.containsKey("pinned"))
        } finally {
            server.close()
        }
    }

    @Test
    fun `a pin reads the fence first and PATCHes only the flag, the profile and the fence`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"id":"chat-1","runtime_revision":3}"""))
            server.enqueue(json("""{"ok":true}"""))
            val writes = writes(server)

            writes.setPinned("work", "chat-1", true)

            server.takeRequest()
            val request = server.takeRequest()
            assertEquals("PATCH", request.method)
            val body = Json.parseToJsonElement(request.body?.utf8().orEmpty()).jsonObject
            assertEquals(true, body["pinned"]?.jsonPrimitive?.content?.toBoolean())
            assertEquals("work", body["profile"]?.jsonPrimitive?.content)
            assertEquals(3, body["expected_revision"]?.jsonPrimitive?.content?.toIntOrNull())
            assertTrue(body["request_id"]?.jsonPrimitive?.content?.isNotBlank() == true)
            assertFalse(body.containsKey("title"))
        } finally {
            server.close()
        }
    }

    @Test
    fun `a title already in use keeps the host's own words`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"id":"chat-1","runtime_revision":1}"""))
            server.enqueue(
                MockResponse.Builder()
                    .code(400)
                    .addHeader("Content-Type", "application/json")
                    .body("""{"detail":"That title is already in use."}""")
                    .build(),
            )
            val writes = writes(server)

            val refusal = refusal { writes.setTitle("work", "chat-1", "Chat") }

            assertTrue(refusal is MoveWriteFailure.Refused)
            refusal as MoveWriteFailure.Refused
            assertEquals(400, refusal.code)
            assertEquals("That title is already in use.", refusal.reason)
        } finally {
            server.close()
        }
    }

    @Test
    fun `a 404 is a refusal the reconcile reports as missing`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"id":"chat-1","runtime_revision":1}"""))
            server.enqueue(MockResponse.Builder().code(404).body("""{"error":"not found"}""").build())
            val writes = writes(server)

            val refusal = refusal { writes.setPinned("work", "chat-1", true) }

            assertEquals(404, (refusal as MoveWriteFailure.Refused).code)
        } finally {
            server.close()
        }
    }

    @Test
    fun `a 409 is superseded and a 503 is unavailable`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"id":"chat-1","runtime_revision":1}"""))
            server.enqueue(MockResponse.Builder().code(409).body("""{"error":"stale"}""").build())
            server.enqueue(json("""{"id":"chat-1","runtime_revision":1}"""))
            server.enqueue(MockResponse.Builder().code(503).body("").build())
            val writes = writes(server)

            assertTrue(refusal { writes.setTitle("work", "chat-1", "Chat") } is MoveWriteFailure.Superseded)
            assertTrue(refusal { writes.setTitle("work", "chat-1", "Chat") } is MoveWriteFailure.Unavailable)
        } finally {
            server.close()
        }
    }

    @Test
    fun `a 409 session_busy refusal is still superseded`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"id":"chat-1","runtime_revision":1}"""))
            server.enqueue(
                MockResponse.Builder()
                    .code(409)
                    .addHeader("Content-Type", "application/json")
                    .body("""{"detail":"session_busy"}""")
                    .build(),
            )
            val writes = writes(server)

            assertTrue(refusal { writes.setTitle("work", "chat-1", "Chat") } is MoveWriteFailure.Superseded)
        } finally {
            server.close()
        }
    }

    @Test
    fun `a lost connection is unavailable, never a refusal`() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            val writes = writes(server)
            server.close()

            assertTrue(refusal { writes.setTitle("work", "chat-1", "Chat") } is MoveWriteFailure.Unavailable)
        } finally {
            server.close()
        }
    }

    @Test
    fun `a folder move is session workspace move with its key, folder and profile`() = runBlocking {
        val calls = FakeCalls { MoveHostReply.Answered(buildJsonObject { put("cwd", "/work/app") }) }

        writes(hostCalls = calls).moveToFolder("work", "chat-1", "/work/app")

        assertEquals(1, calls.requests.size)
        val request = calls.requests.single()
        assertEquals(HermesMethod.SessionWorkspaceMove, request.method)
        assertEquals("chat-1", request.params["session_key"]?.jsonPrimitive?.content)
        assertEquals("/work/app", request.params["cwd"]?.jsonPrimitive?.content)
        assertEquals("work", request.params["profile"]?.jsonPrimitive?.content)
        assertFalse(request.params.containsKey("session_id"))
    }

    @Test
    fun `a bare answer object still counts as a move that landed`() = runBlocking {
        val calls = FakeCalls { MoveHostReply.Answered(buildJsonObject { }) }

        writes(hostCalls = calls).moveToFolder("work", "chat-1", "/work/app")

        assertEquals(1, calls.requests.size)
    }

    @Test
    fun `a folder the host does not have is 4017, whatever it said`() = runBlocking {
        val calls = FakeCalls { MoveHostReply.Failed(code = 4017, message = "Unknown folder.") }

        val refusal = refusal { writes(hostCalls = calls).moveToFolder("work", "chat-1", "/nope") }

        refusal as MoveWriteFailure.Refused
        assertEquals(4017, refusal.code)
        assertEquals("Unknown folder.", refusal.reason)
    }

    @Test
    fun `another host code keeps the host's words`() = runBlocking {
        val calls = FakeCalls { MoveHostReply.Failed(code = 4007, message = "No such session.") }

        val refusal = refusal { writes(hostCalls = calls).moveToFolder("work", "chat-1", "/work/app") }

        assertEquals(4007, (refusal as MoveWriteFailure.Refused).code)
        assertEquals("No such session.", refusal.reason)
    }

    @Test
    fun `a host error with no code is still a refusal in its own words`() = runBlocking {
        val calls = FakeCalls { MoveHostReply.Failed(code = null, message = "The folder is not a git repository.") }

        val refusal = refusal { writes(hostCalls = calls).moveToFolder("work", "chat-1", "/work/app") }

        refusal as MoveWriteFailure.Refused
        assertEquals(MoveWriteFailure.Refused.NO_CODE, refusal.code)
        assertEquals("The folder is not a git repository.", refusal.reason)
    }

    @Test
    fun `a socket that sent nothing is unavailable, not a refusal`() = runBlocking {
        val calls = FakeCalls { MoveHostReply.Unsent }

        val refusal = refusal { writes(hostCalls = calls).moveToFolder("work", "chat-1", "/work/app") }

        assertTrue(refusal is MoveWriteFailure.Unavailable)
        assertEquals(1, calls.requests.size)
    }

    @Test
    fun `a blank folder is refused before a frame is written`() = runBlocking {
        val calls = FakeCalls { MoveHostReply.Answered(null) }

        val refusal = refusal { writes(hostCalls = calls).moveToFolder("work", "chat-1", "   ") }

        assertEquals(MoveWriteFailure.Refused.NO_CODE, (refusal as MoveWriteFailure.Refused).code)
        assertEquals(0, calls.requests.size)
    }

    private fun writes(
        server: MockWebServer? = null,
        hostCalls: MoveHostCalls = FakeCalls { MoveHostReply.Answered(null) },
    ): HermesApiMoveWrites {
        val base = server?.url("/") ?: okhttp3.HttpUrl.Builder().scheme("http").host("127.0.0.1").port(1).build()
        return HermesApiMoveWrites(HermesApiClient(base, OkHttpClient()), hostCalls)
    }

    private suspend fun refusal(block: suspend () -> Unit): MoveWriteFailure =
        try {
            block()
            throw AssertionError("expected a MoveWriteFailure")
        } catch (failure: MoveWriteFailure) {
            failure
        }

    private fun json(body: String): MockResponse = MockResponse.Builder()
        .code(200)
        .addHeader("Content-Type", "application/json")
        .body(body)
        .build()

    private class FakeCalls(
        private val answer: (HermesHostRequest) -> MoveHostReply,
    ) : MoveHostCalls {
        val requests = mutableListOf<HermesHostRequest>()

        override suspend fun call(request: HermesHostRequest): MoveHostReply {
            requests += request
            return answer(request)
        }
    }
}
