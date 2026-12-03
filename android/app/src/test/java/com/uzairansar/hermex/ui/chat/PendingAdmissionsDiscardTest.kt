package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.transport.HermesCalls
import com.uzairansar.hermex.transport.HermesFence
import com.uzairansar.hermex.transport.HermesMethod
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Discard's wire shape (#235, iOS `HermesCall.promptResolveUnknown`): the lost admission by id,
 * fenced by the Profile and the generation the host lost it under. Nothing else is sent.
 */
class PendingAdmissionsDiscardTest {

    @Test
    fun `discard acknowledges the admission with its own generation`() {
        val params = HermesCalls.promptResolveUnknown(
            sessionId = "session-1",
            admissionId = "adm-lost",
            fence = HermesFence(profile = "personal", generation = 7),
        )

        assertEquals("prompt.resolve_unknown", HermesMethod.PromptResolveUnknown)
        assertEquals("session-1", params["session_id"]?.jsonPrimitive?.content)
        assertEquals("adm-lost", params["admission_id"]?.jsonPrimitive?.content)
        assertEquals("personal", params["profile"]?.jsonPrimitive?.content)
        assertEquals(7, params["execution_generation"]?.jsonPrimitive?.int)
        assertEquals(
            setOf("session_id", "admission_id", "profile", "execution_generation"),
            params.keys,
        )
    }
}
