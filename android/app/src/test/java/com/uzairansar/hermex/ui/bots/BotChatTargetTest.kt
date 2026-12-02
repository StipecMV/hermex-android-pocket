package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.model.SessionSummary
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Where opening a bot lands (`BotSummary.kt`, iOS `BotInbox` resume rule, `492afe81`).
 *
 * The REST roster carries no canonical chat id, so the newest live session of that Profile
 * stands in for it. These are the selection rules: only the bot's own live sessions count,
 * archived and blank rows never win, activity falls back `last_message_at` → `updated_at` →
 * `created_at`, and a tie is settled by id so the choice never depends on list order.
 */
class BotChatTargetTest {
    @Test
    fun theNewestSessionOfThatProfileIsResumed() {
        val target = botChatTarget(
            "review",
            listOf(
                session("old", profile = "review", lastMessageAt = 100.0),
                session("new", profile = "review", lastMessageAt = 300.0),
                session("middle", profile = "review", lastMessageAt = 200.0),
            ),
        )

        assertEquals(BotChatTarget.Resume("new"), target)
    }

    @Test
    fun activityFallsBackToUpdatedAtThenCreatedAtWithinARow() {
        // A row's own activity falls back from last_message_at to updated_at to created_at.
        val byUpdated = botChatTarget(
            "review",
            listOf(
                session("created-only", profile = "review", createdAt = 50.0),
                session("updated", profile = "review", updatedAt = 400.0, createdAt = 10.0),
            ),
        )
        assertEquals(BotChatTarget.Resume("updated"), byUpdated)

        val byCreated = botChatTarget(
            "review",
            listOf(
                session("older", profile = "review", createdAt = 100.0),
                session("newer", profile = "review", createdAt = 200.0),
            ),
        )
        assertEquals(BotChatTarget.Resume("newer"), byCreated)
    }

    @Test
    fun aSessionWithNoTimestampsStillLosesToADatedOne() {
        val target = botChatTarget(
            "review",
            listOf(
                session("undated", profile = "review"),
                session("dated", profile = "review", lastMessageAt = 1.0),
            ),
        )

        assertEquals(BotChatTarget.Resume("dated"), target)
    }

    @Test
    fun archivedSessionsNeverCount() {
        val target = botChatTarget(
            "review",
            listOf(
                session("live", profile = "review", lastMessageAt = 100.0),
                session("archived", profile = "review", lastMessageAt = 900.0, archived = true),
            ),
        )

        assertEquals(BotChatTarget.Resume("live"), target)

        assertEquals(
            BotChatTarget.Create,
            botChatTarget(
                "review",
                listOf(session("archived", profile = "review", lastMessageAt = 900.0, archived = true)),
            ),
        )
    }

    @Test
    fun otherProfilesAndBlankSessionIdsAreIgnored() {
        val target = botChatTarget(
            "review",
            listOf(
                session("main-chat", profile = "default", lastMessageAt = 900.0),
                session(null, profile = "review", lastMessageAt = 800.0),
                session("   ", profile = "review", lastMessageAt = 700.0),
                session("review-chat", profile = "review", lastMessageAt = 100.0),
            ),
        )

        assertEquals(BotChatTarget.Resume("review-chat"), target)
    }

    @Test
    fun theProfileNameIsMatchedAfterTrimmingBothSides() {
        val target = botChatTarget(
            "  review  ",
            listOf(session("chat", profile = " review ", lastMessageAt = 5.0)),
        )

        assertEquals(BotChatTarget.Resume("chat"), target)
    }

    @Test
    fun aTieOnActivityIsSettledBySessionIdNotListOrder() {
        val tie = listOf(
            session("bravo", profile = "review", lastMessageAt = 400.0),
            session("alpha", profile = "review", lastMessageAt = 400.0),
        )

        assertEquals(BotChatTarget.Resume("alpha"), botChatTarget("review", tie))
        assertEquals(BotChatTarget.Resume("alpha"), botChatTarget("review", tie.reversed()))
    }

    @Test
    fun aBotWithNoSessionsAsksTheHostToCreateOne() {
        assertEquals(BotChatTarget.Create, botChatTarget("review", emptyList()))
        assertEquals(
            BotChatTarget.Create,
            botChatTarget("", listOf(session("chat", profile = "", lastMessageAt = 1.0))),
        )
        assertEquals(
            BotChatTarget.Create,
            botChatTarget("   ", listOf(session("chat", profile = "review", lastMessageAt = 1.0))),
        )
    }

    private fun session(
        id: String?,
        profile: String?,
        lastMessageAt: Double? = null,
        updatedAt: Double? = null,
        createdAt: Double? = null,
        archived: Boolean? = null,
    ): SessionSummary = SessionSummary(
        sessionId = id,
        profile = profile,
        lastMessageAt = lastMessageAt,
        updatedAt = updatedAt,
        createdAt = createdAt,
        archived = archived,
    )
}
