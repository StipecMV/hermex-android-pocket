package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ChatMessage
import com.uzairansar.hermex.core.network.HermesJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The delegated-work completion card's model (#566 S7, iOS
 * `HermesDelegatedWorkTests.testCompletionMetadataIsTolerantBoundedAndRequiresTypedDelivery`):
 * only a typed `async_delegation_complete` row is a completion, counts are bounded, and a bad
 * duration reads as none.
 */
class HermesDelegationCompletionTest {
    @Test
    fun metadataIsTolerantBoundedAndRequiresTypedDelivery() {
        val typed = ChatMessage(
            id = "delivery",
            role = "delegation_completion",
            content = "Opaque future report",
            displayKind = HermesDelegationCompletion.DISPLAY_KIND,
            displayMetadata = buildJsonObject {
                put("task_count", 1e100)
                put("completed_count", 1e100)
                put("failed_count", 3)
                put("duration_seconds", -1)
                put("delegation_id", "  deleg_future  ")
                put("future", JsonArray(listOf(JsonPrimitive(true))))
            },
        )
        val completion = HermesDelegationCompletion.from(typed)!!
        assertEquals(HermesDelegationCompletion.MAXIMUM_DISPLAY_COUNT, completion.taskCount)
        assertEquals(3, completion.failedCount)
        assertEquals(HermesDelegationCompletion.MAXIMUM_DISPLAY_COUNT - 3, completion.completedCount)
        assertNull(completion.durationSeconds)
        assertEquals("deleg_future", completion.delegationId)
        assertEquals("Opaque future report", completion.report)
        assertTrue(completion.hasFailures)

        val prefixOnly = ChatMessage(
            id = "ordinary",
            role = "user",
            content = "[ASYNC DELEGATION BATCH COMPLETE — typed-looking-user-text]",
        )
        assertNull(HermesDelegationCompletion.from(prefixOnly))
    }

    @Test
    fun decodedHostRowMapsDisplayKindRoleAndMetadata() {
        val row = """
            {
              "id": 7,
              "role": "user",
              "content": "Two workers finished",
              "display_kind": "async_delegation_complete",
              "display_metadata": {
                "task_count": 2,
                "completed_count": 1,
                "failed_count": 1,
                "delegation_id": "deleg_1",
                "duration_seconds": 75
              }
            }
        """.trimIndent()
        val message = HermesJson.decodeFromString<ChatMessage>(row)
        assertEquals("delegation_completion", message.role)
        assertEquals("async_delegation_complete", message.displayKind)
        val completion = HermesDelegationCompletion.from(message)!!
        assertEquals(2, completion.taskCount)
        assertEquals(1, completion.completedCount)
        assertEquals(1, completion.failedCount)
        assertEquals("deleg_1", completion.delegationId)
        assertEquals(75.0, completion.durationSeconds!!, 0.0)
        assertTrue(completion.hasFailures)
    }

    @Test
    fun missingMetadataFallsBackToOneSuccessfulWorkerAndFractionalCountsAreIgnored() {
        val bare = HermesDelegationCompletion.from(
            ChatMessage(
                id = "delivery",
                role = "delegation_completion",
                content = "Report",
                displayKind = HermesDelegationCompletion.DISPLAY_KIND,
                displayMetadata = JsonObject(emptyMap()),
            ),
        )!!
        assertEquals(1, bare.taskCount)
        assertEquals(1, bare.completedCount)
        assertEquals(0, bare.failedCount)
        assertFalse(bare.hasFailures)
        assertNull(bare.durationSeconds)

        val fractional = HermesDelegationCompletion.from(
            ChatMessage(
                id = "delivery",
                role = "delegation_completion",
                content = "Report",
                displayKind = HermesDelegationCompletion.DISPLAY_KIND,
                displayMetadata = JsonObject(
                    mapOf(
                        "task_count" to JsonPrimitive(2.5),
                        "duration_seconds" to JsonPrimitive(0.0),
                    ),
                ),
            ),
        )!!
        assertEquals(1, fractional.taskCount)
        assertEquals(0.0, fractional.durationSeconds!!, 0.0)
    }

    @Test
    fun durationLabelUsesNarrowTwoUnitFormat() {
        assertEquals("0s", completionDurationLabel(0.0))
        assertEquals("45s", completionDurationLabel(45.0))
        assertEquals("1m", completionDurationLabel(60.0))
        assertEquals("1m 15s", completionDurationLabel(75.0))
        assertEquals("2h 3m", completionDurationLabel(7380.0))
        assertEquals("1h", completionDurationLabel(3600.0))
    }
}
