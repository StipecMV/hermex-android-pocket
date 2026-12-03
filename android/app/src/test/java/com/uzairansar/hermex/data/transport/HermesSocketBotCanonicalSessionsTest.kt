package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.transport.HermesCapabilities
import com.uzairansar.hermex.transport.HermesProbeOutcome
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesTransportState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The roster's canonical chats (#174): `canonical_session` rides only on the gateway
 * `profiles.list` rows (iOS `BotInbox.reload`), never on the REST `/api/profiles` row. The read
 * must carry `include_sessions`, keep roots per Profile, and answer an empty map when the host
 * names none — which is what makes a bot tap fall back to Create.
 */
class HermesSocketBotCanonicalSessionsTest {

    @Test
    fun `a canonical root and its tip come from the gateway roster`() = runBlocking {
        val transport = FakeTransport(
            answer = Json.parseToJsonElement(
                """
                {"profiles":[
                  {"name":"review","canonical_session":{"id":"root-1","resolved_id":"tip-1","last_active":1730000000.5}},
                  {"name":"writer","canonical_session":{"id":"root-2","resolved_id":"root-2"}}
                ]}
                """.trimIndent(),
            ),
        )

        val sessions = HermesSocketBotCanonicalSessions({ transport }).canonicalSessions()

        assertEquals("profiles.list", transport.method)
        assertTrue(transport.includeSessions)
        assertTrue(transport.closed)
        assertEquals("root-1", sessions["review"]?.id)
        assertEquals("tip-1", sessions["review"]?.resolvedId)
        assertEquals(1730000000.5, requireNotNull(sessions["review"]?.lastActive), 0.001)
        assertEquals("root-2", sessions["writer"]?.id)
    }

    @Test
    fun `a roster without canonical chats answers an empty map`() = runBlocking {
        val transport = FakeTransport(
            answer = Json.parseToJsonElement(
                """{"profiles":[{"name":"review","display_name":"Review"},{"name":"writer"}]}""",
            ),
        )

        val sessions = HermesSocketBotCanonicalSessions({ transport }).canonicalSessions()

        assertTrue(sessions.isEmpty())
        assertTrue(transport.closed)
    }

    @Test
    fun `a blank canonical root names no chat`() = runBlocking {
        val transport = FakeTransport(
            answer = Json.parseToJsonElement(
                """{"profiles":[{"name":"review","canonical_session":{"id":"  ","resolved_id":""}}]}""",
            ),
        )

        assertTrue(HermesSocketBotCanonicalSessions({ transport }).canonicalSessions().isEmpty())
    }

    @Test
    fun `a host that refuses the call answers an empty map`() = runBlocking {
        val transport = FakeTransport(
            answer = HermesServerFrame.Failure(
                id = 1,
                error = Json.parseToJsonElement("""{"code":-32601,"message":"Method not found."}""").jsonObject,
            ),
        )

        assertTrue(HermesSocketBotCanonicalSessions({ transport }).canonicalSessions().isEmpty())
        assertTrue(transport.closed)
    }

    @Test
    fun `a socket that never becomes ready answers an empty map rather than hanging`() = runBlocking {
        val transport = FakeTransport(answer = null, ready = false)

        val sessions = HermesSocketBotCanonicalSessions(
            openTransport = { transport },
            timeoutMillis = 50,
        ).canonicalSessions()

        assertTrue(sessions.isEmpty())
        assertTrue(transport.closed)
        assertFalse(transport.sent)
    }

    private class FakeTransport(
        private val answer: Any?,
        private val ready: Boolean = true,
    ) : ChatHostTransport {
        var method: String? = null
        var includeSessions = false
        var sent = false
        var closed = false

        override val state: HermesTransportState =
            if (ready) HermesTransportState.Ready(replayEpoch = "epoch", canonicalSessions = true) else HermesTransportState.Disconnected
        override val capabilities: HermesCapabilities = HermesCapabilities.Unknown
        override val lastFrameAtMillis: Long = 0L

        override fun open(listener: ChatHostTransport.Listener) = Unit
        override fun close(reason: String) {
            closed = true
        }

        override fun ping(onResponse: ((HermesServerFrame) -> Unit)?): Long? = null
        override fun probe(deadlineMillis: Long): HermesProbeOutcome = HermesProbeOutcome.NOT_OPEN

        override fun send(
            method: String,
            params: JsonObject,
            onResponse: ((HermesServerFrame) -> Unit)?,
        ): Long? {
            this.method = method
            includeSessions = (params["include_sessions"] as? JsonPrimitive)?.content == "true"
            sent = true
            when (val reply = answer) {
                is HermesServerFrame -> onResponse?.invoke(reply)
                is kotlinx.serialization.json.JsonElement -> onResponse?.invoke(HermesServerFrame.Response(1, reply))
            }
            return 1L
        }
    }
}
