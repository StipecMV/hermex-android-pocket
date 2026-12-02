package com.uzairansar.hermex.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The window arithmetic and precedence rules of the ongoing bot-turn notification (#47).
 *
 * `BotTurnNotificationPolicyTest` covers the decisions a turn takes while its state changes.
 * These are the edges around them: the exact throttle boundary, a clock that moved backwards,
 * a caller-supplied interval, the precedence of the turn key over the presentation, and the
 * branch where a turn that was already shown as finished produces more output.
 */
class BotTurnNotificationWindowTest {
    private val key = BotTurnNotificationKey(serverId = "https://hermes.test", sessionId = "s1", turnId = "t1")

    private fun snapshot(
        status: BotTurnStatus = BotTurnStatus.RESPONDING,
        activity: String? = null,
        excerpt: String? = "Writing",
        key: BotTurnNotificationKey = this.key,
    ) = BotTurnNotificationSnapshot.of(
        key = key,
        botName = "Hermes",
        status = status,
        activityLine = activity,
        responseExcerpt = excerpt,
    )

    private fun decide(
        previous: BotTurnNotificationSnapshot?,
        next: BotTurnNotificationSnapshot,
        nowMillis: Long,
        lastPostAtMillis: Long?,
        minimumIntervalMillis: Long = BotTurnNotificationPolicy.MINIMUM_UPDATE_INTERVAL_MILLIS,
    ) = BotTurnNotificationPolicy.decision(
        previous = previous,
        next = next,
        nowMillis = nowMillis,
        lastPostAtMillis = lastPostAtMillis,
        minimumIntervalMillis = minimumIntervalMillis,
    )

    @Test
    fun theDefaultIntervalMatchesIos() {
        assertEquals(1_500L, BotTurnNotificationPolicy.MINIMUM_UPDATE_INTERVAL_MILLIS)
    }

    @Test
    fun exactlyAtTheBoundaryTheWriteGoesOut() {
        assertEquals(
            BotTurnNotificationDecision.PostNow,
            decide(
                previous = snapshot(),
                next = snapshot(excerpt = "Writing the answer"),
                nowMillis = 2_500L,
                lastPostAtMillis = 1_000L,
            ),
        )
    }

    @Test
    fun oneMillisecondEarlyWaitsTheRemainingMillisecond() {
        assertEquals(
            BotTurnNotificationDecision.PostAfter(delayMillis = 1L),
            decide(
                previous = snapshot(),
                next = snapshot(excerpt = "Writing the answer"),
                nowMillis = 2_499L,
                lastPostAtMillis = 1_000L,
            ),
        )
    }

    @Test
    fun aClockThatMovedBackwardsStillSchedulesAWaitedWrite() {
        // A device clock correction must never produce a negative delay (which would mean
        // posting inside the window, the thing the throttle exists to prevent).
        val decision = decide(
            previous = snapshot(),
            next = snapshot(excerpt = "Writing the answer"),
            nowMillis = 500L,
            lastPostAtMillis = 1_000L,
        )

        assertEquals(BotTurnNotificationDecision.PostAfter(delayMillis = 2_000L), decision)
    }

    @Test
    fun aCallerSuppliedIntervalSetsTheWindow() {
        assertEquals(
            BotTurnNotificationDecision.PostAfter(delayMillis = 4_000L),
            decide(
                previous = snapshot(),
                next = snapshot(excerpt = "Writing the answer"),
                nowMillis = 2_000L,
                lastPostAtMillis = 1_000L,
                minimumIntervalMillis = 5_000L,
            ),
        )
        assertEquals(
            BotTurnNotificationDecision.PostNow,
            decide(
                previous = snapshot(),
                next = snapshot(excerpt = "Writing the answer"),
                nowMillis = 6_000L,
                lastPostAtMillis = 1_000L,
                minimumIntervalMillis = 5_000L,
            ),
        )
    }

    @Test
    fun aDifferentTurnWinsOverAnIdenticalPresentation() {
        // The key is checked before the presentation, so two turns that happen to draw the
        // same card are still two notifications.
        val other = BotTurnNotificationKey("https://hermes.test", "s1", "t2")

        assertEquals(
            BotTurnNotificationDecision.PostNow,
            decide(
                previous = snapshot(),
                next = snapshot(key = other),
                nowMillis = 1_000L,
                lastPostAtMillis = 1_000L,
            ),
        )
    }

    @Test
    fun aTurnShownAsFinishedUpdatesImmediatelyWhenItSaysMore() {
        // A stream that resumes after its terminal frame is a real change, not a throttled
        // token update: post it, so the card never stays stuck on "Complete".
        assertEquals(
            BotTurnNotificationDecision.PostNow,
            decide(
                previous = snapshot(status = BotTurnStatus.COMPLETE, activity = "Complete", excerpt = null),
                next = snapshot(status = BotTurnStatus.RESPONDING, excerpt = "One more thing"),
                nowMillis = 1_050L,
                lastPostAtMillis = 1_000L,
            ),
        )
    }

    @Test
    fun aFinalSnapshotWithNoChangeStillEndsTheNotification() {
        // Even inside the throttle window, the terminal frame drops the card: the user must
        // not keep seeing "Responding" for a turn that is over.
        assertEquals(
            BotTurnNotificationDecision.Finish,
            decide(
                previous = snapshot(status = BotTurnStatus.COMPLETE, activity = "Complete", excerpt = null),
                next = snapshot(status = BotTurnStatus.COMPLETE, activity = "Complete", excerpt = null),
                nowMillis = 1_100L,
                lastPostAtMillis = 1_000L,
            ),
        )
    }

    @Test
    fun aMissingPostTimestampNeverThrottles() {
        // Nothing has been posted for this turn yet, so there is no window to respect.
        assertEquals(
            BotTurnNotificationDecision.PostNow,
            decide(
                previous = snapshot(),
                next = snapshot(excerpt = "Writing the answer"),
                nowMillis = 1_000L,
                lastPostAtMillis = null,
            ),
        )
    }

    @Test
    fun bothThePreferenceAndThePermissionAreRequired() {
        assertFalse(BotTurnNotificationPolicy.canPost(preferenceEnabled = false, canPostNotifications = false))
        assertTrue(BotTurnNotificationPolicy.canPost(preferenceEnabled = true, canPostNotifications = true))
    }
}
