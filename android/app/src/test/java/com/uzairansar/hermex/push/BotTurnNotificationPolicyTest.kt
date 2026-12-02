package com.uzairansar.hermex.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BotTurnNotificationPolicyTest {
    private val key = BotTurnNotificationKey(serverId = "https://hermes.test", sessionId = "s1", turnId = "t1")

    private fun snapshot(
        status: BotTurnStatus = BotTurnStatus.RESPONDING,
        activity: String? = null,
        excerpt: String? = "Writing the answer",
        chips: List<String> = emptyList(),
        key: BotTurnNotificationKey = this.key,
    ) = BotTurnNotificationSnapshot.of(
        key = key,
        botName = "Hermes",
        status = status,
        activityLine = activity,
        responseExcerpt = excerpt,
        chips = chips,
    )

    @Test
    fun firstSnapshotOfATurnPosts() {
        assertEquals(
            BotTurnNotificationDecision.PostNow,
            BotTurnNotificationPolicy.decision(
                previous = null,
                next = snapshot(),
                nowMillis = 1_000L,
                lastPostAtMillis = null,
            ),
        )
    }

    @Test
    fun unchangedStateIsNeverReposted() {
        val shown = snapshot()
        assertEquals(
            BotTurnNotificationDecision.Ignore,
            BotTurnNotificationPolicy.decision(
                previous = shown,
                next = snapshot(),
                nowMillis = 10_000L,
                lastPostAtMillis = 1_000L,
            ),
        )
    }

    @Test
    fun aNewClockReadingAloneIsNotAChange() {
        val shown = snapshot()
        val later = BotTurnNotificationSnapshot.of(
            key = key,
            botName = "Hermes",
            status = BotTurnStatus.RESPONDING,
            responseExcerpt = "Writing the answer",
            startedAtEpochMillis = 99_000L,
        )
        assertEquals(
            BotTurnNotificationDecision.Ignore,
            BotTurnNotificationPolicy.decision(
                previous = shown,
                next = later,
                nowMillis = 500_000L,
                lastPostAtMillis = 10_000L,
            ),
        )
    }

    @Test
    fun changedExcerptPostsOnceTheWindowIsClosed() {
        assertEquals(
            BotTurnNotificationDecision.PostNow,
            BotTurnNotificationPolicy.decision(
                previous = snapshot(excerpt = "Writing"),
                next = snapshot(excerpt = "Writing the answer"),
                nowMillis = 3_500L,
                lastPostAtMillis = 1_000L,
            ),
        )
    }

    @Test
    fun burstInsideTheWindowIsCoalescedUntilItCloses() {
        assertEquals(
            BotTurnNotificationDecision.PostAfter(delayMillis = 500L),
            BotTurnNotificationPolicy.decision(
                previous = snapshot(excerpt = "Writing"),
                next = snapshot(excerpt = "Writing the answer"),
                nowMillis = 2_000L,
                lastPostAtMillis = 1_000L,
            ),
        )
    }

    @Test
    fun aToolChangeIsVisibleImmediately() {
        assertEquals(
            BotTurnNotificationDecision.PostNow,
            BotTurnNotificationPolicy.decision(
                previous = snapshot(status = BotTurnStatus.THINKING, excerpt = null),
                next = snapshot(
                    status = BotTurnStatus.RUNNING_COMMAND,
                    activity = "Running command",
                    excerpt = null,
                ),
                nowMillis = 1_200L,
                lastPostAtMillis = 1_000L,
            ),
        )
    }

    @Test
    fun chipCountsWaitForTheWindowLikeTokens() {
        assertEquals(
            BotTurnNotificationDecision.PostAfter(delayMillis = 1_200L),
            BotTurnNotificationPolicy.decision(
                previous = snapshot(status = BotTurnStatus.THINKING, excerpt = null, chips = listOf("2 workers")),
                next = snapshot(status = BotTurnStatus.THINKING, excerpt = null, chips = listOf("3 workers")),
                nowMillis = 1_300L,
                lastPostAtMillis = 1_000L,
            ),
        )
    }

    @Test
    fun anAskSkipsTheThrottle() {
        assertEquals(
            BotTurnNotificationDecision.PostNow,
            BotTurnNotificationPolicy.decision(
                previous = snapshot(status = BotTurnStatus.RESPONDING, excerpt = "Writing"),
                next = snapshot(
                    status = BotTurnStatus.WAITING_FOR_APPROVAL,
                    activity = "Waiting for approval",
                    excerpt = null,
                ),
                nowMillis = 1_100L,
                lastPostAtMillis = 1_000L,
            ),
        )
    }

    @Test
    fun aFinalStatusFinishesTheNotification() {
        assertEquals(
            BotTurnNotificationDecision.Finish,
            BotTurnNotificationPolicy.decision(
                previous = snapshot(status = BotTurnStatus.RESPONDING),
                next = snapshot(status = BotTurnStatus.COMPLETE, activity = "Complete", excerpt = null),
                nowMillis = 1_100L,
                lastPostAtMillis = 1_000L,
            ),
        )
    }

    @Test
    fun aTurnThatEndedBeforeItWasShownPostsNothing() {
        assertEquals(
            BotTurnNotificationDecision.Finish,
            BotTurnNotificationPolicy.decision(
                previous = null,
                next = snapshot(status = BotTurnStatus.FAILED, activity = "Failed", excerpt = null),
                nowMillis = 1_000L,
                lastPostAtMillis = null,
            ),
        )
    }

    @Test
    fun anotherTurnPostsAndTakesOverTheSlot() {
        val other = BotTurnNotificationKey("https://hermes.test", "s1", "t2")
        assertEquals(
            BotTurnNotificationDecision.PostNow,
            BotTurnNotificationPolicy.decision(
                previous = snapshot(),
                next = snapshot(key = other),
                nowMillis = 1_100L,
                lastPostAtMillis = 1_000L,
            ),
        )
    }

    @Test
    fun onlyAPreferenceThatIsOnAndAPermissionThatIsGrantedMayPost() {
        assertTrue(BotTurnNotificationPolicy.canPost(preferenceEnabled = true, canPostNotifications = true))
        assertFalse(BotTurnNotificationPolicy.canPost(preferenceEnabled = false, canPostNotifications = true))
        assertFalse(BotTurnNotificationPolicy.canPost(preferenceEnabled = true, canPostNotifications = false))
    }

    @Test
    fun aTurnWithoutAClosedAskKeepsItsLastPost() {
        // The same ask repeated by a reconnecting stream is not a second alert.
        assertEquals(
            BotTurnNotificationDecision.Ignore,
            BotTurnNotificationPolicy.decision(
                previous = snapshot(
                    status = BotTurnStatus.WAITING_FOR_CLARIFICATION,
                    activity = "Needs clarification",
                    excerpt = null,
                ),
                next = snapshot(
                    status = BotTurnStatus.WAITING_FOR_CLARIFICATION,
                    activity = "Needs clarification",
                    excerpt = null,
                ),
                nowMillis = 30_000L,
                lastPostAtMillis = 1_000L,
            ),
        )
    }
}
