package com.uzairansar.hermex.push

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BotTurnNotificationRelayTest {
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
    fun repeatedStateWritesOnlyOnce() = runTest {
        val sink = RecordingSink()
        var now = 0L
        val relay = BotTurnNotificationRelay(sink, this, clock = { now })

        relay.offer(snapshot())
        now = 100_000L
        relay.offer(snapshot())
        runCurrent()

        assertEquals(1, sink.posts.size)
        assertEquals("Writing", sink.posts.single().body)
    }

    @Test
    fun aBurstIsCoalescedIntoOneWriteWithTheLatestState() = runTest {
        val sink = RecordingSink()
        var now = 0L
        val relay = BotTurnNotificationRelay(sink, this, clock = { now })

        relay.offer(snapshot(excerpt = "Writing"))
        now = 200L
        relay.offer(snapshot(excerpt = "Writing the"))
        now = 400L
        relay.offer(snapshot(excerpt = "Writing the answer"))
        runCurrent()

        assertEquals(1, sink.posts.size)

        advanceUntilIdle()

        assertEquals(2, sink.posts.size)
        assertEquals("Writing the answer", sink.posts.last().body)
    }

    @Test
    fun anAskIsWrittenWithoutWaitingForTheWindow() = runTest {
        val sink = RecordingSink()
        var now = 0L
        val relay = BotTurnNotificationRelay(sink, this, clock = { now })

        relay.offer(snapshot(excerpt = "Writing"))
        now = 300L
        relay.offer(
            snapshot(
                status = BotTurnStatus.WAITING_FOR_APPROVAL,
                activity = "Waiting for approval",
                excerpt = null,
            ),
        )
        runCurrent()

        assertEquals(2, sink.posts.size)
        assertEquals(BotTurnStatus.WAITING_FOR_APPROVAL, sink.posts.last().status)
    }

    @Test
    fun aFinalStatusRemovesTheNotificationAndForgetsTheTurn() = runTest {
        val sink = RecordingSink()
        var now = 0L
        val relay = BotTurnNotificationRelay(sink, this, clock = { now })

        relay.offer(snapshot())
        runCurrent()
        now = 2_000L
        relay.offer(snapshot(status = BotTurnStatus.COMPLETE, activity = "Complete", excerpt = null))
        runCurrent()

        assertEquals(listOf(key), sink.cleared)
        assertNull(relay.shownSnapshot)
        assertEquals(1, sink.posts.size)
    }

    @Test
    fun aNewTurnRetiresTheOneStillShowing() = runTest {
        val sink = RecordingSink()
        var now = 0L
        val relay = BotTurnNotificationRelay(sink, this, clock = { now })

        relay.offer(snapshot())
        runCurrent()
        now = 5_000L
        relay.offer(snapshot(key = otherKey, excerpt = "Starting over"))
        runCurrent()

        assertEquals(listOf(key), sink.cleared)
        assertEquals(2, sink.posts.size)
        assertEquals(otherKey, sink.posts.last().key)
    }

    @Test
    fun attachFollowsTheFlowAndStopsWhenTheSurfaceLetsGo() = runTest {
        val sink = RecordingSink()
        var now = 0L
        val relay = BotTurnNotificationRelay(sink, this, clock = { now })

        relay.attach(
            flowOf(
                snapshot(),
                snapshot(),
                null,
            ),
        )
        runCurrent()

        assertEquals(1, sink.posts.size)
        assertNull(relay.shownSnapshot)
    }

    @Test
    fun aTurnAtRestCostsNothing() = runTest {
        val sink = RecordingSink()
        var now = 0L
        val relay = BotTurnNotificationRelay(sink, this, clock = { now })

        relay.offer(snapshot())
        runCurrent()

        now = 60_000L
        repeat(50) { relay.offer(snapshot()) }
        runCurrent()

        // Fifty repeats over a minute must not write, buzz, or wake the phone.
        assertEquals(1, sink.posts.size)
        assertTrue(relay.shownSnapshot != null)
    }
}