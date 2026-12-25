package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.data.repository.HermesLiveStatus
import com.uzairansar.hermex.data.repository.HermesSessionActivity
import com.uzairansar.hermex.data.repository.HermesSessionActivityResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #648: a running turn keeps its ongoing card after its chat screen closes — the app-level watch
 * polls `session.active_list`, keeps the card updated and posts the response-complete notification
 * when the session goes quiet.
 */
class TurnNotificationWatchTest {
    private val sessionId = "local-abc"
    private val storedKey = "agent:personal:local:dm:local-abc"
    private val serverId = "server-1"

    private class FakeActivity : HermesSessionActivity {
        val results = ArrayDeque<HermesSessionActivityResult>()
        var reads = 0
        override suspend fun read(): HermesSessionActivityResult {
            reads += 1
            return results.removeFirstOrNull() ?: HermesSessionActivityResult.Failed
        }
    }

    private class Harness {
        val activity = FakeActivity()
        val cards = mutableListOf<TurnWatchCard>()
        val cleared = mutableListOf<Pair<String, String>>()
        val completions = mutableListOf<Pair<String, String>>()
        var completionAllowed = true
        var now = 1_700_000_000_000L
        val watch = TurnNotificationWatch(
            showCard = { cards += it },
            clearCard = { serverId, sessionId -> cleared += serverId to sessionId },
            showComplete = { serverId, sessionId -> completions += serverId to sessionId },
            activityFor = { activity },
            completionAllowed = { completionAllowed },
            label = { template, argument -> if (argument == null) template else template.replace("%@", argument.orEmpty()) },
            nowMillis = { now },
            scope = null,
        )

        fun handOver(sessionId: String = "local-abc", storedKey: String = "agent:personal:local:dm:local-abc") {
            watch.watch(
                serverId = "server-1",
                serverUrl = "https://host.example/",
                sessionId = sessionId,
                keys = listOf(storedKey, sessionId),
                title = "Nightly build",
                startedAtMillis = now,
            )
        }
    }

    private fun live(status: HermesLiveStatus, key: String = storedKey) =
        HermesSessionActivityResult.Ready(mapOf(key to status), emptyList())

    private fun idle() = HermesSessionActivityResult.Ready(emptyMap(), emptyList())

    @Test
    fun theWatchKeepsTheCardWorkingAndPostsCompletionWhenTheSessionGoesQuiet() = runTest {
        val harness = Harness()
        harness.handOver()

        harness.activity.results += live(HermesLiveStatus.Working)
        harness.watch.tick()

        assertEquals(1, harness.cards.size)
        assertEquals("Nightly build", harness.cards.last().title)
        assertEquals("Working for 0s", harness.cards.last().content)
        assertEquals(serverId to sessionId, harness.cards.last().serverId to harness.cards.last().sessionId)

        harness.now += 12_000L
        harness.activity.results += live(HermesLiveStatus.Working)
        harness.watch.tick()
        assertEquals("Working for 12s", harness.cards.last().content)

        harness.activity.results += idle()
        harness.watch.tick()

        assertEquals(listOf(serverId to sessionId), harness.completions)
        assertEquals(listOf(serverId to sessionId), harness.cleared)
        assertFalse(harness.watch.isWatching(serverId, sessionId))
    }

    @Test
    fun aWaitingSessionSaysWaitingForYou() = runTest {
        val harness = Harness()
        harness.handOver()

        harness.activity.results += live(HermesLiveStatus.Waiting)
        harness.watch.tick()

        assertEquals("Waiting for you", harness.cards.last().content)
        assertTrue(harness.completions.isEmpty())
    }

    @Test
    fun aFreshWatchFinishesOnlyAfterTwoMissesWhenItNeverSawTheSessionActive() = runTest {
        val harness = Harness()
        harness.handOver()

        harness.activity.results += idle()
        harness.watch.tick()
        assertTrue("the host's first lagging read is not the end of the turn", harness.completions.isEmpty())
        assertTrue(harness.cleared.isEmpty())
        assertTrue(harness.watch.isWatching(serverId, sessionId))

        harness.activity.results += idle()
        harness.watch.tick()
        assertEquals(listOf(serverId to sessionId), harness.completions)
        assertFalse(harness.watch.isWatching(serverId, sessionId))
    }

    @Test
    fun aFailedReadKeepsTheCard() = runTest {
        val harness = Harness()
        harness.handOver()
        harness.activity.results += live(HermesLiveStatus.Working)
        harness.watch.tick()

        harness.activity.results += HermesSessionActivityResult.Failed
        harness.watch.tick()
        harness.activity.results += HermesSessionActivityResult.Unsupported
        harness.watch.tick()

        assertTrue(harness.completions.isEmpty())
        assertTrue(harness.cleared.isEmpty())
        assertTrue(harness.watch.isWatching(serverId, sessionId))
    }

    @Test
    fun theCompletionFollowsTheNotificationGate() = runTest {
        val harness = Harness()
        harness.completionAllowed = false
        harness.handOver()
        harness.activity.results += live(HermesLiveStatus.Working)
        harness.watch.tick()
        harness.activity.results += idle()
        harness.watch.tick()

        assertTrue("the gate (app active / preference off) suppresses the completion", harness.completions.isEmpty())
        assertEquals(listOf(serverId to sessionId), harness.cleared)
        assertFalse(harness.watch.isWatching(serverId, sessionId))
    }

    @Test
    fun aWatchThatNeverSeesTheSessionQuietGivesUpAfterTheTimeout() = runTest {
        val harness = Harness()
        harness.handOver()
        harness.activity.results += live(HermesLiveStatus.Working)
        harness.watch.tick()

        harness.now += TurnNotificationWatchPolicy.TIMEOUT_MILLIS + 1
        harness.activity.results += live(HermesLiveStatus.Working)
        harness.watch.tick()

        assertTrue(harness.completions.isEmpty())
        assertEquals(listOf(serverId to sessionId), harness.cleared)
        assertFalse(harness.watch.isWatching(serverId, sessionId))
    }

    @Test
    fun theStoredKeySuffixMatchesTheChat() {
        assertTrue(TurnNotificationWatchPolicy.matches("agent:work:local:dm:local-abc", emptySet(), "local-abc"))
        assertTrue(TurnNotificationWatchPolicy.matches(storedKey, setOf(storedKey), "local-abc"))
        assertFalse(TurnNotificationWatchPolicy.matches("agent:work:local:dm:local-xyz", emptySet(), "local-abc"))
        assertEquals(
            HermesLiveStatus.Waiting,
            TurnNotificationWatchPolicy.liveStatus(
                mapOf("agent:personal:local:dm:local-abc" to HermesLiveStatus.Waiting),
                setOf(storedKey),
                "local-abc",
            ),
        )
    }

    @Test
    fun stopTakesTheTurnBackAndStopAllClearsKeptCards() = runTest {
        val harness = Harness()
        harness.handOver()
        harness.activity.results += live(HermesLiveStatus.Working)
        harness.watch.tick()

        harness.watch.stop(serverId, sessionId)
        assertFalse(harness.watch.isWatching(serverId, sessionId))
        harness.activity.results += idle()
        harness.watch.tick()
        assertTrue("a stopped watch posts nothing", harness.completions.isEmpty())

        harness.handOver()
        harness.watch.stopAll(clearCards = true)
        assertEquals(listOf(serverId to sessionId), harness.cleared)
        assertFalse(harness.watch.isWatching(serverId, sessionId))
    }
}
