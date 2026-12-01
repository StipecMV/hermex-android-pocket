package com.uzairansar.hermex.transport

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The handshake rule from iOS 2.2.0 (`BotClient.connect`, #775): announce
 * `client.capabilities {server_requests: true}` after `gateway.ready`, tolerate a refusal, and
 * let nothing else write before the handshake returns.
 */
class HermesHandshakePolicyTest {
    @Test
    fun theAnnouncementCarriesOnlyServerRequests() {
        assertEquals(
            buildJsonObject { put("server_requests", JsonPrimitive(true)) },
            HermesHandshakePolicy.capabilitiesParams(),
        )
        assertEquals(true, HermesHandshakePolicy.SERVER_REQUESTS)
    }

    @Test
    fun nothingMayBeSentBeforeTheHandshakeIsReady() {
        assertFalse(HermesHandshakePolicy.maySend(HermesTransportState.Disconnected))
        assertFalse(HermesHandshakePolicy.maySend(HermesTransportState.Connecting))
    }

    @Test
    fun aReadyOrAttachedSocketMayBeWrittenTo() {
        assertTrue(HermesHandshakePolicy.maySend(HermesTransportState.Ready("e-1", canonicalSessions = false)))
        assertTrue(HermesHandshakePolicy.maySend(HermesTransportState.Ready("e-1", canonicalSessions = true)))
        assertTrue(
            HermesHandshakePolicy.maySend(HermesTransportState.Attached(profile = "work", sessionId = "s-1")),
        )
    }

    @Test
    fun onlyAGatewayReadyWithAnEpochIsTheHandshake() {
        assertTrue(
            HermesHandshakePolicy.isReady(
                HermesServerFrame.Event(
                    type = "gateway.ready",
                    payload = buildJsonObject { put("replay_epoch", JsonPrimitive("e-1")) },
                ),
            ),
        )
        assertFalse(
            "an epoch-less ready is not usable",
            HermesHandshakePolicy.isReady(
                HermesServerFrame.Event(
                    type = "gateway.ready",
                    payload = buildJsonObject { put("replay_epoch", JsonPrimitive(" ")) },
                ),
            ),
        )
        assertFalse(
            HermesHandshakePolicy.isReady(
                HermesServerFrame.Event(
                    type = "message.delta",
                    payload = buildJsonObject { put("text", JsonPrimitive("hi")) },
                ),
            ),
        )
    }

    @Test
    fun anAcceptedAnnouncementMeansServerRequestsAreSupported() {
        assertEquals(
            HermesCapabilities.Supported,
            HermesCapabilities.Unknown.after(HermesCapabilityAnswer.Accepted),
        )
    }

    @Test
    fun aRefusalIsRecordedAndNeverFatal() {
        val answer = HermesHandshakePolicy.capabilityAnswer(
            HermesServerFrame.Failure(
                id = 1,
                error = buildJsonObject { put("code", JsonPrimitive(-32601)) },
            ),
        )
        assertEquals(HermesCapabilityAnswer.Rejected(-32601), answer)
        assertEquals(HermesCapabilities.Unsupported, HermesCapabilities.Unknown.after(answer!!))
    }

    @Test
    fun aResponseIsAnAcceptanceAndAnEventIsNotAnAnswer() {
        val accepted = HermesHandshakePolicy.capabilityAnswer(
            HermesServerFrame.Response(id = 1, result = JsonObject(emptyMap())),
        )
        assertEquals(HermesCapabilityAnswer.Accepted, accepted)
        assertNull(
            HermesHandshakePolicy.capabilityAnswer(
                HermesServerFrame.Event(
                    type = "message.delta",
                    payload = buildJsonObject { put("text", JsonPrimitive("hi")) },
                ),
            ),
        )
    }
}
