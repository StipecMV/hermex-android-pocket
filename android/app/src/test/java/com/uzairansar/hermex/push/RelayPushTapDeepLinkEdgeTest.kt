package com.uzairansar.hermex.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tap edges for #49: the deep link is built from the payload alone, so it must resolve for a
 * session this install has never loaded (the cold path has no session list), and it must
 * survive a session id full of characters the URI grammar reserves.
 */
class RelayPushTapDeepLinkEdgeTest {
    private val installKeyOne = "0123456789abcdef".repeat(4)
    private val installKeyTwo = "fedcba9876543210".repeat(4)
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
    ) = RelayPushPayload(
        installHash = PushInstallHash.of(installKey),
        sessionId = sessionId,
        source = source,
        kind = "reply",
        sealed = null,
    )

    /**
     * A push can name a session that no longer exists on the host. Routing must still produce
     * the chat route — dropping the tap would hide the "no such session" the chat screen can
     * say for itself.
     */
    @Test
    fun aTapForASessionTheAppHasNeverLoadedStillResolves() {
        val destination = RelayPushTap.destination(payload(sessionId = "session-never-loaded"), pairings)

        assertEquals(RelayPushDestination("server-1", "session-never-loaded"), destination)
        assertEquals("chat/session-never-loaded", destination?.chatRoute)
        // Cold start and warm tap are handed the very same URI.
        assertEquals(
            "hermes-agent://chat?serverId=server-1&sessionId=session-never-loaded",
            destination?.uri,
        )
        assertEquals(destination, RelayPushTap.parse(destination!!.uri))
    }

    @Test
    fun aSessionIdFullOfReservedCharactersRoundTripsThroughTheDeepLink() {
        val sessionId = "sess &?#%+=/ü🎉'\n"
        val destination = RelayPushDestination("server-1", sessionId)
        val parsed = RelayPushTap.parse(destination.uri)

        assertEquals(sessionId, parsed?.sessionId)
        assertEquals(destination.uri, parsed?.uri)
        // Nothing in the id may break out of its parameter and become a second one.
        assertEquals(2, destination.uri.split("&").size)
        assertFalse(destination.uri.dropWhile { it != '?' }.contains("#"))
        // The chat route is a single path segment: a slash in the id stays escaped.
        assertFalse(destination.chatRoute.substringAfter("chat/").contains("/"))
        assertEquals(destination.chatRoute, parsed?.chatRoute)
    }

    @Test
    fun aPlusAndAPercentSurviveTheRoundTripThatUrlDecoderWouldMangle() {
        val destination = RelayPushDestination("server 1", "a+b%20c")

        assertEquals("a+b%20c", RelayPushTap.parse(destination.uri)?.sessionId)
        assertEquals("a%2Bb%2520c", RelayPushTap.encodeComponent("a+b%20c"))
    }

    @Test
    fun onlyThePathAndQueryThisAppBuildsAreParsed() {
        // Scheme and host are matched case-insensitively, like the intent filter.
        assertEquals(
            RelayPushDestination("server-1", "session-9"),
            RelayPushTap.parse("HERMES-AGENT://CHAT?serverId=server-1&sessionId=session-9"),
        )
        // A fragment does not replace the session id.
        assertEquals(
            "session-9",
            RelayPushTap.parse("hermes-agent://chat?serverId=server-1&sessionId=session-9#section")?.sessionId,
        )
        // A router path is not a deep link.
        assertNull(RelayPushTap.parse("chat/session-9"))
        assertNull(RelayPushTap.parse("hermes-agent://chat"))
        assertNull(RelayPushTap.parse("hermes-agent://chat?serverId=server-1"))
        assertNull(RelayPushTap.parse("hermes-agent://chat?serverId=&sessionId=session-9"))
        assertNull(RelayPushTap.parse("hermes-agent://chat?serverId=server-1&sessionId=%20"))
        assertNull(RelayPushTap.parse(""))
    }

    @Test
    fun theLastDuplicateParameterWins() {
        assertEquals(
            RelayPushDestination("server-2", "session-b"),
            RelayPushTap.parse("hermes-agent://chat?serverId=server-1&sessionId=session-a&serverId=server-2&sessionId=session-b"),
        )
    }

    @Test
    fun aBlankOrForeignSourceNeverOpensAChat() {
        val blankSession = RelayPushPayload.fromData(
            mapOf("install_hash" to PushInstallHash.of(installKeyOne), "session_id" to "   ", "source" to "bot"),
        )
        assertNull(blankSession.sessionId)
        assertFalse(blankSession.routesToBotSession)
        assertNull(RelayPushTap.destination(blankSession, pairings))

        // The relay may case the source; the wire value is lowercase.
        val upperSource = RelayPushPayload.fromData(
            mapOf("install_hash" to PushInstallHash.of(installKeyOne), "session_id" to "s", "source" to " BOT "),
        )
        assertEquals("bot", upperSource.source)
        assertEquals("server-1", RelayPushTap.destination(upperSource, pairings)?.serverKey)
    }

    @Test
    fun anActiveServerThatDidNotSendThisPushNeverWins() {
        val destination = RelayPushTap.destination(payload(), pairings, activeServerKey = "server-2")

        assertEquals("server-1", destination?.serverKey)
        // ...while an active server that is the sender keeps its position.
        assertEquals(
            "server-2",
            RelayPushTap.destination(payload(installKey = installKeyTwo), pairings, activeServerKey = "server-2")?.serverKey,
        )
    }

    @Test
    fun aPayloadWithNoInstallHashOrNoPairingRoutesNowhere() {
        assertNull(RelayPushTap.matchingServerKey(payload().copy(installHash = null), pairings))
        assertNull(RelayPushTap.destination(payload().copy(installHash = null), pairings))
        assertNull(RelayPushTap.destination(payload(), emptyMap()))
        // An active server does not bypass the hash: it only breaks a tie between matches.
        assertNull(RelayPushTap.destination(payload(installKey = "unknown"), pairings, activeServerKey = "server-1"))
    }

    @Test
    fun theFirstServerByKeyIsChosenWhenTwoShareTheInstallButNeitherIsActive() {
        val shared = mapOf("tunnel" to pairingOne, "lan" to pairingOne)

        assertEquals("lan", RelayPushTap.destination(payload(), shared)?.serverKey)
        assertEquals("tunnel", RelayPushTap.destination(payload(), shared, activeServerKey = "tunnel")?.serverKey)
        assertTrue(RelayPushTap.destination(payload(), shared)!!.uri.contains("serverId=lan"))
    }
}
