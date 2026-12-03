package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.move.MoveHostReply
import com.uzairansar.hermex.transport.HermesCapabilities
import com.uzairansar.hermex.transport.HermesCalls
import com.uzairansar.hermex.transport.HermesProbeOutcome
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesTransportState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The socket half of a Move's folder write: one `session.workspace.move` frame out, the host's
 * answer or its error back. A socket that cannot carry the frame has to read as
 * [MoveHostReply.Unsent], because that is the only outcome the reconcile treats as "nothing was
 * written" without inventing a refusal.
 */
class HermesSocketMoveCallsTest {

    @Test
    fun `the call carries the Session Workspace Move request the transport built`() = runBlocking {
        val transport = FakeTransport(answer = HermesServerFrame.Response(7, Json.parseToJsonElement("""{"cwd":"/work/app"}""")))
        val request = HermesCalls.workspaceMoveRequest("work", "chat-1", "/work/app")

        val reply = HermesSocketMoveCalls(transport).call(request)

        assertEquals("session.workspace.move", transport.method)
        assertEquals("chat-1", transport.word("session_key"))
        assertEquals("/work/app", transport.word("cwd"))
        assertEquals("work", transport.word("profile"))
        assertTrue(reply is MoveHostReply.Answered)
    }

    @Test
    fun `the host's answer is handed back unparsed`() = runBlocking {
        val result = Json.parseToJsonElement("""{"cwd":"/work/app","branch":"main"}""")
        val transport = FakeTransport(answer = HermesServerFrame.Response(1, result))

        val reply = HermesSocketMoveCalls(transport).call(HermesCalls.workspaceMoveRequest("work", "chat-1", "/work/app"))

        assertEquals(MoveHostReply.Answered(result), reply)
    }

    @Test
    fun `the host's error keeps its code, words and detail`() = runBlocking {
        val error = Json.parseToJsonElement(
            """{"code":4017,"message":"Unknown folder.","data":{"detail":"/work/gone is not a folder"}}""",
        ).jsonObject
        val transport = FakeTransport(answer = HermesServerFrame.Failure(2, error))

        val reply = HermesSocketMoveCalls(transport).call(HermesCalls.workspaceMoveRequest("work", "chat-1", "/work/gone"))

        assertEquals(
            MoveHostReply.Failed(code = 4017, message = "Unknown folder.", detail = "/work/gone is not a folder"),
            reply,
        )
    }

    @Test
    fun `an error with no detail still keeps its code and words`() = runBlocking {
        val error = Json.parseToJsonElement("""{"code":4001,"message":"Busy."}""").jsonObject
        val transport = FakeTransport(answer = HermesServerFrame.Failure(3, error))

        val reply = HermesSocketMoveCalls(transport).call(HermesCalls.workspaceMoveRequest("work", "chat-1", "/work/app"))

        assertEquals(MoveHostReply.Failed(code = 4001, message = "Busy.", detail = null), reply)
    }

    @Test
    fun `a socket that cannot send is unsent, not a refusal`() = runBlocking {
        val transport = FakeTransport(answer = null, writable = false)

        val reply = HermesSocketMoveCalls(transport).call(HermesCalls.workspaceMoveRequest("work", "chat-1", "/work/app"))

        assertEquals(MoveHostReply.Unsent, reply)
    }

    private class FakeTransport(
        private val answer: HermesServerFrame?,
        private val writable: Boolean = true,
    ) : ChatHostTransport {
        var method: String? = null
        var params: JsonObject = JsonObject(emptyMap())

        /** One param's text, without the JSON quoting a primitive keeps. */
        fun word(name: String): String? = (params[name] as? JsonPrimitive)?.content

        override val state: HermesTransportState = HermesTransportState.Ready(replayEpoch = "", canonicalSessions = false)
        override val capabilities: HermesCapabilities = HermesCapabilities.Unknown
        override fun open(listener: ChatHostTransport.Listener) = Unit
        override fun close(reason: String) = Unit
        override fun ping(onResponse: ((HermesServerFrame) -> Unit)?): Long? = null
        override fun probe(deadlineMillis: Long): HermesProbeOutcome = HermesProbeOutcome.NOT_OPEN
        override val lastFrameAtMillis: Long = 0L

        override fun send(
            method: String,
            params: JsonObject,
            onResponse: ((HermesServerFrame) -> Unit)?,
        ): Long? {
            this.method = method
            this.params = params
            if (!writable) return null
            answer?.let { onResponse?.invoke(it) }
            return 1L
        }
    }
}
