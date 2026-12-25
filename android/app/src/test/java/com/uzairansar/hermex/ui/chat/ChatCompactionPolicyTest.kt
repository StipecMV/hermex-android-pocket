package com.uzairansar.hermex.ui.chat

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ports iOS `HermesChatTurnTests` compacting and `ChatActiveRunStatusPolicyTests` (#1734). */
class ChatCompactionPolicyTest {
    @Test
    fun compactingStartsOnCompactingAndCompressingAndEndsOnCompactedOrReady() {
        assertTrue(ChatCompactionPolicy.next(false, "status.update", status(kind = "compacting")))
        assertTrue(ChatCompactionPolicy.next(true, "status.update", status(kind = "compressing")))
        assertFalse(ChatCompactionPolicy.next(true, "status.update", status(kind = "compacted")))
        assertFalse(ChatCompactionPolicy.next(true, "status.update", status(kind = "status", text = "ready")))
        // An unrelated status update leaves the flag alone.
        assertTrue(ChatCompactionPolicy.next(true, "status.update", status(kind = "status", text = "thinking")))
    }

    @Test
    fun aCompactionEndsOnTurnEndErrorIdleInfoAndTheNextOutput() {
        assertFalse(ChatCompactionPolicy.next(true, "message.complete", JsonObject(emptyMap())))
        assertFalse(ChatCompactionPolicy.next(true, "error", JsonObject(emptyMap())))
        assertFalse(
            ChatCompactionPolicy.next(
                true,
                "session.info",
                buildJsonObject { put("running", false) },
            ),
        )
        assertTrue(
            ChatCompactionPolicy.next(
                true,
                "session.info",
                buildJsonObject { put("running", true) },
            ),
        )
        for (type in ChatCompactionPolicy.resumeTypes) {
            assertFalse("$type is output after a compaction", ChatCompactionPolicy.next(true, type, JsonObject(emptyMap())))
        }
    }

    @Test
    fun theRunStatusPillCarriesTheCompactingFlagOnlyForAnActiveRun() {
        val active = ChatActiveRunStatusPolicy.presentation(
            isStartingChat = false,
            hasActiveStream = true,
            activeStreamRecoveryState = ActiveStreamRecoveryState.Idle,
            isCancellingStream = false,
            isScrolledNearBottom = false,
            activeRunStartedAtMillis = 1_000L,
            isCompacting = true,
        )
        assertEquals(ChatActiveRunStatusKind.Active, active?.kind)
        assertTrue(active?.isCompacting == true)

        val starting = ChatActiveRunStatusPolicy.presentation(
            isStartingChat = true,
            hasActiveStream = false,
            activeStreamRecoveryState = ActiveStreamRecoveryState.Idle,
            isCancellingStream = false,
            isScrolledNearBottom = false,
            activeRunStartedAtMillis = 1_000L,
            isCompacting = true,
        )
        assertFalse(starting?.isCompacting == true)
    }

    @Test
    fun compactingKeysMatchTheIOSCatalog() {
        assertEquals("Compacting context · %@", ChatWorkingRowLabel.compactingKey)
        assertEquals("Hermes is compacting context, working for %@", ChatWorkingRowLabel.compactingAccessibilityKey)
        assertEquals("Working for %@", ChatWorkingRowLabel.workingKey)
        assertEquals("Hermes has been working for %@", ChatWorkingRowLabel.workingAccessibilityKey)
    }

    @Test
    fun statusHidesWhenTranscriptIsAtBottom() {
        assertNull(
            ChatActiveRunStatusPolicy.presentation(
                isStartingChat = false,
                hasActiveStream = true,
                activeStreamRecoveryState = ActiveStreamRecoveryState.Idle,
                isCancellingStream = false,
                isScrolledNearBottom = true,
                activeRunStartedAtMillis = null,
                isCompacting = true,
            ),
        )
    }

    private fun status(kind: String?, text: String? = null): JsonObject = buildJsonObject {
        kind?.let { put("kind", it) }
        text?.let { put("text", it) }
    }
}
