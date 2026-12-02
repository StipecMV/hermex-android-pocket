package com.uzairansar.hermex.ui.sessions

import com.uzairansar.hermex.core.model.SessionDetail
import com.uzairansar.hermex.core.model.SessionSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionExternalImportTest {
    @Test
    fun messagingSessionsRequireImportAndShowTheServerLabel() {
        val session = SessionSummary(
            sessionId = "tg-1",
            title = "Telegram thread",
            rawSource = "telegram",
            sourceLabel = "Telegram",
        )

        assertTrue(session.requiresExternalImport)
        assertEquals("Telegram", session.sourceDisplayLabel)
    }

    @Test
    fun cliSessionsRequireImportEvenWithoutASourceMarker() {
        val session = SessionSummary(sessionId = "cli-1", title = "CLI run", isCliSession = true)

        assertTrue(session.requiresExternalImport)
        assertEquals("CLI", session.sourceDisplayLabel)
    }

    @Test
    fun webuiSourceWinsOverAStaleCliFlag() {
        val session = SessionSummary(
            sessionId = "imported",
            title = "Already imported",
            isCliSession = true,
            rawSource = "cli",
            sessionSource = "webui",
        )

        assertFalse(session.requiresExternalImport)
        assertEquals(null, session.sourceDisplayLabel)
    }

    @Test
    fun messagingSessionSourceRequiresImportAndTheChipUsesTheRawProvider() {
        val session = SessionSummary(
            sessionId = "m-1",
            title = "Matrix room",
            sessionSource = "messaging",
            rawSource = "matrix",
        )

        assertTrue(session.requiresExternalImport)
        assertEquals("Matrix", session.sourceDisplayLabel)
    }

    @Test
    fun olderServersWithoutALabelFallBackToStableCasing() {
        assertEquals(
            "WeCom Callback",
            SessionSummary(sessionId = "w", rawSource = "wecom_callback").sourceDisplayLabel,
        )
        assertEquals(
            "Zulip",
            SessionSummary(sessionId = "z", rawSource = "zulip", isCliSession = true).sourceDisplayLabel,
        )
        assertEquals(
            "Messaging",
            SessionSummary(sessionId = "m", sessionSource = "messaging").sourceDisplayLabel,
        )
    }

    @Test
    fun plainWebuiSessionsDoNotNeedImportOrABadge() {
        val session = SessionSummary(sessionId = "app", title = "App session", sourceTag = "app")

        assertFalse(session.requiresExternalImport)
        assertEquals(null, session.sourceDisplayLabel)
    }

    @Test
    fun importedDetailIsAuthoritativeWithoutDroppingListMetadata() {
        val listed = SessionSummary(
            sessionId = "cli-1",
            title = "Old title",
            pinned = true,
            projectId = "project-1",
            isCliSession = true,
            rawSource = "cli",
        )
        val detail = SessionDetail(
            sessionId = "cli-1",
            title = "Imported title",
            sessionSource = "webui",
            readOnly = true,
            messageCount = 9,
        )

        val merged = listed.mergingImportedDetail(detail)

        assertEquals("Imported title", merged.title)
        assertEquals("webui", merged.sessionSource)
        assertEquals(9, merged.messageCount)
        assertEquals(true, merged.pinned)
        assertEquals("project-1", merged.projectId)
        assertTrue(merged.isSessionReadOnly)
        assertFalse(merged.requiresExternalImport)
    }
}
