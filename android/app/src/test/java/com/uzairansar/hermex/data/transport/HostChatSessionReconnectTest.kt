package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.transport.HermesCapabilities
import com.uzairansar.hermex.transport.HermesEvent
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesProbeOutcome
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesTransportState
import com.uzairansar.hermex.transport.HermesReconnectPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression cover for the host socket wiring merged in #19: the chat only sees events of the
 * session it holds, a reconnect's replay never repeats a delta, and a socket that dies while the
 * open is still pending settles that open instead of leaving the caller waiting forever.
 *
 * The transcript-level dedupe of the same replay lives in `HostTranscriptStream`; this file
 * pins the session-level one, which is the layer a reconnect actually passes through.
 */
class HostChatSessionReconnectTest {

    private class Harness(
        val transport: FakeChatHostTransport = FakeChatHostTransport(),
        maximumAttempts: Int = HermesReconnectPolicy.MAX_ATTEMPTS,
    ) {
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
        val session = HostChatSession(transport, scope, retryDelay = {}, maximumAttempts = maximumAttempts)
        val events = mutableListOf<HermesEvent>()
        var result: HostSessionOpenResult? = null
        private var collected = false

        fun collect() {
            if (collected) return
            collected = true
            scope.launch { session.events.collect { events += it } }
        }

        fun open(
            sessionId: String = "session-1",
            profile: String = "personal",
        ) {
            scope.launch { result = session.open(sessionId, profile) }
        }

        fun attach(canonical: Boolean = true) {
            collect()
            open()
            transport.ready(canonical = canonical)
        }

        fun texts(): List<String> = events.filterIsInstance<HermesEvent.MessageDelta>().map { it.text }

        fun stop() = scope.cancel()
    }

    private val harnesses = mutableListOf<Harness>()

    private fun harness(
        transport: FakeChatHostTransport = FakeChatHostTransport(),
        maximumAttempts: Int = HermesReconnectPolicy.MAX_ATTEMPTS,
    ): Harness = Harness(transport, maximumAttempts).also { harnesses += it }

    @After
    fun tearDown() {
        harnesses.forEach { it.stop() }
        harnesses.clear()
    }

    /** A host that opens and handshakes but cannot write: `send` reports the frame unsent. */
    private class UnwritableTransport : ChatHostTransport {
        var opened = 0
            private set
        private var listener: ChatHostTransport.Listener? = null

        override var state: HermesTransportState = HermesTransportState.Disconnected
            private set

        override val capabilities: HermesCapabilities = HermesCapabilities.Unknown

        override fun open(listener: ChatHostTransport.Listener) {
            opened += 1
            this.listener = listener
            state = HermesTransportState.Connecting
            listener.onState(state)
        }

        override fun send(
            method: String,
            params: JsonObject,
            onResponse: ((HermesServerFrame) -> Unit)?,
        ): Long? = null

        override fun close(reason: String) {
            state = HermesTransportState.Disconnected
        }

        override fun ping(onResponse: ((HermesServerFrame) -> Unit)?): Long? = null

        override fun probe(deadlineMillis: Long): HermesProbeOutcome = HermesProbeOutcome.NOT_OPEN

        override val lastFrameAtMillis: Long get() = 0L

        /** `gateway.ready` arrives, but the socket is already unwritable. */
        fun ready() {
            state = HermesTransportState.Ready("epoch-1", canonicalSessions = true)
            listener?.onState(state)
        }
    }

    @Test
    fun eventsOutsideTheHeldSessionNeverReachTheTranscript() {
        val host = harness()
        host.collect()

        // A socket another window opened may deliver before this chat's resume is out: nothing
        // belongs to a session that is not held yet.
        host.transport.emphasisDelta("stray", seq = 1)
        assertTrue("no events before open()", host.events.isEmpty())

        host.open()
        host.transport.ready()
        host.transport.emphasisDelta("owned", seq = 2)
        assertEquals(listOf("owned"), host.texts())

        // A detach means the chat no longer owns the stream; a frame still in flight is not text.
        host.session.close()
        host.transport.emphasisDelta("after close", seq = 3)
        assertEquals(listOf("owned"), host.texts())
    }

    @Test
    fun theHandshakeFramesAreTransportFramesNotTranscriptEvents() {
        val host = harness()
        host.attach()

        host.transport.deliver(eventFrame(HermesMethod.GatewayReady))
        host.transport.deliver(eventFrame("socket.open"))

        assertTrue("the handshake must not become a transcript row", host.events.isEmpty())
    }

    @Test
    fun aReplayedDeltaAfterAReconnectIsNotEmittedTwice() {
        val host = harness()
        host.attach()
        host.transport.emphasisDelta("Hel", seq = 1)
        host.transport.emphasisDelta("lo", seq = 2)
        assertEquals(listOf("Hel", "lo"), host.texts())

        // The socket dies mid-turn and the replacement repeats what the transcript already has.
        host.transport.drop("socket failure")
        host.transport.ready(epoch = "epoch-2")
        assertEquals(
            "the reconnect must resume the held session",
            2,
            host.transport.sent.count { it.method == HermesMethod.SessionResume },
        )

        host.transport.emphasisDelta("Hel", seq = 1)
        host.transport.emphasisDelta("lo", seq = 2)
        host.transport.emphasisDelta(" world", seq = 3)

        assertEquals(
            "only the delta past the watermark may reach the transcript",
            listOf("Hel", "lo", " world"),
            host.texts(),
        )
    }

    @Test
    fun aDropWhileTheOpenIsPendingFailsTheOpenInsteadOfHanging() {
        val host = harness()
        host.collect()
        host.open()
        assertEquals(HostSessionState.Opening("personal", "session-1"), host.session.state.value)

        host.transport.drop("socket failure")

        assertEquals(HostSessionOpenResult.Failed("socket failure"), host.result)
        assertEquals(
            "the drop is retried on the reconnect policy, not left silently dead",
            2,
            host.transport.opened,
        )
        assertEquals(
            HostSessionState.Lost("socket failure", retrying = true),
            host.session.state.value,
        )
    }

    @Test
    fun anUnrecoverableFailureDoesNotScheduleAReconnect() {
        val host = harness()
        host.collect()
        host.open()
        host.transport.ready(canonical = true)

        host.transport.listeners.last().onUnrecoverableFailure(
            "Hermes couldn’t reach its gateway on the host, so chats can’t open.",
        )

        assertEquals("a gatewayUnavailable failure must not re-dial", 1, host.transport.opened)
        assertEquals(
            HostSessionState.Lost(
                "Hermes couldn’t reach its gateway on the host, so chats can’t open.",
                retrying = false,
            ),
            host.session.state.value,
        )
    }

    @Test
    fun anUnwritableSocketFailsTheOpenWithTheUnsentReason() {
        val transport = UnwritableTransport()
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
        val session = HostChatSession(transport, scope, retryDelay = {}, maximumAttempts = 0)
        try {
            var result: HostSessionOpenResult? = null
            scope.launch { result = session.open("session-1", "personal") }
            transport.ready()

            // The resume could not be written: the chat must be told, not wait for a reply that
            // was never asked for.
            assertEquals(
                HostSessionOpenResult.Failed(
                    "The host socket was not ready to carry the session resume.",
                ),
                result,
            )
            assertEquals(HostSessionState.Lost("The host socket was not ready to carry the session resume.", retrying = false), session.state.value)
        } finally {
            scope.cancel()
        }
    }

    private fun eventFrame(type: String): HermesServerFrame.Event = HermesServerFrame.Event(
        type = type,
        payload = JsonObject(emptyMap()),
        raw = buildJsonObject { put("type", type) },
    )
}
