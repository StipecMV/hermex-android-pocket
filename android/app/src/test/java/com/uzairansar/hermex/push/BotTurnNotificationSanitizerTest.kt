package com.uzairansar.hermex.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The sanitizing half of the ongoing bot-turn notification (#47): what a locked screen may
 * show. iOS `AgentRunActivitySanitizer` caps every field and folds newlines; only counts and
 * tool names travel, never reply text. `BotTurnNotificationSnapshotTest` covers the main
 * presentation rules; these are the naming and identity edges.
 */
class BotTurnNotificationSanitizerTest {
    private val key = BotTurnNotificationKey("https://hermes.test", "s1", "t1")

    @Test
    fun aToolPathNeverReachesTheNotification() {
        // Both separators, and a nested path, reduce to the tool's own name.
        assertEquals("read file", BotTurnNotificationSanitizer.toolLabel("C:\\Tools\\fs\\read_file"))
        assertEquals("web fetch", BotTurnNotificationSanitizer.toolLabel("/usr/local/bin/web-fetch"))
    }

    @Test
    fun aMissingToolNameStillHasALabel() {
        assertEquals("tool", BotTurnNotificationSanitizer.toolLabel(null))
        assertEquals("tool", BotTurnNotificationSanitizer.toolLabel("   "))
        assertEquals("tool", BotTurnNotificationSanitizer.toolLabel("/"))
    }

    @Test
    fun aLongToolLabelIsTruncatedRatherThanShownInFull() {
        val label = BotTurnNotificationSanitizer.toolLabel("a".repeat(60))

        assertEquals(BotTurnNotificationSanitizer.MAXIMUM_TOOL_LABEL_CHARACTERS, label.length)
        assertTrue(label.endsWith("..."))
    }

    @Test
    fun everyLineIsFoldedAndBounded() {
        val activity = BotTurnNotificationSanitizer.activityLine("x".repeat(200))
        assertEquals(BotTurnNotificationSanitizer.MAXIMUM_ACTIVITY_CHARACTERS, activity.length)
        assertTrue(activity.endsWith("..."))

        val name = BotTurnNotificationSanitizer.botName("y".repeat(200))
        assertEquals(BotTurnNotificationSanitizer.MAXIMUM_BOT_NAME_CHARACTERS, name.length)
        assertTrue(name.endsWith("..."))
    }

    @Test
    fun aChipIsBoundedAndTheListIsCapped() {
        val chips = BotTurnNotificationSanitizer.chips(
            listOf("c".repeat(60), "second", "third", "dropped"),
        )

        assertEquals(3, chips.size)
        assertEquals(BotTurnNotificationSanitizer.MAXIMUM_CHIP_CHARACTERS, chips.first().length)
        assertTrue(chips.first().endsWith("..."))
        assertFalse(chips.contains("dropped"))
    }

    @Test
    fun theChipLineJoinsWithDotSeparatorsAndIsNullWhenEmpty() {
        val snapshot = BotTurnNotificationSnapshot.of(
            key = key,
            botName = "Hermes",
            status = BotTurnStatus.RUNNING_COMMAND,
            chips = listOf("Plan 2 of 5", "2 workers"),
        )

        assertEquals("Plan 2 of 5 · 2 workers", snapshot.chipsLine)
        assertNull(
            BotTurnNotificationSnapshot.of(key, "Hermes", BotTurnStatus.RUNNING_COMMAND, chips = listOf("  "))
                .chipsLine,
        )
    }

    @Test
    fun aTurnIsIdentifiedByServerSessionAndTurn() {
        val same = BotTurnNotificationKey("https://hermes.test", "s1", "t1")

        assertEquals(key.notificationId, same.notificationId)
        assertNotEquals(key.notificationId, key.copy(sessionId = "s2").notificationId)
        assertNotEquals(key.notificationId, key.copy(turnId = "t2").notificationId)
    }

    @Test
    fun theNotificationIdDoesNotInheritStringHashCollisions() {
        // `"Aa".hashCode() == "BB".hashCode()` is the classic collision that would let one
        // turn's update land on another turn's notification if the id were a plain hash.
        assertEquals("Aa".hashCode(), "BB".hashCode())

        val first = BotTurnNotificationKey("Aa", "s1", "t1")
        val second = BotTurnNotificationKey("BB", "s1", "t1")

        assertNotEquals(first.notificationId, second.notificationId)
    }

    @Test
    fun aWireStatusWithSurroundingSpaceStillMaps() {
        assertEquals(BotTurnStatus.COMPLETE, BotTurnStatus.fromWire("  Done  "))
        assertEquals(BotTurnStatus.CANCELLED, BotTurnStatus.fromWire("canceled"))
        assertEquals(BotTurnStatus.THINKING, BotTurnStatus.fromWire("Reasoning"))
        assertEquals(BotTurnStatus.RESPONDING, BotTurnStatus.fromWire("writing"))
        assertEquals(BotTurnStatus.WAITING_FOR_CLARIFICATION, BotTurnStatus.fromWire("clarification"))
        assertEquals(BotTurnStatus.FAILED, BotTurnStatus.fromWire("error"))
    }

    @Test
    fun aRunningTurnWithoutAToolIsJustThinking() {
        // `running` alone says nothing about the phase, so it must not claim a tool.
        assertEquals(BotTurnStatus.THINKING, BotTurnStatus.fromWire("running", tool = null))
        assertEquals(BotTurnStatus.READING_FILES, BotTurnStatus.fromWire("running", tool = "read_file"))
    }
}
