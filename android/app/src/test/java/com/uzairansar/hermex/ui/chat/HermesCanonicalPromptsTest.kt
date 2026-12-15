package com.uzairansar.hermex.ui.chat

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The canonical snapshot's prompts projected into `open_requests` (#379, iOS
 * `HermesCanonicalPrompts`, `HermesCanonicalProtocol.swift:152-172`).
 */
class HermesCanonicalPromptsTest {
    private fun prompt(
        id: String?,
        kind: String?,
        generation: JsonElement? = JsonPrimitive(3),
    ): JsonObject = buildJsonObject {
        if (id != null) put("prompt_id", id)
        if (kind != null) put("kind", kind)
        if (generation != null) put("execution_generation", generation)
        put("command", "rm -rf build")
        put("description", "Delete the build directory")
    }

    @Test
    fun anApprovalPromptBecomesAServerRequestEnvelope() {
        val envelope = HermesCanonicalPrompts.envelope(prompt("p-1", "approval"), "sess-1")!!

        assertEquals("p-1", envelope.str("id"))
        assertEquals("approval", envelope.str("method"))
        val params = envelope["params"] as JsonObject
        assertEquals("sess-1", params.str("session_id"))
        assertEquals("p-1", params.str("request_id"))
        assertEquals("rm -rf build", params.str("command"))
        assertEquals(3, (params["execution_generation"] as JsonPrimitive).int)
        assertNull(params["prompt_id"])
        assertNull(params["kind"])
    }

    @Test
    fun aClarifyPromptHasNoRequestId() {
        val params = HermesCanonicalPrompts.envelope(prompt("p-2", "clarify"), "sess-1")!!["params"] as JsonObject

        assertNull(params["request_id"])
        assertEquals("sess-1", params.str("session_id"))
    }

    @Test
    fun promptsThatAreNotApprovalOrClarifyAreSkipped() {
        assertNull(HermesCanonicalPrompts.envelope(prompt(null, "approval"), "s"))
        assertNull(HermesCanonicalPrompts.envelope(prompt("", "approval"), "s"))
        assertNull(HermesCanonicalPrompts.envelope(prompt("p", null), "s"))
        assertNull(HermesCanonicalPrompts.envelope(prompt("p", "theme"), "s"))
        assertNull(HermesCanonicalPrompts.envelope(prompt("p", "approval", generation = null), "s"))
        assertNull(
            HermesCanonicalPrompts.envelope(prompt("p", "approval", generation = JsonPrimitive("3")), "s"),
        )
    }

    @Test
    fun projectingAddsPromptsToOpenRequestsAndKeepsTheExistingOnes() {
        val existing = buildJsonObject {
            put("id", "t-1")
            put("method", "theme.pick")
            put("params", buildJsonObject {})
        }
        val snapshot = buildJsonObject {
            put("open_requests", buildJsonArray { add(existing) })
            put(
                "prompts",
                buildJsonArray {
                    add(prompt("p-1", "approval"))
                    add(prompt("p-2", "clarify"))
                    add(prompt(null, "approval"))
                },
            )
        }

        val projected = HermesCanonicalPrompts.projecting(snapshot, "sess-1")
        val rows = projected["open_requests"] as JsonArray

        assertEquals(3, rows.size)
        assertEquals("t-1", (rows[0] as JsonObject).str("id"))
        assertEquals("p-1", (rows[1] as JsonObject).str("id"))
        assertEquals("p-2", (rows[2] as JsonObject).str("id"))
    }

    @Test
    fun aSnapshotWithoutPromptsIsLeftAsItIs() {
        val noPrompts = buildJsonObject { put("prompts", buildJsonArray { }) }
        assertEquals(noPrompts, HermesCanonicalPrompts.projecting(noPrompts, "sess-1"))

        val onlyInvalid = buildJsonObject { put("prompts", buildJsonArray { add(prompt(null, "approval")) }) }
        assertEquals(onlyInvalid, HermesCanonicalPrompts.projecting(onlyInvalid, "sess-1"))
    }

    @Test
    fun aProjectedRowFramesAsAServerRequestWithItsGeneration() {
        val envelope = HermesCanonicalPrompts.envelope(prompt("p-1", "approval"), "sess-1")!!
        val frame = HermesCanonicalPrompts.frame(envelope)!!

        assertEquals("p-1", frame.id)
        assertEquals("approval", frame.method)
        assertEquals(3, frame.executionGeneration)
        assertEquals("sess-1", (frame.params["session_id"] as JsonPrimitive).content)
    }
}

private fun JsonObject.str(key: String): String =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content ?: ""
