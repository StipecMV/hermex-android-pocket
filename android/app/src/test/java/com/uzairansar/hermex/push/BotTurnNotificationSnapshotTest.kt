package com.uzairansar.hermex.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BotTurnNotificationSnapshotTest {
    private val key = BotTurnNotificationKey("https://hermes.test", "s1", "t1")

    @Test
    fun aToolNamesThePhaseAndNothingElse() {
        assertEquals(
            BotTurnToolActivity(BotTurnStatus.RUNNING_COMMAND, "Running command"),
            BotTurnToolActivity.forTool("shell.exec"),
        )
        assertEquals(
            BotTurnToolActivity(BotTurnStatus.SEARCHING_FILES, "Searching files"),
            BotTurnToolActivity.forTool("grep"),
        )
        assertEquals(
            BotTurnToolActivity(BotTurnStatus.READING_FILES, "Reading files"),
            BotTurnToolActivity.forTool("read_file"),
        )
        assertEquals(
            BotTurnToolActivity(BotTurnStatus.USING_TOOL, "Using web fetch"),
            BotTurnToolActivity.forTool("web_fetch"),
        )
    }

    @Test
    fun aRunningStatusOnlyNamesAPhaseOnceAToolIsKnown() {
        assertEquals(BotTurnStatus.THINKING, BotTurnStatus.fromWire("running"))
        assertEquals(
            BotTurnStatus.RUNNING_COMMAND,
            BotTurnStatus.fromWire("running", tool = "bash"),
        )
        assertEquals(BotTurnStatus.COMPLETE, BotTurnStatus.fromWire("done"))
        assertEquals(BotTurnStatus.FAILED, BotTurnStatus.fromWire("failed"))
        assertEquals(BotTurnStatus.WAITING_FOR_APPROVAL, BotTurnStatus.fromWire("waiting_for_approval"))
    }

    @Test
    fun anUnknownStatusNeverInventsAnAlert() {
        assertEquals(BotTurnStatus.STARTING, BotTurnStatus.fromWire("planning-hard"))
        assertEquals(BotTurnStatus.STARTING, BotTurnStatus.fromWire(null))
    }

    @Test
    fun onlyAFinalStatusEndsATurn() {
        assertTrue(BotTurnStatus.COMPLETE.isFinal)
        assertTrue(BotTurnStatus.CANCELLED.isFinal)
        assertFalse(BotTurnStatus.RESPONDING.isFinal)
        assertTrue(BotTurnStatus.WAITING_FOR_APPROVAL.asksForInput)
        assertFalse(BotTurnStatus.WAITING.asksForInput)
    }

    @Test
    fun theNameAndLinesArriveFoldedAndBounded() {
        val snapshot = BotTurnNotificationSnapshot.of(
            key = key,
            botName = "  Hermes\n Desk  ",
            status = BotTurnStatus.THINKING,
            activityLine = "Thinking\tabout\r\nthe answer",
            responseExcerpt = "x".repeat(200),
            chips = listOf("Plan 2 of 5", "  ", "2 workers", "3 tools", "4 unwritten"),
        )

        assertEquals("Hermes Desk", snapshot.botName)
        assertEquals("Thinking about the answer", snapshot.activityLine)
        assertEquals(140, snapshot.responseExcerpt.length)
        assertTrue(snapshot.responseExcerpt.endsWith("..."))
        assertEquals(listOf("Plan 2 of 5", "2 workers", "3 tools"), snapshot.chips)
    }

    @Test
    fun aMissingBotNameStillHasOne() {
        assertEquals("Hermes", BotTurnNotificationSnapshot.of(key, null, BotTurnStatus.STARTING).botName)
    }

    @Test
    fun theBodyFallsBackFromActivityToReplyToStatus() {
        assertEquals(
            "Running command",
            BotTurnNotificationSnapshot.of(
                key,
                "Hermes",
                BotTurnStatus.RUNNING_COMMAND,
                activityLine = "Running command",
                responseExcerpt = "ignored",
            ).body,
        )
        assertEquals(
            "Writing the answer",
            BotTurnNotificationSnapshot.of(
                key,
                "Hermes",
                BotTurnStatus.RESPONDING,
                activityLine = "   ",
                responseExcerpt = "Writing the answer",
            ).body,
        )
        assertEquals(
            "Responding",
            BotTurnNotificationSnapshot.of(key, "Hermes", BotTurnStatus.RESPONDING).body,
        )
    }

    @Test
    fun thePresentationIgnoresEverythingTheNotificationDoesNotShow() {
        val first = BotTurnNotificationSnapshot.of(
            key = key,
            botName = "Hermes",
            status = BotTurnStatus.RESPONDING,
            responseExcerpt = "Writing",
            startedAtEpochMillis = 1_000L,
        )
        val later = BotTurnNotificationSnapshot.of(
            key = key,
            botName = "Hermes",
            status = BotTurnStatus.RESPONDING,
            responseExcerpt = "Writing",
            startedAtEpochMillis = 99_000L,
        )

        assertEquals(first.presented, later.presented)
    }

    @Test
    fun theSameTurnOnTwoServersKeepsTwoNotifications() {
        val one = BotTurnNotificationKey("https://a.test", "s1", "t1")
        val two = BotTurnNotificationKey("https://b.test", "s1", "t1")

        assertTrue(one.notificationId != two.notificationId)
        assertEquals(one.notificationId, BotTurnNotificationKey("https://a.test", "s1", "t1").notificationId)
    }
}
