package com.uzairansar.hermex.transport

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HermesFrameCodecTest {
    @Test
    fun aRequestUsesTheCanonicalJsonRpcShape() {
        val request = HermesRequest(
            id = 7,
            method = HermesMethod.SessionResume,
            params = buildJsonObject {
                put("profile", "work")
                put("id", "session-abc")
            },
        )

        assertEquals(
            """{"jsonrpc":"2.0","id":7,"method":"session.resume","params":{"profile":"work","id":"session-abc"}}""",
            request.encode(),
        )
    }

    @Test
    fun aResultIsDecoded() {
        val frame = HermesFrameCodec.decode("""{"jsonrpc":"2.0","id":7,"result":{"ok":true}}""")

        assertTrue(frame is HermesServerFrame.Response)
        frame as HermesServerFrame.Response
        assertEquals(7L, frame.id)
        assertEquals("""{"ok":true}""", frame.result.toString())
    }

    @Test
    fun anErrorIsDecodedAsAFailure() {
        val frame = HermesFrameCodec.decode(
            """{"jsonrpc":"2.0","id":9,"error":{"code":-32601,"message":"unknown method"}}""",
        )

        assertTrue(frame is HermesServerFrame.Failure)
        frame as HermesServerFrame.Failure
        assertEquals(9L, frame.id)
        assertEquals("unknown method", frame.error["message"].toString().trim('"'))
    }

    @Test
    fun anEventCarriesItsTypeAndPayload() {
        val frame = HermesFrameCodec.decode(
            """{"jsonrpc":"2.0","method":"event","params":{"type":"message.delta","payload":{"text":"hi"}}}""",
        )

        assertTrue(frame is HermesServerFrame.Event)
        frame as HermesServerFrame.Event
        assertEquals("message.delta", frame.type)
        assertEquals("""{"text":"hi"}""", frame.payload.toString())
    }

    @Test
    fun anEventWithoutPayloadStillDecodes() {
        val frame = HermesFrameCodec.decode("""{"method":"event","params":{"type":"gateway.ready"}}""")

        assertTrue(frame is HermesServerFrame.Event)
        assertEquals(JsonObject(emptyMap()), (frame as HermesServerFrame.Event).payload)
    }

    @Test
    fun noiseIsIgnored() {
        assertNull(HermesFrameCodec.decode("not json"))
        assertNull(HermesFrameCodec.decode("""{"id":3}"""))
        assertNull(HermesFrameCodec.decode("""{"method":"something.else","params":{}}"""))
        assertNull(HermesFrameCodec.decode("""{"method":"event","params":{}}"""))
    }

    /**
     * iOS `HermesGateway.consume`: a string id plus a method is a server→client request,
     * forwarded untouched rather than read as a reply to one of our calls.
     */
    @Test
    fun aServerRequestIsForwardedWithItsMethodAndParams() {
        val frame = HermesFrameCodec.decode(
            """{"jsonrpc":"2.0","id":"req-1","method":"sudo","params":{"session_id":"s-1","execution_generation":4}}""",
        )

        assertTrue(frame is HermesServerFrame.ServerRequest)
        frame as HermesServerFrame.ServerRequest
        assertEquals("req-1", frame.id)
        assertEquals("sudo", frame.method)
        assertEquals("s-1", frame.params["session_id"].toString().trim('"'))
        assertEquals(4, frame.executionGeneration)
    }

    /** `connector` and `mcp`s are connection operations: still frames, just no card. */
    @Test
    fun aServerRequestWithAnUnknownMethodStillDecodesAsAFrame() {
        val frame = HermesFrameCodec.decode(
            """{"jsonrpc":"2.0","id":"conn-1","method":"connector","params":{"session_id":"s-1"}}""",
        ) as HermesServerFrame.ServerRequest

        assertEquals("connector", frame.method)
        assertNull(frame.executionGeneration)
    }

    /** A request without `execution_generation` keeps it null instead of inventing one. */
    @Test
    fun aServerRequestWithoutAGenerationHasNone() {
        val frame = HermesFrameCodec.decode(
            """{"jsonrpc":"2.0","id":"req-2","method":"secret","params":{"session_id":"s-1","env_var":"KEY"}}""",
        ) as HermesServerFrame.ServerRequest

        assertEquals("secret", frame.method)
        assertNull(frame.executionGeneration)
    }

    /** An `event` is an event even when it carries an id, as iOS checks the method first. */
    @Test
    fun anEventWithAnIdStaysAnEvent() {
        val frame = HermesFrameCodec.decode(
            """{"jsonrpc":"2.0","id":"ev-1","method":"event","params":{"type":"message.delta","payload":{"text":"hi"}}}""",
        )

        assertTrue(frame is HermesServerFrame.Event)
        assertEquals("message.delta", (frame as HermesServerFrame.Event).type)
    }

    /** The answer to a server request: a bare response frame keyed by its string id. */
    @Test
    fun aServerRequestAnswerIsABareResponseKeyedByTheRequestId() {
        val answer = HermesServerAnswer(
            requestId = "req-1",
            result = buildJsonObject { put("value", "hunter2") },
        )

        assertEquals(
            """{"jsonrpc":"2.0","id":"req-1","result":{"value":"hunter2"}}""",
            answer.encode(),
        )
    }

    @Test
    fun theHandshakeReadsTheReplayEpochAndAuthority() {
        val frame = HermesFrameCodec.decode(
            """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"replay_epoch":"e-1","session_authority":true}}}""",
        ) as HermesServerFrame.Event

        val ready = HermesHandshake.ready(frame)

        assertEquals(HermesTransportState.Ready("e-1", canonicalSessions = true), ready)
    }

    @Test
    fun aReadyEventWithoutEpochIsRejected() {
        val frame = HermesFrameCodec.decode(
            """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"replay_epoch":"  "}}}""",
        ) as HermesServerFrame.Event

        assertNull(HermesHandshake.ready(frame))
    }
}
