package com.uzairansar.hermex.data.transport

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HermesSocketChangeFeedTest {
    @Test
    fun followsMatchingEventsOncePerBurstAndRefreshesOnConnect() = runTest {
        val fake = FakeChatHostTransport()
        val feed = HermesSocketChangeFeed(openTransport = { fake }, quietMillis = 1_000)
        val received = mutableListOf<String>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            feed.changes(setOf("cron.changed", "skills.changed")).collect { received += it }
        }
        runCurrent()
        assertEquals(1, fake.opened)

        fake.ready()
        runCurrent()
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(listOf("cron.changed", "skills.changed"), received)

        // A burst inside the quiet window becomes one event, and unrelated events are ignored.
        fake.event("cron.changed")
        fake.event("message.delta")
        advanceTimeBy(500)
        fake.event("cron.changed")
        advanceTimeBy(999)
        runCurrent()
        assertEquals(2, received.size)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(listOf("cron.changed", "skills.changed", "cron.changed"), received)

        job.cancel()
        assertEquals(1, fake.closed)
    }

    @Test
    fun aDropCompletesTheFlow() = runTest {
        val fake = FakeChatHostTransport()
        val feed = HermesSocketChangeFeed(openTransport = { fake }, quietMillis = 100)
        val received = mutableListOf<String>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            feed.changes(setOf("projects.changed")).collect { received += it }
        }
        runCurrent()
        fake.ready()
        runCurrent()
        advanceTimeBy(101)
        runCurrent()
        assertEquals(listOf("projects.changed"), received)

        fake.drop()
        advanceTimeBy(101)
        runCurrent()
        job.join()
        assertEquals(1, fake.closed)
    }
}
