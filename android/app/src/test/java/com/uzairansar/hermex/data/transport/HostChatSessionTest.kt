package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.transport.HermesEvent
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The chat's half of the host socket, against a scripted host: attach, stream, detach and the
 * retry after a drop. No socket is opened and no real delay is taken, so every assertion is
 * about behaviour rather than timing.
 *
 * Everything runs on one unconfined dispatcher, which makes each transport callback resume the
 * waiting coroutine inline: the test drives the host, the session reacts, the assertions read
 * the settled state.
 */
class HostChatSessionTest {

    private class Harness(
        val transport: FakeChatHostTransport = FakeChatHostTransport(),
    ) {
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
        val session = HostChatSession(transport, scope, retryDelay = {})
        val events = mutableListOf<HermesEvent>()
        val requests = mutableListOf<HermesServerFrame.ServerRequest>()
        var result: HostSessionOpenResult? = null
        var collected = false

        fun collect() {
            if (collected) return
            collected = true
            scope.launch { session.events.collect { events += it } }
            scope.launch { session.serverRequests.collect { requests += it } }
        }

        fun open(
            sessionId: String = "session-1",
            profile: String = "personal",
            omitMessages: Boolean = false,
        ) {
            scope.launch { result = session.open(sessionId, profile, omitMessages) }
        }

        /** Opens, then lets the host finish its handshake: the usual attached precondition. */
        fun attach(canonical: Boolean = true) {
            collect()
            open()
            transport.ready(canonical = canonical)
        }

        fun stop() = scope.cancel()
    }

    private val harnesses = mutableListOf<Harness>()

    private fun harness(transport: FakeChatHostTransport = FakeChatHostTransport()): Harness =
        Harness(transport).also { harnesses += it }

    @After
    fun tearDown() {
        harnesses.forEach { it.stop() }
        harnesses.clear()
    }

    @Test
    fun theResumeWaitsForGatewayReadyAndCarriesTheFleetShape() {
        val host = harness()
        host.open()

        assertEquals(1, host.transport.opened)
        assertTrue("nothing may be written before gateway.ready", host.transport.sent.isEmpty())
        assertEquals(HostSessionState.Opening("personal", "session-1"), host.session.state.value)

        host.transport.ready(canonical = true)

        val resume = host.transport.sentOf(HermesMethod.SessionResume)!!
        assertEquals("personal", resume.params["profile"]?.jsonPrimitive?.contentOrNull)
        assertEquals("session-1", resume.params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("gui", resume.params["source"]?.jsonPrimitive?.contentOrNull)
        // A canonical host's session outlives its socket, so the legacy flag is not sent at all.
        assertNull(resume.params["close_on_disconnect"])
        assertEquals(HostSessionOpenResult.Attached, host.result)
        assertEquals(
            HostSessionState.Attached("personal", "session-1", canonical = true),
            host.session.state.value,
        )
    }

    @Test
    fun aLegacyHostIsResumedWithCloseOnDisconnectAndWithoutADetach() {
        val host = harness()
        host.transport.answer = { method, id ->
            if (method == HermesMethod.SessionResume) {
                // The legacy dashboard names no subscription: nothing to detach later.
                HermesServerFrame.Response(id, buildJsonObject { put("session_id", "session-1") })
            } else {
                null
            }
        }

        host.collect()
        host.open(omitMessages = true)
        host.transport.ready(canonical = false)

        val resume = host.transport.sentOf(HermesMethod.SessionResume)!!
        assertEquals("false", resume.params["close_on_disconnect"]?.jsonPrimitive?.contentOrNull)
        assertEquals("true", resume.params["omit_messages"]?.jsonPrimitive?.contentOrNull)
        assertEquals(
            HostSessionState.Attached("personal", "session-1", canonical = false),
            host.session.state.value,
        )

        host.session.close()

        assertNull(
            "a legacy resume has no subscription to detach",
            host.transport.sentOf(HermesMethod.SessionDetach),
        )
        assertEquals(1, host.transport.closed)
    }

    @Test
    fun deltasReachTheChatOnceAndAReplayedSequenceIsDropped() {
        val host = harness()
        host.attach()

        host.transport.emphasisDelta("Hel", seq = 3)
        host.transport.emphasisDelta("Hel", seq = 3)
        host.transport.emphasisDelta("lo", seq = 4)
        // An event without a seq is never dropped: an approval must not vanish.
        host.transport.event("approval.request")

        assertEquals(3, host.events.size)
        assertEquals("Hel", (host.events[0] as HermesEvent.MessageDelta).text)
        assertEquals("lo", (host.events[1] as HermesEvent.MessageDelta).text)
        assertTrue(host.events[2] is HermesEvent.PromptRequest)
    }

    @Test
    fun closingDetachesTheCanonicalSubscriptionBeforeTheSocketGoes() {
        val host = harness()
        host.attach()

        host.session.close()

        val detach = host.transport.sentOf(HermesMethod.SessionDetach)!!
        assertEquals("personal", detach.params["profile"]?.jsonPrimitive?.contentOrNull)
        assertEquals("session-1", detach.params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals(
            FakeChatHostTransport.SUBSCRIPTION_ID,
            detach.params["subscription_id"]?.jsonPrimitive?.contentOrNull,
        )
        assertEquals(1, host.transport.closed)
        assertEquals(HostSessionState.Idle, host.session.state.value)
    }

    @Test
    fun aRefusedResumeFailsTheOpenWithoutRetrying() {
        val host = harness()
        host.transport.answer = { _, id ->
            HermesServerFrame.Failure(
                id = id,
                error = buildJsonObject {
                    put("code", -32601)
                    put("message", "Method not found")
                },
            )
        }

        host.open()
        host.transport.ready()

        val failed = host.result as HostSessionOpenResult.Failed
        assertEquals("Method not found (-32601)", failed.reason)
        assertEquals(
            HostSessionState.Lost("Method not found (-32601)", retrying = false),
            host.session.state.value,
        )
        assertEquals(1, host.transport.opened)
        assertEquals(0, host.transport.closed)
    }

    @Test
    fun aDroppedSocketIsReopenedAndTheSessionResumedAgain() {
        val host = harness()
        host.attach()
        assertEquals(1, host.transport.sent.count { it.method == HermesMethod.SessionResume })

        host.transport.drop("socket failure")

        assertEquals(2, host.transport.opened)
        assertEquals(HostSessionState.Lost("socket failure", retrying = true), host.session.state.value)

        host.transport.ready(epoch = "epoch-2")

        assertEquals(2, host.transport.sent.count { it.method == HermesMethod.SessionResume })
        assertEquals(
            HostSessionState.Attached("personal", "session-1", canonical = true),
            host.session.state.value,
        )
    }

    @Test
    fun aSessionTheHostResolvedElsewhereIsDetachedUnderTheReachedId() {
        val host = harness()
        host.transport.answer = { _, id ->
            HermesServerFrame.Response(
                id = id,
                result = buildJsonObject {
                    put("session_id", "session-2")
                    put("subscription_id", "sub-9")
                },
            )
        }

        host.attach()
        assertEquals(
            HostSessionState.Attached("personal", "session-2", canonical = true),
            host.session.state.value,
        )

        host.session.close()

        val detach = host.transport.sentOf(HermesMethod.SessionDetach)!!
        assertEquals("session-2", detach.params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("sub-9", detach.params["subscription_id"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun openingTheSameAttachedSessionAgainWritesNothing() {
        val host = harness()
        host.attach()
        val written = host.transport.sent.size

        host.open()

        assertEquals(HostSessionOpenResult.Attached, host.result)
        assertEquals(written, host.transport.sent.size)
        assertEquals(1, host.transport.opened)
    }

    /**
     * The resume reply is the chat's snapshot of live state, so its `inflight` — the failure the
     * host still retains — reaches the chat instead of being dropped with the rest of the reply
     * (iOS `HermesChatActivity.readSnapshot`, `:268-281`). A reconnect writes it again, and a
     * close clears it so a later session never reads a stale one.
     */
    @Test
    fun theResumeReplysInflightIsKeptAsTheSessionsSnapshot() {
        val host = harness()
        val reply = buildJsonObject {
            put("session_id", "session-1")
            put("subscription_id", "sub-1")
            put("running", false)
            putJsonObject("inflight") {
                put("user", "run the tests")
                put("started_at", 1_772_530_000.5)
                put("error", "429 from provider")
                putJsonObject("error_surface") {
                    put("layer", "provider")
                    put("code", "rate_limit")
                    put("retryable", true)
                }
            }
        }
        host.transport.answer = { method, id ->
            if (method == HermesMethod.SessionResume) HermesServerFrame.Response(id, reply) else null
        }

        host.attach()

        val snapshot = host.session.snapshot.value
        assertEquals("session-1", snapshot?.sessionId)
        assertEquals(reply, snapshot?.result)
        assertEquals(
            "429 from provider",
            (snapshot?.result?.get("inflight") as? JsonObject)
                ?.get("error")
                ?.jsonPrimitive
                ?.contentOrNull,
        )

        // A reconnect re-reads the snapshot: the chat rebuilds the row from the same reply.
        host.transport.drop("socket failure")
        host.transport.ready(epoch = "epoch-2")
        assertEquals(reply, host.session.snapshot.value?.result)

        host.session.close()
        assertNull(host.session.snapshot.value)
    }
}
