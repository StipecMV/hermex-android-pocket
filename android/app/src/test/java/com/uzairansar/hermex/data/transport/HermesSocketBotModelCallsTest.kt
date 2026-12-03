package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.data.repository.BotModelHostReply
import com.uzairansar.hermex.transport.HermesCapabilities
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesProfileCalls
import com.uzairansar.hermex.transport.HermesProbeOutcome
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesTransportState
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The socket half of a bot's Default Model, lifecycle first: `open()` dials the host and waits
 * for `gateway.ready`, a call rides the socket only after that handshake (iOS
 * `BotProfileEditor.load` `:150-154`, `BotClient.connect()`), and `close()` ends it when the
 * sheet goes away (`:188-192`).
 *
 * Nothing that the socket could not carry may read as a host refusal: a socket that is not
 * ready, drops mid-wait, or refuses the frame is [BotModelHostReply.Unsent]. Only a real
 * JSON-RPC error becomes [BotModelHostReply.Failed], carrying the code, the message and the
 * `data.detail` iOS prefers.
 */
class HermesSocketBotModelCallsTest {

    @Test
    fun `open dials a closed socket once and a call then rides it`() = runBlocking {
        val transport = ScriptedTransport()
        transport.answerFrames = listOf(HermesServerFrame.Response(1, result))
        val calls = HermesSocketBotModelCalls(transport)

        calls.open()
        assertEquals(1, transport.opened)

        transport.ready()
        val reply = calls.call(HermesProfileCalls.describeRequest("scout"))

        assertEquals(BotModelHostReply.Answered(result), reply)
        assertEquals(listOf(HermesMethod.ProfilesDescribe), transport.frames.map { it.method })
        assertEquals("scout", transport.frames.single().params.text("name"))
    }

    @Test
    fun `open is idempotent while the handshake is in flight`() = runBlocking {
        val transport = ScriptedTransport()
        val calls = HermesSocketBotModelCalls(transport)

        calls.open()
        calls.open()

        assertEquals(1, transport.opened)
    }

    @Test
    fun `open does nothing when the socket is already ready`() = runBlocking {
        val transport = ScriptedTransport(HermesTransportState.Ready("epoch-1", canonicalSessions = true))
        transport.answerFrames = listOf(HermesServerFrame.Response(1, result))
        val calls = HermesSocketBotModelCalls(transport)

        calls.open()
        calls.call(HermesProfileCalls.describeRequest("scout"))

        assertEquals(0, transport.opened)
        assertEquals(listOf(HermesMethod.ProfilesDescribe), transport.frames.map { it.method })
    }

    @Test
    fun `an attached socket carries a call without dialing again`() = runBlocking {
        val transport = ScriptedTransport(HermesTransportState.Attached(profile = "scout", sessionId = "chat-1"))
        transport.answerFrames = listOf(HermesServerFrame.Response(1, result))
        val calls = HermesSocketBotModelCalls(transport)

        val reply = calls.call(HermesProfileCalls.describeRequest("scout"))

        assertEquals(0, transport.opened)
        assertEquals(BotModelHostReply.Answered(result), reply)
    }

    @Test
    fun `a call dials the socket itself and waits for gateway ready before it sends`() = runBlocking {
        val transport = ScriptedTransport()
        transport.answerFrames = listOf(HermesServerFrame.Response(1, result))
        val dialed = CompletableDeferred<Unit>()
        transport.onOpen = { dialed.complete(Unit) }
        val calls = HermesSocketBotModelCalls(transport)
        val reply = CompletableDeferred<BotModelHostReply>()

        val job = launch(Dispatchers.Default) {
            reply.complete(calls.call(HermesProfileCalls.describeRequest("scout")))
        }
        withTimeout(2_000) { dialed.await() }

        assertEquals(1, transport.opened)
        assertTrue(transport.frames.isEmpty())
        assertEquals(HermesTransportState.Connecting, transport.state)

        transport.ready()
        val answered = withTimeout(2_000) { reply.await() }
        withTimeout(2_000) { job.join() }

        assertTrue(answered is BotModelHostReply.Answered)
        assertEquals(listOf(HermesMethod.ProfilesDescribe), transport.frames.map { it.method })
    }

    @Test
    fun `an event frame is not mistaken for the answer`() = runBlocking {
        val transport = ScriptedTransport(HermesTransportState.Ready("epoch-1", canonicalSessions = false))
        transport.answerFrames = listOf(
            HermesServerFrame.Event(type = "message.delta", payload = JsonObject(emptyMap())),
            HermesServerFrame.Response(1, result),
        )
        val calls = HermesSocketBotModelCalls(transport)

        val reply = calls.call(HermesProfileCalls.describeRequest("scout"))

        assertEquals(BotModelHostReply.Answered(result), reply)
    }

    @Test
    fun `a host error keeps its code, words and data detail`() = runBlocking {
        val transport = ScriptedTransport(HermesTransportState.Ready("epoch-1", canonicalSessions = false))
        transport.answerFrames = listOf(
            HermesServerFrame.Failure(
                id = 1,
                error = json(
                    """{"code":4017,"message":"Unknown Profile.","data":{"detail":"There is no Profile called scout."}}""",
                ),
            ),
        )
        val calls = HermesSocketBotModelCalls(transport)

        val reply = calls.call(HermesProfileCalls.describeRequest("scout"))

        assertEquals(
            BotModelHostReply.Failed(
                code = 4017,
                message = "Unknown Profile.",
                detail = "There is no Profile called scout.",
            ),
            reply,
        )
    }

    @Test
    fun `an error with no detail keeps its code and words`() = runBlocking {
        val transport = ScriptedTransport(HermesTransportState.Ready("epoch-1", canonicalSessions = false))
        transport.answerFrames = listOf(
            HermesServerFrame.Failure(id = 1, error = json("""{"code":4001,"message":"Busy."}""")),
        )
        val calls = HermesSocketBotModelCalls(transport)

        val reply = calls.call(HermesProfileCalls.describeRequest("scout"))

        assertEquals(BotModelHostReply.Failed(code = 4001, message = "Busy.", detail = null), reply)
    }

    @Test
    fun `a socket that refuses the frame is unsent, not a refusal`() = runBlocking {
        val transport = ScriptedTransport(HermesTransportState.Ready("epoch-1", canonicalSessions = false))
        transport.refuseSend = true
        val calls = HermesSocketBotModelCalls(transport)

        val reply = calls.call(HermesProfileCalls.describeRequest("scout"))

        assertEquals(BotModelHostReply.Unsent, reply)
    }

    @Test
    fun `a socket that drops while the call waits is unsent`() = runBlocking {
        val transport = ScriptedTransport()
        val dialed = CompletableDeferred<Unit>()
        transport.onOpen = { dialed.complete(Unit) }
        val calls = HermesSocketBotModelCalls(transport)
        val reply = CompletableDeferred<BotModelHostReply>()

        val job = launch(Dispatchers.Default) {
            reply.complete(calls.call(HermesProfileCalls.describeRequest("scout")))
        }
        withTimeout(2_000) { dialed.await() }

        transport.drop()
        val answered = withTimeout(2_000) { reply.await() }
        withTimeout(2_000) { job.join() }

        assertEquals(BotModelHostReply.Unsent, answered)
        assertTrue(transport.frames.isEmpty())
    }

    @Test
    fun `close ends the socket and settles a pending call as unsent`() = runBlocking {
        val transport = ScriptedTransport()
        val dialed = CompletableDeferred<Unit>()
        transport.onOpen = { dialed.complete(Unit) }
        val calls = HermesSocketBotModelCalls(transport)
        val reply = CompletableDeferred<BotModelHostReply>()

        val job = launch(Dispatchers.Default) {
            reply.complete(calls.call(HermesProfileCalls.describeRequest("scout")))
        }
        withTimeout(2_000) { dialed.await() }

        calls.close()
        val answered = withTimeout(2_000) { reply.await() }
        withTimeout(2_000) { job.join() }

        assertEquals(BotModelHostReply.Unsent, answered)
        assertEquals(1, transport.closed)
        assertEquals("bot model sheet closed", transport.closeReason)
        assertTrue(transport.frames.isEmpty())
    }

    @Test
    fun `a call after close dials a fresh socket`() = runBlocking {
        val transport = ScriptedTransport()
        transport.answerFrames = listOf(HermesServerFrame.Response(1, result))
        val calls = HermesSocketBotModelCalls(transport)
        calls.open()
        transport.ready()
        calls.close()

        val redialed = CompletableDeferred<Unit>()
        transport.onOpen = { redialed.complete(Unit) }
        val reply = CompletableDeferred<BotModelHostReply>()
        val job = launch(Dispatchers.Default) {
            reply.complete(calls.call(HermesProfileCalls.describeRequest("scout")))
        }
        withTimeout(2_000) { redialed.await() }
        assertEquals(2, transport.opened)

        transport.ready()
        val answered = withTimeout(2_000) { reply.await() }
        withTimeout(2_000) { job.join() }

        assertTrue(answered is BotModelHostReply.Answered)
    }

    @Test
    fun `close before any open releases the transport`() {
        val transport = ScriptedTransport()

        HermesSocketBotModelCalls(transport).close()

        assertEquals(1, transport.closed)
        assertEquals("bot model sheet closed", transport.closeReason)
    }

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private fun JsonObject.text(name: String): String? = this[name]?.jsonPrimitive?.content

    private val result: JsonElement = Json.parseToJsonElement(
        """{"name":"scout","description":"","soul":"","model":{"default":"gpt-5","provider":"openai"}}""",
    )

    /**
     * One scripted socket: the test decides when the handshake lands, which frames the host
     * answers with, and whether the socket can carry a frame at all.
     */
    private class ScriptedTransport(
        initial: HermesTransportState = HermesTransportState.Disconnected,
    ) : ChatHostTransport {
        data class Sent(val id: Long, val method: String, val params: JsonObject)

        private var current: HermesTransportState = initial
        private var listener: ChatHostTransport.Listener? = null
        private val ids = AtomicLong(0)

        val frames = CopyOnWriteArrayList<Sent>()
        var answerFrames: List<HermesServerFrame> = emptyList()
        var refuseSend = false
        var onOpen: (() -> Unit)? = null

        var opened = 0
            private set
        var closed = 0
            private set
        var closeReason: String? = null
            private set

        override val state: HermesTransportState
            get() = current
        override val capabilities: HermesCapabilities = HermesCapabilities.Unknown
        override val lastFrameAtMillis: Long = 0L

        override fun open(listener: ChatHostTransport.Listener) {
            opened += 1
            this.listener = listener
            current = HermesTransportState.Connecting
            listener.onState(current)
            onOpen?.invoke()
        }

        override fun send(
            method: String,
            params: JsonObject,
            onResponse: ((HermesServerFrame) -> Unit)?,
        ): Long? {
            if (refuseSend) return null
            val id = ids.incrementAndGet()
            frames += Sent(id, method, params)
            answerFrames.forEach { frame -> onResponse?.invoke(frame) }
            return id
        }

        override fun close(reason: String) {
            closed += 1
            closeReason = reason
            current = HermesTransportState.Disconnected
        }

        override fun ping(onResponse: ((HermesServerFrame) -> Unit)?): Long? =
            send(HermesMethod.GatewayPing, JsonObject(emptyMap()), onResponse)

        override fun probe(deadlineMillis: Long): HermesProbeOutcome = HermesProbeOutcome.NOT_OPEN

        /** The host answered `gateway.ready`; the socket is a conversation from here on. */
        fun ready(epoch: String = "epoch-1") {
            current = HermesTransportState.Ready(epoch, canonicalSessions = false)
            listener?.onState(current)
        }

        /** The socket ends under the caller: failure first, then `Disconnected`, as the app's. */
        fun drop(reason: String = "socket lost") {
            current = HermesTransportState.Disconnected
            listener?.onFailure(reason)
            listener?.onState(current)
        }
    }
}
