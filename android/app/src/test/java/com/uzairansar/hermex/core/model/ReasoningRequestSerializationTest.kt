package com.uzairansar.hermex.core.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReasoningRequestSerializationTest {
    @Test
    fun theActiveSessionTravelsUnderTheSnakeCaseKey() {
        val body = Json.encodeToString(
            ReasoningRequest.serializer(),
            ReasoningRequest(effort = "xhigh", sessionId = "session-abc"),
        )

        assertTrue(body.contains("\"session_id\":\"session-abc\""))
        assertFalse(body.contains("sessionId"))
    }
}
