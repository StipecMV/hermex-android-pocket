package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.transport.HermesCapabilities
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesProbeOutcome
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesSessionWrite
import com.uzairansar.hermex.transport.HermesSessionWrites
import com.uzairansar.hermex.transport.HermesTransportState
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [HermesSocketSessionWrites] over a scripted host socket: `session.create` per call. */
class HermesSocketSessionWritesTest {

    private val createRequest = HermesSessionWrites.request(
        HermesSessionWrite.Create(profile = "personal"),
    )

    @Test
    fun aResponseCarriesTheHostResultBackAsAnswered() = runTest {
        val fake = FakeChatHostTransport()
        fake.answer = { method, id ->
            if (method == HermesMethod.SessionCreate) {
                HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject {
                        put("session_id", "rt-1")
                        put("stored_session_id", "key-1")
                    },
                )
            } else {
                null
            }
        }
        val writes = HermesSocketSessionWrites(openTransport = { fake })

        val deferred = async { writes.call(createRequest) }
        runCurrent()
        fake.ready()

        val reply = deferred.await() as HermesSessionWriteReply.Answered
        assertEquals("key-1", reply.result["stored_session_id"].toString().trim('"'))
        val sent = fake.sentOf(HermesMethod.SessionCreate)
        assertEquals("personal", sent?.params?.get("profile").toString().trim('"'))
        assertEquals(1, fake.closed)
    }

    @Test
    fun aFailureMapsTheErrorCodeReasonAndDetail() = runTest {
        val fake = FakeChatHostTransport()
        fake.answer = { _, id ->
            HermesServerFrame.Failure(
                id = id,
                error = buildJsonObject {
                    put("code", 4022)
                    put("message", "Title in use")
                    put(
                        "data",
                        buildJsonObject {
                            put("reason", "revision_conflict")
                            put("detail", "Pick another title.")
                        },
                    )
                },
            )
        }
        val writes = HermesSocketSessionWrites(openTransport = { fake })

        val deferred = async { writes.call(createRequest) }
        runCurrent()
        fake.ready()

        val failure = (deferred.await() as HermesSessionWriteReply.Refused).failure
        assertEquals(4022, failure.code)
        assertEquals("revision_conflict", failure.reason)
        assertEquals("Pick another title.", failure.detail)
        assertEquals(1, fake.closed)
    }

    @Test
    fun aSocketThatCannotCarryTheFrameReportsNotConnected() = runTest {
        val silent = object : ChatHostTransport {
            override val state: HermesTransportState = HermesTransportState.Ready("epoch-1", false)
            override val capabilities: HermesCapabilities = HermesCapabilities.Unknown
            override val lastFrameAtMillis: Long = 0L
            override fun open(listener: ChatHostTransport.Listener) = Unit
            override fun send(
                method: String,
                params: JsonObject,
                onResponse: ((HermesServerFrame) -> Unit)?,
            ): Long? = null
            override fun close(reason: String) = Unit
            override fun ping(onResponse: ((HermesServerFrame) -> Unit)?): Long? = null
            override fun probe(deadlineMillis: Long): HermesProbeOutcome = HermesProbeOutcome.ALIVE
        }
        val writes = HermesSocketSessionWrites(openTransport = { silent })

        assertEquals(HermesSessionWriteReply.NotConnected, writes.call(createRequest))
    }

    @Test
    fun aHostThatNeverBecomesReadyReportsNotConnected() = runTest {
        val fake = FakeChatHostTransport()
        val writes = HermesSocketSessionWrites(openTransport = { fake }, timeoutMillis = 1_000)

        val deferred = async { writes.call(createRequest) }
        runCurrent()
        assertTrue(fake.sent.isEmpty())
        // The fake never sends `gateway.ready`; the caller must not hang on it.
        testScheduler.advanceTimeBy(1_001)
        runCurrent()

        assertEquals(HermesSessionWriteReply.NotConnected, deferred.await())
        assertNull(fake.sentOf(HermesMethod.SessionCreate))
        assertEquals(1, fake.closed)
    }
}
