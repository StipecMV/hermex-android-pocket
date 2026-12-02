package com.uzairansar.hermex.ui.bots

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Seen/unread rules for roster rows (iOS `BotInbox.isUnread`/`markSeen`/`noteReturn`,
 * `BotInbox.swift:336-355`).
 */
class BotSeenTest {
    @Test
    fun aRowWithoutAWatermarkReadsSeen() {
        // The first roster load seeds the map instead of announcing every bot as unread.
        assertFalse(BotSeen.isUnread(bot("review", lastActiveAt = 500.0), emptyMap()))
    }

    @Test
    fun activityPastTheWatermarkReadsUnread() {
        assertTrue(BotSeen.isUnread(bot("review", lastActiveAt = 500.0), mapOf("review" to 400.0)))
    }

    @Test
    fun activityAtOrBeforeTheWatermarkReadsSeen() {
        assertFalse(BotSeen.isUnread(bot("review", lastActiveAt = 400.0), mapOf("review" to 400.0)))
        assertFalse(BotSeen.isUnread(bot("review", lastActiveAt = 300.0), mapOf("review" to 400.0)))
    }

    @Test
    fun aRowWithNoActivityIsNeverUnread() {
        assertFalse(BotSeen.isUnread(bot("review"), mapOf("review" to 1.0)))
    }

    @Test
    fun openingABotMarksTheActivityOnScreenSeen() {
        val seen = BotSeen.opened(bot("review", lastActiveAt = 700.0), mapOf("review" to 100.0))

        assertEquals(mapOf("review" to 700.0), seen)
        assertFalse(BotSeen.isUnread(bot("review", lastActiveAt = 700.0), seen))
    }

    @Test
    fun openingABotWithNoActivityChangesNothing() {
        val seen = BotSeen.opened(bot("review"), mapOf("other" to 100.0))

        assertEquals(mapOf("other" to 100.0), seen)
    }

    @Test
    fun returningMarksTheRefreshedActivitySeenOnce() {
        // Opening recorded what the row showed; the chat then produced an answer, so the
        // refreshed roster is newer and would read unread until the return is recorded.
        val opened = BotSeen.opened(bot("review", lastActiveAt = 700.0), emptyMap())
        val refreshed = bot("review", lastActiveAt = 900.0)
        assertTrue(BotSeen.isUnread(refreshed, opened))

        val returned = BotSeen.noteReturn(refreshed, opened)

        assertEquals(mapOf("review" to 900.0), returned)
        assertFalse(BotSeen.isUnread(refreshed, returned))
        // Activity after the return is new again.
        assertTrue(BotSeen.isUnread(bot("review", lastActiveAt = 1_000.0), returned))
    }

    @Test
    fun watermarksArePerBot() {
        val seen = BotSeen.opened(bot("review", lastActiveAt = 700.0), mapOf("writer" to 100.0))

        assertEquals(100.0, seen["writer"])
        assertEquals(700.0, seen["review"])
        assertTrue(BotSeen.isUnread(bot("writer", lastActiveAt = 200.0), seen))
    }

    private fun bot(id: String, lastActiveAt: Double? = null): BotSummary = BotSummary(
        id = id,
        name = id,
        description = null,
        model = null,
        isActive = false,
        isDefault = false,
        lastActiveAt = lastActiveAt,
    )
}
