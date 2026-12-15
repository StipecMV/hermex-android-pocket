package com.uzairansar.hermex.push

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Presence suppression (#378, iOS `PushPresence`, `PushNotificationRouter.swift:206-257`): a
 * relay push about the conversation on screen asks nothing of the user and its server has
 * presence suppression on, so it draws no banner; attention kinds, other conversations, other
 * servers and a server with the switch off all still show.
 */
class PushPresenceTest {
    private val installKey = "0011223344556677".repeat(4)
    private val installHash = PushInstallHash.of(installKey)
    private val previewKey = Base64.getEncoder().encodeToString(ByteArray(32) { index -> (index + 1).toByte() })

    private fun pairing(presenceSuppression: Boolean = true) = PushPairing(
        relayUrl = "https://relay.example.test",
        installKey = installKey,
        previewKey = previewKey,
        preferences = PushPreferences(presenceSuppression = presenceSuppression),
    )

    private fun data(sessionId: String = "session-1", kind: String = "reply"): Map<String, String> = buildMap {
        put("install_hash", installHash)
        put("session_id", sessionId)
        put("source", "bot")
        put("kind", kind)
    }

    private class RecordingSink : RelayPushNotificationSink {
        val posted = mutableListOf<Map<String, String>>()
        override fun post(data: Map<String, String>) {
            posted += data
        }
    }

    private fun intake(
        sink: RelayPushNotificationSink,
        value: PushPairing = pairing(),
        viewer: PushPresence.Viewer?,
    ) = RelayPushIntake(
        lookup = RelayPushPairingLookup.of({ mapOf("https://server.example/" to value) }, { "https://server.example/" }),
        sink = sink,
        activeServerKey = { "https://server.example/" },
        presenceViewer = { viewer },
    )

    @Test
    fun aViewerIsRecordedUntilItsOwnerLeaves() {
        val presence = PushPresence()
        val first = Any()
        val second = Any()
        val viewer = PushPresence.Viewer("https://server.example/", "session-1")

        presence.enter(viewer, first)
        assertEquals(viewer, presence.viewer)

        // An old screen disappearing after its replacement appeared does not clear the new one.
        presence.leave(second)
        assertEquals(viewer, presence.viewer)

        presence.leave(first)
        assertNull(presence.viewer)
    }

    @Test
    fun theAppLockHidesTheViewerSoItsChatsBannersStillShow() {
        val viewer = PushPresence.Viewer("https://server.example/", "session-1")
        val presence = PushPresence(locked = { true })
        presence.enter(viewer, Any())

        // iOS returns nil while locked, so the chat's own banners still show (AppLock #885).
        assertNull(presence.viewer)
    }

    @Test
    fun aReplyToTheConversationOnScreenIsSuppressed() {
        val viewer = PushPresence.Viewer("https://server.example/", "session-1")

        assertTrue(PushPresence.suppressesBanner(RelayPushPayload.fromData(data()), viewer, match()))

        val decision = intake(RecordingSink(), viewer = viewer).receive(data())
        assertEquals(
            RelayPushIntakeDecision.Dropped(RelayPushDropReason.PresenceSuppressed),
            decision,
        )
    }

    @Test
    fun attentionKindsShowEvenOverTheirOwnConversation() {
        val viewer = PushPresence.Viewer("https://server.example/", "session-1")

        for (kind in PushPresence.attentionKinds) {
            assertFalse(kind, PushPresence.suppressesBanner(RelayPushPayload.fromData(data(kind = kind)), viewer, match()))
            val sink = RecordingSink()
            val decision = intake(sink, viewer = viewer).receive(data(kind = kind))
            assertTrue(kind, decision is RelayPushIntakeDecision.Notified)
            assertEquals(kind, 1, sink.posted.size)
        }
    }

    @Test
    fun anotherSessionOrServerOrTheSwitchOffStillShows() {
        val viewer = PushPresence.Viewer("https://server.example/", "session-1")

        // Another conversation on the same server.
        assertEquals(
            RelayPushIntakeDecision.Notified("https://server.example/", RelayPushDestination("https://server.example/", "session-2")),
            intake(RecordingSink(), viewer = viewer).receive(data(sessionId = "session-2")),
        )
        // The same conversation, but the push names another server (another pairing key).
        val otherServerViewer = PushPresence.Viewer("https://other.example/", "session-1")
        assertEquals(
            RelayPushIntakeDecision.Notified("https://server.example/", RelayPushDestination("https://server.example/", "session-1")),
            intake(RecordingSink(), viewer = otherServerViewer).receive(data()),
        )
        // The server has presence suppression turned off.
        val off = intake(RecordingSink(), value = pairing(presenceSuppression = false), viewer = viewer).receive(data())
        assertTrue(off is RelayPushIntakeDecision.Notified)
    }

    @Test
    fun noViewerMeansNoSuppressionDecision() {
        assertFalse(PushPresence.suppressesBanner(RelayPushPayload.fromData(data()), null, match()))
        val sink = RecordingSink()
        val decision = intake(sink, viewer = null).receive(data())
        assertTrue(decision is RelayPushIntakeDecision.Notified)
        assertEquals(1, sink.posted.size)
    }

    private fun match(suppression: Boolean = true) =
        RelayPushPairingMatch.enabled("https://server.example/", pairing(suppression))
}
