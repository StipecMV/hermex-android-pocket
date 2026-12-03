package com.uzairansar.hermex.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Tap routing (iOS `PushNotificationRouter`, commit `23e00ad5`): a banner must open the exact
 * session on the server that sent it, whichever way the app was launched.
 *
 * Cold start: the process has no in-memory state, so the destination may only depend on the
 * payload and the stored pairings. Warm start: the app may be showing another server, and the
 * payload's server wins. The notification always carries the same
 * `hermes-agent://chat?serverId=…&sessionId=…` URI, which `MainActivity` reads from `onCreate`
 * (cold) and `onNewIntent` (warm).
 */
class RelayPushTapTest {
    private val installKeyOne = "abcdef0123456789".repeat(4)
    private val installKeyTwo = "9876543210fedcba".repeat(4)
    private val pairingOne = PushPairing(
        relayUrl = "https://relay.example.test",
        installKey = installKeyOne,
        previewKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    )
    private val pairingTwo = PushPairing(
        relayUrl = "https://relay.example.test",
        installKey = installKeyTwo,
        previewKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    )
    private val pairings = mapOf("server-1" to pairingOne, "server-2" to pairingTwo)

    private fun payload(
        installKey: String = installKeyOne,
        sessionId: String? = "session-9",
        source: String? = "bot",
        isSubagent: Boolean = false,
    ) = RelayPushPayload(
        installHash = PushInstallHash.of(installKey),
        sessionId = sessionId,
        source = source,
        kind = "reply",
        sealed = null,
        isSubagent = isSubagent,
    )

    @Test
    fun aColdStartTapResolvesFromThePayloadAndThePairingsOnly() {
        // No active server: this is the state of a freshly started process.
        val destination = RelayPushTap.destination(payload(), pairings, activeServerKey = null)

        assertEquals(RelayPushDestination("server-1", "session-9"), destination)
        assertEquals("chat/session-9", destination?.chatRoute)
        assertEquals(
            "hermes-agent://chat?serverId=server-1&sessionId=session-9",
            destination?.uri,
        )
    }

    @Test
    fun aWarmTapWhileAnotherServerIsOpenStillOpensTheSessionsServer() {
        val destination = RelayPushTap.destination(payload(), pairings, activeServerKey = "server-2")

        assertEquals("server-1", destination?.serverKey)
        assertEquals("chat/session-9", destination?.chatRoute)
    }

    @Test
    fun aWarmTapOnTheOpenServerStaysThere() {
        val destination = RelayPushTap.destination(payload(), pairings, activeServerKey = "server-1")

        assertEquals("server-1", destination?.serverKey)
    }

    @Test
    fun oneHostBehindTwoServersStaysOnTheOpenOne() {
        // LAN and tunnel entries for the same host share the install key.
        val shared = mapOf("lan" to pairingOne, "tunnel" to pairingOne)

        assertEquals(
            "tunnel",
            RelayPushTap.destination(payload(), shared, activeServerKey = "tunnel")?.serverKey,
        )
        assertEquals("lan", RelayPushTap.destination(payload(), shared, activeServerKey = null)?.serverKey)
    }

    @Test
    fun aTapUriRoundTripsThroughTheParserTheIntentUses() {
        val destination = RelayPushDestination("server 1", "session 9/ü")
        val parsed = RelayPushTap.parse(destination.uri)

        assertEquals(destination, parsed)
        assertEquals("chat/session%209%2F%C3%BC", destination.chatRoute)
        assertEquals(destination.chatRoute, parsed?.chatRoute)
    }

    @Test
    fun everySourceOpensTheSessionItNames() {
        // iOS `PushNotificationRouter.link`: a webui push opens its webui session
        // (`webuiDestination`), and bot/other/older-payload pushes open their Hermes session
        // (`hermesDestination`). Android has one chat route and the server's kind decides its
        // transport, so all three resolve to the same destination shape.
        assertEquals("server-1", RelayPushTap.destination(payload(source = "webui"), pairings)?.serverKey)
        assertEquals("server-1", RelayPushTap.destination(payload(source = "other"), pairings)?.serverKey)
        assertEquals("server-1", RelayPushTap.destination(payload(source = "bot"), pairings)?.serverKey)
        // A missing source is an older plugin: the session id is still trustworthy.
        assertEquals("server-1", RelayPushTap.destination(payload(source = null), pairings)?.serverKey)
    }

    @Test
    fun aSubagentPushAsksForTheParentConversation() {
        val destination = RelayPushTap.destination(
            payload(isSubagent = true),
            pairings,
            activeServerKey = null,
        )

        assertEquals(true, destination?.opensParent)
        assertEquals(
            "hermes-agent://chat?serverId=server-1&sessionId=session-9&subagent=1",
            destination?.uri,
        )
        assertEquals(destination, destination?.let { RelayPushTap.parse(it.uri) })
    }

    @Test
    fun aWebuiSubagentPushNeverAsksForAParent() {
        // iOS reads `is_subagent` only in `hermesDestination`, whose guard excludes webui.
        val destination = RelayPushTap.destination(payload(source = "webui", isSubagent = true), pairings)

        assertEquals(false, destination?.opensParent)
        assertEquals(
            "hermes-agent://chat?serverId=server-1&sessionId=session-9",
            destination?.uri,
        )
    }

    @Test
    fun thePreviewProfileTravelsWithTheTap() {
        val destination = RelayPushTap.destination(payload(), pairings, profile = "work")
        val defaultProfile = RelayPushTap.destination(payload(), pairings, profile = "")

        assertEquals("hermes-agent://chat?serverId=server-1&sessionId=session-9&profile=work", destination?.uri)
        assertEquals(destination, destination?.let { RelayPushTap.parse(it.uri) })
        // An empty value is the host's default Profile, which is not "no Profile".
        assertEquals("", RelayPushTap.parse(defaultProfile!!.uri)?.profile)
    }

    @Test
    fun aPayloadWithoutASessionOrAPairingOpensTheAppOnly() {
        assertNull(RelayPushTap.destination(payload(sessionId = null), pairings))
        assertNull(RelayPushTap.destination(payload(), emptyMap()))
    }

    @Test
    fun onlyThisAppsChatLinksAreRecognised() {
        assertNull(RelayPushTap.parse("https://chat?serverId=s&sessionId=x"))
        assertNull(RelayPushTap.parse("hermes-agent://sessions"))
        assertNull(RelayPushTap.parse("hermes-agent://chat?sessionId=x"))
        assertNull(RelayPushTap.parse("not a uri"))
    }
}
