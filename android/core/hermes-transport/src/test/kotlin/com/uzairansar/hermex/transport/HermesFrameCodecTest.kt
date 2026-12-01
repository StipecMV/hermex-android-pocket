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
