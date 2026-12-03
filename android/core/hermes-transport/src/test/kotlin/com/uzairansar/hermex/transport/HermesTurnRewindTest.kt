package com.uzairansar.hermex.transport

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The canonical rewind a Hermes turn's Retry sends (#261), pinned to iOS
 * `HermesChatTurnCoordinator.rewind` (`:995-1046`) and `BotPromptMode.send.outcome` (`:47-57`).
 */
class HermesTurnRewindTest {
    private val fence = HermesSessionFence(
        profile = "review",
        sessionId = "sess-1",
        requestId = "req-1",
        revision = 7,
        generation = 2,
    )

    @Test
    fun theCutIsAFencedSessionMutateRewind() {
        val request = HermesTurnRewind.mutate(fence, targetMessageId = 43)

        assertEquals("session.mutate", request.method)
        val params = request.params
        assertEquals("review", params["profile"]?.jsonPrimitive?.content)
        assertEquals("sess-1", params["session_id"]?.jsonPrimitive?.content)
        assertEquals("req-1", params["request_id"]?.jsonPrimitive?.content)
        assertEquals("7", params["expected_revision"]?.jsonPrimitive?.content)
        assertEquals("2", params["expected_generation"]?.jsonPrimitive?.content)
        assertEquals("rewind", params["operation"]?.jsonPrimitive?.content)
        assertEquals("43", params["payload"]?.jsonObject?.get("target_message_id")?.jsonPrimitive?.content)
    }

    @Test
    fun theSendIsAQueuedPromptSubmitWithASubmissionFence() {
        val params = HermesTurnRewind.submit("sess-1", "retry me", "sub-1", "review")

        assertEquals("sess-1", params["session_id"]?.jsonPrimitive?.content)
        assertEquals("retry me", params["text"]?.jsonPrimitive?.content)
        assertEquals("sub-1", params["submission_id"]?.jsonPrimitive?.content)
        assertEquals("review", params["profile"]?.jsonPrimitive?.content)
        assertEquals("true", params["queued"]?.jsonPrimitive?.content)
    }

    @Test
    fun only4018HidesRetry() {
        assertTrue(HermesTurnRewind.refusesCut(4018))
        assertFalse(HermesTurnRewind.refusesCut(4020))
        assertFalse(HermesTurnRewind.refusesCut(null))
    }

    @Test
    fun anAdmissionNeedsAnAdmissionIdAndAQueuedOrStartedStatus() {
        assertTrue(HermesTurnRewind.admitted(Json.parseToJsonElement("""{"admission_id":"a","status":"queued"}""").jsonObject))
        assertTrue(HermesTurnRewind.admitted(Json.parseToJsonElement("""{"admission_id":"a","status":"started"}""").jsonObject))
        assertFalse(HermesTurnRewind.admitted(Json.parseToJsonElement("""{"status":"queued"}""").jsonObject))
        assertFalse(HermesTurnRewind.admitted(Json.parseToJsonElement("""{"admission_id":"a","status":"refused"}""").jsonObject))
        assertFalse(HermesTurnRewind.admitted(Json.parseToJsonElement("""{"admission_id":"","status":"queued"}""").jsonObject))
    }
}
