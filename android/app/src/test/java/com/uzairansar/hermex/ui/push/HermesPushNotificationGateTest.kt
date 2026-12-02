package com.uzairansar.hermex.ui.push

import com.uzairansar.hermex.push.BotTurnNotificationKey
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
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Action
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "No notification when push is off" (#112 acceptance): the gate in front of a turn's ongoing
 * notification, asserted with a recording sink so "nothing was drawn" is a count, not a hash
 * of the shade. The last test drives a real teardown through the section to prove the gate
 * follows the pairing document rather than a flag someone has to remember to flip.
 */
class HermesPushNotificationGateTest {
    private val serverKey = "https://hermes.example.test"
    private val key = BotTurnNotificationKey(serverId = serverKey, sessionId = "s1", turnId = "t1")

    private fun snapshot() = BotTurnNotificationSnapshot.of(
        key = key,
        botName = "Hermes",
        status = BotTurnStatus.RESPONDING,
        responseExcerpt = "Writing",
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
    fun nothingIsPostedWhilePushIsOff() {
        val sink = RecordingSink()
        val gate = HermesPushNotificationGate(sink) { false }

        gate.post(snapshot())

        assertTrue("the sink must not be called at all", sink.posts.isEmpty() && sink.cleared.isEmpty())
    }

    @Test
    fun aPairedPhoneDrawsTheTurn() {
        val sink = RecordingSink()
        val gate = HermesPushNotificationGate(sink) { true }

        gate.post(snapshot())

        assertEquals(listOf(snapshot()), sink.posts)
    }

    @Test
    fun clearingAPostedNotificationStillWorksAfterPushIsTurnedOff() {
        val sink = RecordingSink()
        var enabled = true
        val gate = HermesPushNotificationGate(sink) { enabled }
        gate.post(snapshot())

        enabled = false
        gate.clear(key)

        assertEquals("a banner already on screen must still be removable", listOf(key), sink.cleared)
    }

    @Test
    fun theGateFollowsThePairingDocumentThroughATurnOff() = runTest {
        val store = PushPairingStore(MemorySecrets())
        val relay = FakeRelay()
        val pairing = PushPairing(
            relayUrl = "https://relay.example.test",
            installKey = "0123456789abcdef".repeat(4),
            previewKey = "a2tra2tra2tra2tra2tra2tra2tra2tra2tra2tra2s=",
        )
        store.save(serverKey, pairing.withRegisteredToken("token-1", "a".repeat(32)))
        val session = HermesPushPairingSession.Registrar(
            serverKey = serverKey,
            stored = { store.pairing(serverKey) },
            registrar = PushDeviceRegistrar(
                store = store,
                relay = relay,
                identity = PushDeviceIdentity(
                    applicationId = "sk.stipecmv.hermex.pocket",
                    environment = PushRelayEnvironment.Production,
                    appInstanceId = "a".repeat(32),
                ),
            ),
        )
        val sink = RecordingSink()
        val gate = HermesPushNotificationGate.of(session, sink)
        val section = HermesPushNotificationsController(
            session = session,
            isSignedIn = { true },
            notificationsPermissionGranted = { true },
            scope = this,
        )

        gate.post(snapshot())
        assertEquals("paired: the turn is drawn", 1, sink.posts.size)

        section.onAction(Action.TurnOff)
        section.onAction(Action.ConfirmTurnOff)
        advanceUntilIdle()

        gate.post(snapshot())
        assertEquals("turned off: the same delta draws nothing", 1, sink.posts.size)
    }
}
