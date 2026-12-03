package com.uzairansar.hermex.push

import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The delivery path issue #110 adds: a relay `data` map becomes at most one notification, or
 * a typed drop, with no Firebase, no Android and no network in the way.
 *
 * The properties are the ones that decide whether a stranger's payload can reach the screen:
 * only a pairing that hashes to the payload's install is allowed to draw, a disabled or
 * removed pairing draws nothing, and no shape of malformed map can make the callback throw.
 */
class RelayPushIntakeTest {
    private val installKey = "0011223344556677".repeat(4)
    private val installHash = PushInstallHash.of(installKey)
    private val otherInstallKey = "f".repeat(64)
    private val previewKey = Base64.getEncoder().encodeToString(ByteArray(32) { index -> (index + 1).toByte() })
    private val pairing = PushPairing(
        relayUrl = "https://relay.example.test",
        installKey = installKey,
        previewKey = previewKey,
    )

    /** A sink that records what it was handed, and can be told to fail like a dead channel. */
    private class RecordingSink(private val fail: Boolean = false) : RelayPushNotificationSink {
        val posted = mutableListOf<Map<String, String>>()

        override fun post(data: Map<String, String>) {
            if (fail) throw IllegalStateException("No notification channel.")
            posted += data
        }
    }

    private fun data(
        hash: String? = installHash,
        sessionId: String? = "session-1",
        source: String? = "bot",
        sealed: String? = null,
        isSubagent: Boolean = false,
    ): Map<String, String> = buildMap {
        hash?.let { put("install_hash", it) }
        sessionId?.let { put("session_id", it) }
        source?.let { put("source", it) }
        sealed?.let { put("sealed", it) }
        if (isSubagent) put("is_subagent", "true")
        put("kind", "reply")
    }

    private fun intake(
        sink: RelayPushNotificationSink,
        pairings: Map<String, PushPairing> = mapOf("server-1" to pairing),
        activeServerKey: String? = "server-1",
        isEnabled: (String, PushPairing) -> Boolean = { _, _ -> true },
    ) = RelayPushIntake(
        lookup = RelayPushPairingLookup.of({ pairings }, { activeServerKey }, isEnabled),
        sink = sink,
        activeServerKey = { activeServerKey },
    )

    @Test
    fun aRelayPayloadBecomesOneNotificationOnTheMatchingServer() {
        val sink = RecordingSink()
        val payload = data()

        val decision = intake(sink).receive(payload)

        assertEquals(
            RelayPushIntakeDecision.Notified("server-1", RelayPushDestination("server-1", "session-1")),
            decision,
        )
        assertEquals(1, sink.posted.size)
        assertEquals("the sink receives the relay's map unchanged", payload, sink.posted.single())
        val destination = (decision as RelayPushIntakeDecision.Notified).destination
        assertNotNull("the tap must be a URI this app can read back", RelayPushTap.parse(destination.uri))
    }

    @Test
    fun aDisabledPairingProducesNoNotification() {
        val sink = RecordingSink()

        val decision = intake(sink, isEnabled = { _, _ -> false }).receive(data())

        assertEquals(
            RelayPushIntakeDecision.Dropped(RelayPushDropReason.PairingDisabled),
            decision,
        )
        assertTrue("a disabled pairing must not reach the sink", sink.posted.isEmpty())
    }

    @Test
    fun aRemovedPairingProducesNoNotification() {
        val sink = RecordingSink()

        val decision = intake(sink, pairings = emptyMap()).receive(data())

        assertEquals(RelayPushIntakeDecision.Dropped(RelayPushDropReason.UnknownInstall), decision)
        assertTrue(sink.posted.isEmpty())
    }

    @Test
    fun anUnknownInstallHashProducesNoNotification() {
        val sink = RecordingSink()

        val decision = intake(sink).receive(data(hash = PushInstallHash.of(otherInstallKey)))

        assertEquals(RelayPushIntakeDecision.Dropped(RelayPushDropReason.UnknownInstall), decision)
        assertTrue("another install's push must not draw here", sink.posted.isEmpty())
    }

    @Test
    fun aBlankOrMalformedDataMapNeverThrowsAndNeverNotifies() {
        val sink = RecordingSink()
        val subject = intake(sink)
        val malformed = listOf(
            emptyMap(),
            mapOf("install_hash" to ""),
            mapOf("install_hash" to "   ", "session_id" to "session-1", "source" to "bot"),
            mapOf("install_hash" to "not-hex", "session_id" to "session-1"),
            mapOf("install\u0000_hash" to installHash, "" to ""),
        )

        val decisions = malformed.map { subject.receive(it) }

        decisions.forEach { decision ->
            assertTrue("expected a drop, got $decision", decision is RelayPushIntakeDecision.Dropped)
        }
        assertTrue("nothing from a malformed map may be posted", sink.posted.isEmpty())
    }

    @Test
    fun aPayloadWithoutASessionIsDropped() {
        val sink = RecordingSink()
        val subject = intake(sink)

        assertEquals(
            RelayPushIntakeDecision.Dropped(RelayPushDropReason.UnusablePayload),
            subject.receive(data(sessionId = null)),
        )
        assertEquals(
            RelayPushIntakeDecision.Dropped(RelayPushDropReason.UnusablePayload),
            subject.receive(data(sessionId = "   ")),
        )
        assertTrue(sink.posted.isEmpty())
    }

    @Test
    fun everySourceDrawsABannerAndOpensTheSessionItNames() {
        // iOS `PushNotificationRouter.link` delivers a webui push to its webui session and a
        // bot/other push to its Hermes session; neither is dropped for its source.
        val cases = listOf("webui" to "session-w", "other" to "session-o", "bot" to "session-b", null to "session-n")
        cases.forEach { (source, sessionId) ->
            val sink = RecordingSink()

            val decision = intake(sink).receive(data(sessionId = sessionId, source = source))

            assertEquals(
                RelayPushIntakeDecision.Notified("server-1", RelayPushDestination("server-1", sessionId)),
                decision,
            )
            assertEquals("$source must draw one banner", 1, sink.posted.size)
        }
    }

    @Test
    fun aSubagentPushCarriesTheParentFlagIntoTheTap() {
        val sink = RecordingSink()

        val decision = intake(sink).receive(data(isSubagent = true))

        val destination = (decision as RelayPushIntakeDecision.Notified).destination
        assertTrue(destination.opensParent)
        assertEquals(true, RelayPushTap.parse(destination.uri)?.opensParent)
    }

    @Test
    fun aPayloadWithoutAnInstallHashIsDroppedBeforeTheLookup() {
        val sink = RecordingSink()
        val store = RelayPushPairingLookup { error("looked up a payload with no install hash") }

        val decision = RelayPushIntake(store, sink).receive(data(hash = null))

        assertEquals(RelayPushIntakeDecision.Dropped(RelayPushDropReason.NoInstallHash), decision)
        assertTrue(sink.posted.isEmpty())
    }

    @Test
    fun aLookupThatFailsIsTreatedAsAnUnknownInstall() {
        val sink = RecordingSink()
        val broken = RelayPushPairingLookup { throw IllegalStateException("secure storage unavailable") }

        val decision = RelayPushIntake(broken, sink).receive(data())

        assertEquals(RelayPushIntakeDecision.Dropped(RelayPushDropReason.UnknownInstall), decision)
        assertTrue(sink.posted.isEmpty())
    }

    @Test
    fun aSinkThatFailsIsReportedAndNotClaimed() {
        val sink = RecordingSink(fail = true)

        val decision = intake(sink).receive(data())

        assertEquals(RelayPushIntakeDecision.Dropped(RelayPushDropReason.SinkFailed), decision)
        assertTrue(sink.posted.isEmpty())
    }

    @Test
    fun theSinkIsCalledExactlyOncePerPayload() {
        val sink = RecordingSink()

        intake(sink).receive(data())
        intake(sink).receive(data(sessionId = "session-2"))

        assertEquals(2, sink.posted.size)
    }

    @Test
    fun oneInstallWithTwoServersPrefersTheActiveServer() {
        val sink = RecordingSink()
        val pairings = mapOf(
            "a-lan" to pairing,
            "z-tunnel" to pairing,
        )

        val decision = intake(sink, pairings = pairings, activeServerKey = "z-tunnel").receive(data())

        assertEquals("z-tunnel", (decision as RelayPushIntakeDecision.Notified).serverKey)
        assertEquals(1, sink.posted.size)
    }

    @Test
    fun theDecisionNeverPrintsTheSealedBlob() {
        val sink = RecordingSink()
        val sealed = Base64.getEncoder().encodeToString(ByteArray(48) { 7 })

        val notified = intake(sink).receive(data(sealed = sealed))
        val dropped = intake(RecordingSink(), isEnabled = { _, _ -> false }).receive(data(sealed = sealed))

        assertFalse(notified.toString().contains(sealed))
        assertFalse(dropped.toString().contains(sealed))
    }

    // --- the messaging seam and the token hook -------------------------------------------

    @Test
    fun theMessagingSeamHandsTheDataMapToTheIntake() {
        val sink = RecordingSink()
        val messaging = RelayMessagingIntake(
            intake = intake(sink),
            tokenRefresh = RelayPushTokenRefresh { emptyMap() },
        )

        val decision = messaging.onMessageReceived(data())

        assertTrue(decision is RelayPushIntakeDecision.Notified)
        assertEquals(1, sink.posted.size)
    }

    @Test
    fun aFreshTokenIsForwardedToTheRegistrar() = runBlocking {
        val secrets = MemorySecrets()
        val store = PushPairingStore(secrets)
        store.save("server-1", pairing)
        val relay = FakeRelay()
        val registrar = PushDeviceRegistrar(
            store = store,
            relay = relay,
            identity = PushDeviceIdentity(
                applicationId = "sk.stipecmv.hermex.pocket",
                environment = PushRelayEnvironment.Production,
                appInstanceId = "a".repeat(32),
            ),
        )
        val messaging = RelayMessagingIntake(
            intake = RelayPushIntake.of(store, RecordingSink()),
            tokenRefresh = registrar.asRelayPushTokenRefresh(),
        )

        val decision = messaging.onNewToken(" fcm-token-1 ")

        assertEquals(
            RelayPushTokenDecision.Forwarded(
                mapOf("server-1" to PushRegistrationOutcome.Registered("fcm-token-1")),
            ),
            decision,
        )
        assertEquals(1, relay.registrations.size)
        assertEquals("fcm-token-1", relay.registrations.single().token)
    }

    @Test
    fun aBlankTokenIsNeverForwarded() = runBlocking {
        val relay = FakeRelay()
        val secrets = MemorySecrets()
        val registrar = PushDeviceRegistrar(
            store = PushPairingStore(secrets),
            relay = relay,
            identity = PushDeviceIdentity(
                applicationId = "sk.stipecmv.hermex.pocket",
                environment = PushRelayEnvironment.Production,
                appInstanceId = "a".repeat(32),
            ),
        )
        val messaging = RelayMessagingIntake(
            intake = RelayPushIntake.of(PushPairingStore(secrets), RecordingSink()),
            tokenRefresh = registrar.asRelayPushTokenRefresh(),
        )

        assertEquals(RelayPushTokenDecision.IgnoredBlankToken, messaging.onNewToken("   "))
        assertTrue("a blank token must not be minted or sent", relay.calls.isEmpty())
    }

    @Test
    fun aTokenRefreshThatThrowsIsReported() = runBlocking {
        val messaging = RelayMessagingIntake(
            intake = RelayPushIntake.of(PushPairingStore(MemorySecrets()), RecordingSink()),
            tokenRefresh = RelayPushTokenRefresh { throw IllegalStateException("relay unreachable") },
        )

        assertEquals(RelayPushTokenDecision.Failed, messaging.onNewToken("fcm-token-2"))
    }

    @Test
    fun aRefusedRegistrationKeepsItsServerOutcome() = runBlocking {
        val secrets = MemorySecrets()
        val store = PushPairingStore(secrets)
        store.save("server-1", pairing)
        val relay = FakeRelay().apply { registerAnswer = PushRelayCall.Refused(503) }
        val registrar = PushDeviceRegistrar(
            store = store,
            relay = relay,
            identity = PushDeviceIdentity(
                applicationId = "sk.stipecmv.hermex.pocket",
                environment = PushRelayEnvironment.Production,
                appInstanceId = "a".repeat(32),
            ),
        )
        val messaging = RelayMessagingIntake(
            intake = RelayPushIntake.of(store, RecordingSink()),
            tokenRefresh = registrar.asRelayPushTokenRefresh(),
        )

        val decision = messaging.onNewToken("fcm-token-3") as RelayPushTokenDecision.Forwarded

        assertEquals(PushRegistrationOutcome.Refused(503), decision.outcomes["server-1"])
    }
}
