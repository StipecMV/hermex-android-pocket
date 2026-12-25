package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.PendingApproval
import com.uzairansar.hermex.push.BotTurnNotificationKey
import com.uzairansar.hermex.push.BotTurnNotificationRelay
import com.uzairansar.hermex.push.BotTurnNotificationSink
import com.uzairansar.hermex.push.BotTurnNotificationSnapshot
import com.uzairansar.hermex.push.BotTurnStatus
import com.uzairansar.hermex.push.FakeRelay
import com.uzairansar.hermex.push.MemorySecrets
import com.uzairansar.hermex.push.PushDeviceIdentity
import com.uzairansar.hermex.push.PushDeviceRegistrar
import com.uzairansar.hermex.push.PushPairing
import com.uzairansar.hermex.push.PushPairingStore
import com.uzairansar.hermex.push.PushRelayEnvironment
import com.uzairansar.hermex.ui.push.HermesPushNotificationGate
import com.uzairansar.hermex.ui.push.HermesPushPairingSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The production construction site of the bot-turn relay (#123), asserted end to end on the
 * JVM: a real `HermesPushPairingSession.Registrar` over a real `PushPairingStore`, the real
 * `HermesPushNotificationGate`, and the real `BotTurnNotificationRelay` — only the sink is a
 * recorder, so "nothing was drawn" is a count rather than a look at the shade.
 *
 * The feed is a `ChatUiState` flow, exactly what `ChatRoute` hands [BotTurnNotifications].
 */
class BotTurnNotificationsTest {
    private val serverKey = "https://hermes.example.test"
    private val sessionId = "session-1"
    private val installKey = "0123456789abcdef".repeat(4)
    private val previewKey = "a2tra2tra2tra2tra2tra2tra2tra2tra2tra2tra2s="
    private val instance = "a".repeat(32)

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

    private fun pairing() = PushPairing(
        relayUrl = "https://relay.example.test",
        installKey = installKey,
        previewKey = previewKey,
    ).withRegisteredToken("token-1", instance)

    /** The sessions `AppContainer.pushSession` builds, over a memory document. */
    private fun session(store: PushPairingStore): HermesPushPairingSession =
        HermesPushPairingSession.forServer(
            serverKey = serverKey,
            store = store,
            registrar = {
                PushDeviceRegistrar(
                    store = store,
                    relay = FakeRelay(),
                    identity = PushDeviceIdentity(
                        applicationId = "sk.stipecmv.hermex.pocket",
                        environment = PushRelayEnvironment.Production,
                        appInstanceId = instance,
                    ),
                )
            },
        )

    private fun notifications(
        session: HermesPushPairingSession,
        sink: RecordingSink,
        scope: CoroutineScope,
        streamCardActive: () -> Boolean = { false },
    ) = BotTurnNotifications(
        serverId = serverKey,
        sessionId = sessionId,
        relay = BotTurnNotificationRelay(HermesPushNotificationGate.of(session, sink), scope),
        scope = scope,
        streamCardActive = streamCardActive,
    )

    @Test
    fun aRunningTurnIsNotDrawnWhilePushIsOff() = runTest {
        val store = PushPairingStore(MemorySecrets())
        val sink = RecordingSink()
        val notifications = notifications(session(store), sink, backgroundScope)
        val state = MutableStateFlow(ChatUiState())

        notifications.monitor(state)
        runCurrent()
        state.value = ChatUiState(
            isStreaming = true,
            activeStreamId = "turn-1",
            liveToolActivity = "read_file",
        )
        runCurrent()

        assertTrue("an unpaired server must not draw a turn", sink.posts.isEmpty())
    }

    @Test
    fun aPairedPhoneDrawsTheRunningTurn() = runTest {
        val store = PushPairingStore(MemorySecrets()).also { it.save(serverKey, pairing()) }
        val sink = RecordingSink()
        val notifications = notifications(session(store), sink, backgroundScope)
        val state = MutableStateFlow(ChatUiState())
        notifications.monitor(state)
        runCurrent()

        state.value = ChatUiState(
            sessionTitle = "Nightly build",
            isStreaming = true,
            activeStreamId = "turn-1",
            liveToolActivity = "read_file",
        )
        runCurrent()

        assertEquals("one card per turn", 1, sink.posts.size)
        val posted = sink.posts.single()
        assertEquals(serverKey, posted.key.serverId)
        assertEquals(sessionId, posted.key.sessionId)
        assertEquals("turn-1", posted.key.turnId)
        assertEquals("Nightly build", posted.botName)
        assertEquals(BotTurnStatus.READING_FILES, posted.status)
        assertEquals("Reading files", posted.activityLine)
        assertFalse(posted.isFinal)
    }

    @Test
    fun theCardIsRemovedWhenTheTurnEnds() = runTest {
        val store = PushPairingStore(MemorySecrets()).also { it.save(serverKey, pairing()) }
        val sink = RecordingSink()
        val notifications = notifications(session(store), sink, backgroundScope)
        val state = MutableStateFlow(ChatUiState(isStreaming = true, activeStreamId = "turn-1"))
        notifications.monitor(state)
        runCurrent()
        assertEquals(1, sink.posts.size)

        state.value = ChatUiState(isStreaming = false, activeStreamId = null)
        runCurrent()

        assertEquals(
            "the finished turn must leave no ongoing card behind",
            listOf(sink.posts.single().key),
            sink.cleared,
        )
    }

    @Test
    fun anApprovalAskOutranksTheRunningTool() = runTest {
        val store = PushPairingStore(MemorySecrets()).also { it.save(serverKey, pairing()) }
        val sink = RecordingSink()
        val notifications = notifications(session(store), sink, backgroundScope)
        val state = MutableStateFlow(ChatUiState())
        notifications.monitor(state)
        runCurrent()

        state.value = ChatUiState(
            isStreaming = true,
            activeStreamId = "turn-1",
            liveToolActivity = "read_file",
            pendingApprovalCount = 1,
            pendingApproval = PendingApproval(command = "ls -la"),
        )
        runCurrent()

        assertEquals(BotTurnStatus.WAITING_FOR_APPROVAL, sink.posts.last().status)
    }

    @Test
    fun aChatWithNoTurnNeverDraws() = runTest {
        val store = PushPairingStore(MemorySecrets()).also { it.save(serverKey, pairing()) }
        val sink = RecordingSink()
        val notifications = notifications(session(store), sink, backgroundScope)

        notifications.monitor(MutableStateFlow(ChatUiState(sessionTitle = "Cached transcript")))
        runCurrent()

        assertTrue("opening a transcript is not a turn", sink.posts.isEmpty() && sink.cleared.isEmpty())
    }

    @Test
    fun theStreamCardOwnsTheOnlyOngoingNotificationForAChatTurn() = runTest {
        val store = PushPairingStore(MemorySecrets()).also { it.save(serverKey, pairing()) }
        val sink = RecordingSink()
        val notifications = notifications(
            session = session(store),
            sink = sink,
            scope = backgroundScope,
            streamCardActive = { true },
        )
        val state = MutableStateFlow(ChatUiState())
        notifications.monitor(state)
        runCurrent()

        state.value = ChatUiState(
            sessionTitle = "Nightly build",
            isStreaming = true,
            activeStreamId = "turn-1",
            liveToolActivity = "read_file",
        )
        runCurrent()

        assertTrue(
            "the stream card is already up: the bot-turn relay must not post a second card",
            sink.posts.isEmpty(),
        )
    }

    @Test
    fun aCardShownBeforeTheStreamCardTakesOverIsCleared() = runTest {
        val store = PushPairingStore(MemorySecrets()).also { it.save(serverKey, pairing()) }
        val sink = RecordingSink()
        var streamCardActive = false
        val notifications = notifications(
            session = session(store),
            sink = sink,
            scope = backgroundScope,
            streamCardActive = { streamCardActive },
        )
        val state = MutableStateFlow(ChatUiState(isStreaming = true, activeStreamId = "turn-1"))
        notifications.monitor(state)
        runCurrent()
        assertEquals(1, sink.posts.size)
        val shownKey = sink.posts.single().key

        streamCardActive = true
        state.value = ChatUiState(isStreaming = true, activeStreamId = "turn-1", liveToolActivity = "read_file")
        runCurrent()

        assertEquals("the stream card took over: the old bot card must go", listOf(shownKey), sink.cleared)
        assertEquals("nothing new may be posted while the stream card owns the turn", 1, sink.posts.size)
    }

    @Test
    fun releaseRemovesTheCardWhenTheChatGoesAway() = runTest {
        val store = PushPairingStore(MemorySecrets()).also { it.save(serverKey, pairing()) }
        val sink = RecordingSink()
        val notifications = notifications(session(store), sink, backgroundScope)
        val state = MutableStateFlow(ChatUiState(isStreaming = true, activeStreamId = "turn-1"))
        notifications.monitor(state)
        runCurrent()
        val shownKey = sink.posts.single().key

        notifications.release()
        runCurrent()

        assertEquals(listOf(shownKey), sink.cleared)
    }
}
