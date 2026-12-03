package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.transport.HermesCapabilities
import com.uzairansar.hermex.transport.HermesProfileCalls
import com.uzairansar.hermex.transport.HermesProfileChanges
import com.uzairansar.hermex.transport.HermesProbeOutcome
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesTransportState
import com.uzairansar.hermex.ui.bots.BotProfileReply
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The persona editor's socket: nothing is written before `gateway.ready`, one dial carries every
 * call the editor makes, and a socket that never got there reads as a refusal — never as a save.
 */
class HostProfileSessionTest {

    @Test
    fun `the describe waits for the handshake and carries the profile name`() = runBlocking {
        val transport = FakeTransport(reportOnOpen = { it.onState(READY) })
        val session = HostProfileSession(transport)

        val reply = session.call(HermesProfileCalls.describeRequest("review"))

        assertEquals(1, transport.opened)
        assertEquals("profiles.describe", transport.method)
        assertEquals("review", transport.word("name"))
        assertEquals(BotProfileReply.Answered(transport.answer.result), reply)
    }

    @Test
    fun `a save writes profiles configure over the same socket`() = runBlocking {
        val transport = FakeTransport(reportOnOpen = { it.onState(READY) })
        val session = HostProfileSession(transport)

        session.call(HermesProfileCalls.describeRequest("review"))
        session.call(
            HermesProfileCalls.configureRequest(
                HermesProfileChanges(name = "review", soul = "be terse"),
            ),
        )

        // A ws-ticket is single-use: the second call must ride the socket the first dialled.
        assertEquals(1, transport.opened)
        assertEquals("profiles.configure", transport.method)
        assertEquals("be terse", transport.word("soul"))
    }

    @Test
    fun `a socket that never becomes ready is a refusal and writes nothing`() = runBlocking {
        val transport = FakeTransport()
        val session = HostProfileSession(transport, readyTimeoutMillis = 40)

        val reply = session.call(HermesProfileCalls.describeRequest("review"))

        assertTrue(reply is BotProfileReply.Refused)
        assertEquals(0, transport.sent)
        assertEquals(1, transport.closed)
    }

    @Test
    fun `a socket failure keeps the host's own words`() = runBlocking {
        val transport = FakeTransport(reportOnOpen = { it.onFailure("The server did not hand out a socket ticket.") })
        val session = HostProfileSession(transport)

        val reply = session.call(HermesProfileCalls.describeRequest("review"))

        assertEquals(
            BotProfileReply.Refused("The server did not hand out a socket ticket."),
            reply,
        )
        assertEquals(0, transport.sent)
    }

    @Test
    fun `a disconnect before ready refuses instead of waiting out the timeout`() = runBlocking {
        val transport = FakeTransport(reportOnOpen = { it.onState(HermesTransportState.Disconnected) })
        val session = HostProfileSession(transport)

        val reply = session.call(HermesProfileCalls.describeRequest("review"))

        assertEquals(BotProfileReply.Refused("Not connected to the host."), reply)
        assertEquals(0, transport.sent)
    }

    @Test
    fun `a closed editor refuses and closes its socket`() = runBlocking {
        val transport = FakeTransport(reportOnOpen = { it.onState(READY) })
        val session = HostProfileSession(transport)

        session.call(HermesProfileCalls.describeRequest("review"))
        session.close()
        val transport2 = FakeTransport(reportOnOpen = { it.onState(READY) })
        val afterClose = HostProfileSession(transport2).also { it.close() }
            .call(HermesProfileCalls.describeRequest("review"))

        assertEquals(1, transport.closed)
        assertTrue(afterClose is BotProfileReply.Refused)
        assertEquals(0, transport2.opened)
    }

    private class FakeTransport(
        private val reportOnOpen: ((ChatHostTransport.Listener) -> Unit)? = null,
    ) : ChatHostTransport {
        var opened: Int = 0
        var closed: Int = 0
        var sent: Int = 0
        var method: String? = null
        var params: JsonObject = JsonObject(emptyMap())
        val answer: HermesServerFrame.Response =
            HermesServerFrame.Response(1, Json.parseToJsonElement("""{"name":"review","soul":""}"""))

        fun word(name: String): String? = (params[name] as? JsonPrimitive)?.content

        override val state: HermesTransportState = HermesTransportState.Disconnected
        override val capabilities: HermesCapabilities = HermesCapabilities.Unknown

        override fun open(listener: ChatHostTransport.Listener) {
            opened += 1
            reportOnOpen?.invoke(listener)
        }

        override fun close(reason: String) {
            closed += 1
        }

        override fun ping(onResponse: ((HermesServerFrame) -> Unit)?): Long? = null

        override fun probe(deadlineMillis: Long): HermesProbeOutcome = HermesProbeOutcome.NOT_OPEN

        override val lastFrameAtMillis: Long = 0L

        override fun send(
            method: String,
            params: JsonObject,
            onResponse: ((HermesServerFrame) -> Unit)?,
        ): Long? {
            sent += 1
            this.method = method
            this.params = params
            onResponse?.invoke(answer)
            return sent.toLong()
        }
    }

    private companion object {
        val READY = HermesTransportState.Ready(replayEpoch = "epoch-1", canonicalSessions = false)
    }
}
