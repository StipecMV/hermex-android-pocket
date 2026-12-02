package com.uzairansar.hermex.push

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The write schedule of the ongoing bot-turn notification (#47), not the decision table.
 *
 * `BotTurnNotificationRelayTest` covers post / coalesce / finish for one turn. These are the
 * teardown and take-over paths: a queued coalesced write must never land on a newer turn, a
 * turn that stops being watched must not leave its card up, and finishing one turn must not
 * disturb the throttle of another.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BotTurnNotificationRelayEdgeTest {
    private val key = BotTurnNotificationKey(serverId = "https://hermes.test", sessionId = "s1", turnId = "t1")
    private val otherKey = BotTurnNotificationKey(serverId = "https://hermes.test", sessionId = "s1", turnId = "t2")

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

    private class RecordingSink : BotTurnNotificationSink {
        val posts = mutableListOf<BotTurnNotificationSnapshot>()
        val cleared = mutableListOf<BotTurnNotificationKey>()

        override fun post(snapshot: BotTurnNotificationSnapshot) {
            posts += snapshot
        }

        override fun clear(key: BotTurnNotificationKey) {
            cleared += key
        }
    }

    @Test
    fun aQueuedWriteIsDroppedWhenANewTurnTakesTheSlot() = runTest {
        val sink = RecordingSink()
        var now = 0L
        val relay = BotTurnNotificationRelay(sink, this, clock = { now })

        relay.offer(snapshot(excerpt = "Writing"))
        now = 100L
        relay.offer(snapshot(excerpt = "Writing the answer"))
        now = 200L
        relay.offer(snapshot(key = otherKey, excerpt = "Starting over"))

        advanceUntilIdle()

        // The coalesced update of turn one must not be posted after turn two replaced it.
        assertEquals(listOf(key, otherKey), sink.posts.map { it.key })
        assertEquals("Starting over", sink.posts.last().body)
        assertEquals(listOf(key), sink.cleared)
    }

    @Test
    fun anAskCancelsAQueuedWriteInFavourOfTheAlert() = runTest {
        val sink = RecordingSink()
        var now = 0L
        val relay = BotTurnNotificationRelay(sink, this, clock = { now })

        relay.offer(snapshot(excerpt = "Writing"))
        now = 100L
        relay.offer(snapshot(excerpt = "Writing the answer"))
        now = 200L
        relay.offer(
            snapshot(
                status = BotTurnStatus.WAITING_FOR_CLARIFICATION,
                activity = "Needs clarification",
                excerpt = null,
            ),
        )

        advanceUntilIdle()

        assertEquals(2, sink.posts.size)
        assertEquals(BotTurnStatus.WAITING_FOR_CLARIFICATION, sink.posts.last().status)
        assertEquals("Needs clarification", sink.posts.last().body)
    }

    @Test
    fun stopDropsTheCardWithoutTouchingTheShade() = runTest {
        val sink = RecordingSink()
        var now = 0L
        val relay = BotTurnNotificationRelay(sink, this, clock = { now })

        relay.offer(snapshot())
        runCurrent()
        relay.stop()

        assertNull(relay.shownSnapshot)
        assertEquals(emptyList<BotTurnNotificationKey>(), sink.cleared)

        // Nothing is remembered, so a turn that is watched again posts from scratch.
        now = 1_000L
        relay.offer(snapshot())
        runCurrent()

        assertEquals(2, sink.posts.size)
    }

    @Test
    fun finishingAnotherTurnLeavesTheShownOneAndItsWindowAlone() = runTest {
        val sink = RecordingSink()
        var now = 0L
        val relay = BotTurnNotificationRelay(sink, this, clock = { now })

        relay.offer(snapshot())
        runCurrent()
        relay.finish(otherKey)

        assertEquals(listOf(otherKey), sink.cleared)
        assertEquals(key, relay.shownSnapshot?.key)

        // The throttle of the shown turn is intact: an update inside the window waits.
        now = 1_000L
        relay.offer(snapshot(excerpt = "Writing the answer"))
        runCurrent()

        assertEquals(1, sink.posts.size)
        advanceUntilIdle()
        assertEquals(2, sink.posts.size)
    }

    @Test
    fun aFinishedTurnCanBeWatchedAgainFromScratch() = runTest {
        val sink = RecordingSink()
        var now = 0L
        val relay = BotTurnNotificationRelay(sink, this, clock = { now })

        relay.offer(snapshot())
        runCurrent()
        relay.offer(snapshot(status = BotTurnStatus.COMPLETE, activity = "Complete", excerpt = null))
        runCurrent()
        assertNull(relay.shownSnapshot)

        // A continued turn on the same key is posted immediately, not throttled against the
        // turn that already ended.
        now = 1_100L
        relay.offer(snapshot(excerpt = "One more thing"))
        runCurrent()

        assertEquals(2, sink.posts.size)
        assertEquals("One more thing", sink.posts.last().body)
    }
}
