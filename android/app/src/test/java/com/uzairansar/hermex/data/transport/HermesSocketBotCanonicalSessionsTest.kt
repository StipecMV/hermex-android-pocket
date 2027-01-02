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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The roster's canonical chats (#174): `canonical_session` rides only on the gateway
 * `profiles.list` rows (iOS `BotInbox.reload`), never on the REST `/api/profiles` row. The read
 * must carry `include_sessions`, keep roots per Profile, and answer an empty map when the host
 * names none — which is what sends a tap on to `session.list{profile}` (#205).
 *
 * That second read is iOS `HermesConversation.identify`: exactly one row, its `id` the root and
 * its `resolved_id` the tip to resume; any other answer names no chat, so nothing is created.
 */
class HermesSocketBotCanonicalSessionsTest {

    @Test
    fun `a canonical root and its tip come from the gateway roster`() = runBlocking {
        val transport = FakeTransport(
            answer = Json.parseToJsonElement(
                """
                {"profiles":[
                  {"name":"review","canonical_session":{"id":"root-1","resolved_id":"tip-1","last_active":1730000000.5,"preview":"The intro is 30 seconds now."}},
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
        // #660: the row subtitle preview rides on the same canonical chat (iOS
        // `BotConnection.swift:163`).
        assertEquals("The intro is 30 seconds now.", sessions["review"]?.preview)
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

    @Test
    fun `the gateway roster carries look revisions and has_avatar`() = runBlocking {
        val transport = FakeTransport(
            answer = Json.parseToJsonElement(
                """
                {"profiles":[
                  {"name":"udrzbar","has_avatar":true,"ui_meta_revisions":{"hermes-bots":1},
                   "ui_meta":{"hermes-bots":{"title":"Udrzbar","imageKind":"photo"}},
                   "canonical_session":{"id":"root-1","resolved_id":"root-1"}}
                ]}
                """.trimIndent(),
            ),
        )

        val rows = HermesSocketBotCanonicalSessions({ transport }).gatewayRoster()

        assertEquals("root-1", rows["udrzbar"]?.canonicalSession?.id)
        assertEquals(true, rows["udrzbar"]?.hasAvatar)
        assertEquals("1", rows["udrzbar"]?.uiMetaRevisions?.let { (it as JsonObject)["hermes-bots"]?.toString() })
        assertEquals(true, rows["udrzbar"]?.uiMeta?.let { (it as JsonObject)["hermes-bots"] != null })
    }

    @Test
    fun `a bot chat is found by session list and opens at its resolved tip`() = runBlocking {
        val transport = FakeTransport(
            answer = Json.parseToJsonElement(
                """{"sessions":[{"id":"bot-chat-root","resolved_id":"compressed-tip","title":"Review"}]}""",
            ),
        )

        val chat = HermesSocketBotCanonicalSessions({ transport }).canonicalChat("review")

        assertEquals("session.list", transport.method)
        assertEquals("review", (transport.params?.get("profile") as? JsonPrimitive)?.content)
        assertTrue(transport.closed)
        assertEquals("bot-chat-root", chat?.id)
        assertEquals("compressed-tip", chat?.resolvedId)
    }

    @Test
    fun `session list rows other than one name no chat`() = runBlocking {
        val none = FakeTransport(answer = Json.parseToJsonElement("""{"sessions":[]}"""))
        val two = FakeTransport(
            answer = Json.parseToJsonElement(
                """{"sessions":[{"id":"a","resolved_id":"a"},{"id":"b","resolved_id":"b"}]}""",
            ),
        )

        assertNull(HermesSocketBotCanonicalSessions({ none }).canonicalChat("review"))
        assertNull(HermesSocketBotCanonicalSessions({ two }).canonicalChat("review"))
        assertTrue(none.closed)
        assertTrue(two.closed)
    }

    @Test
    fun `a session list row without a root or tip names no chat`() = runBlocking {
        val rootless = FakeTransport(
            answer = Json.parseToJsonElement("""{"sessions":[{"id":"  ","resolved_id":"tip"}]}"""),
        )
        val tipless = FakeTransport(
            answer = Json.parseToJsonElement("""{"sessions":[{"id":"root","resolved_id":""}]}"""),
        )

        assertNull(HermesSocketBotCanonicalSessions({ rootless }).canonicalChat("review"))
        assertNull(HermesSocketBotCanonicalSessions({ tipless }).canonicalChat("review"))
    }

    @Test
    fun `a host that refuses session list names no chat`() = runBlocking {
        val transport = FakeTransport(
            answer = HermesServerFrame.Failure(
                id = 1,
                error = Json.parseToJsonElement("""{"code":-32601,"message":"Method not found."}""").jsonObject,
            ),
        )

        assertNull(HermesSocketBotCanonicalSessions({ transport }).canonicalChat("review"))
        assertTrue(transport.closed)
    }

    private class FakeTransport(
        private val answer: Any?,
        private val ready: Boolean = true,
    ) : ChatHostTransport {
        var method: String? = null
        var params: JsonObject? = null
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
            this.params = params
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
