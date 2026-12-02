package com.uzairansar.hermex.ui.sessions

import com.uzairansar.hermex.core.model.ChatMessage
import com.uzairansar.hermex.core.model.SessionDetail
import com.uzairansar.hermex.core.model.SessionSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The edges of the CLI/messaging continue flow (iOS `89e76b71`, #42).
 *
 * `SessionExternalImportTest` covers the markers a current server sends. These pin what the
 * app does with the messier ones — padded, upper-cased and unknown markers, a label that says
 * "webui" for an external session, and a sparse import response that must not erase the list
 * row the user tapped.
 */
class SessionImportMarkerTest {

    @Test
    fun aPaddedOrUpperCasedMarkerIsStillAnExternalSession() {
        val session = SessionSummary(
            sessionId = "tg-2",
            title = "Telegram thread",
            rawSource = "  TELEGRAM ",
            sessionSource = " Messaging ",
        )

        assertTrue(session.requiresExternalImport)
        assertEquals("Telegram", session.sourceDisplayLabel)
    }

    @Test
    fun aWebuiLabelOnAnExternalSessionFallsBackToTheMarker() {
        // The server occasionally labels every session "webui"; the chip must still name the
        // provider the row came from.
        val session = SessionSummary(
            sessionId = "cli-2",
            title = "CLI run",
            rawSource = "cli",
            sourceLabel = "WebUI",
        )

        assertTrue(session.requiresExternalImport)
        assertEquals("CLI", session.sourceDisplayLabel)
    }

    @Test
    fun anUnknownProviderMarkerGetsReadableCasing() {
        val session = SessionSummary(
            sessionId = "z-1",
            title = "Zulip thread",
            rawSource = "open_web_ui",
            isCliSession = true,
        )

        assertTrue(session.requiresExternalImport)
        assertEquals("Open Web Ui", session.sourceDisplayLabel)
    }

    @Test
    fun blankMarkersDoNotTurnAnOrdinarySessionIntoAnExternalOne() {
        val session = SessionSummary(
            sessionId = "plain",
            title = "App session",
            rawSource = "   ",
            sourceTag = "",
            sessionSource = "\t",
            sourceLabel = "Weekly notes",
        )

        assertFalse(session.requiresExternalImport)
        // A free-form label alone is not a source marker, so the chip stays empty.
        assertNull(session.sourceDisplayLabel)
    }

    @Test
    fun aLabelThatNamesAProviderIsEnoughEvidenceToImport() {
        // Older servers drop `raw_source` but keep the human label; the marker set reads it.
        val session = SessionSummary(sessionId = "tg-3", title = "Telegram thread", sourceLabel = " telegram ")

        assertTrue(session.requiresExternalImport)
        assertEquals("telegram", session.sourceDisplayLabel)
    }

    @Test
    fun aReadOnlyCliSessionKeepsItsChipAndItsReadOnlyState() {
        val session = SessionSummary(
            sessionId = "cli-2",
            title = "Imported CLI run",
            isCliSession = true,
            rawSource = "cli",
            sourceLabel = "CLI",
            readOnly = true,
        )

        assertTrue(session.requiresExternalImport)
        assertEquals("CLI", session.sourceDisplayLabel)
        assertTrue(session.isSessionReadOnly)
    }

    @Test
    fun aSparseImportResponseNeverErasesTheRowItCameFrom() {
        // The import endpoint may answer with nothing but the id. The row the user tapped
        // still has to keep its title, pin, project and source, or the list visibly changes
        // under the tap.
        val listed = SessionSummary(
            sessionId = "cli-3",
            title = "Listed title",
            workspace = "/workspace",
            model = "gpt-5",
            pinned = true,
            archived = false,
            projectId = "project-7",
            profile = "work",
            messageCount = 4,
            isCliSession = true,
            rawSource = "cli",
            sourceTag = "cli",
            readOnly = false,
        )

        val merged = listed.mergingImportedDetail(SessionDetail(sessionId = "cli-3"))

        assertEquals(listed, merged)
        assertTrue("the row is still an external session", merged.requiresExternalImport)
    }

    @Test
    fun anImportWithoutAnIdKeepsTheListedId() {
        val listed = SessionSummary(sessionId = "cli-4", title = "Listed", rawSource = "cli", isCliSession = true)

        val merged = listed.mergingImportedDetail(SessionDetail(title = "Imported"))

        assertEquals("cli-4", merged.sessionId)
        assertEquals("Imported", merged.title)
    }

    @Test
    fun aDetailWithoutAMessageCountCountsTheMessagesItCarries() {
        val detail = SessionDetail(
            sessionId = "cli-5",
            messages = listOf(
                ChatMessage(role = "user", content = "hello"),
                ChatMessage(role = "assistant", content = "hi"),
            ),
        )

        assertEquals(2, detail.toSummary().messageCount)
        assertEquals(0, SessionDetail(sessionId = "cli-6", messages = emptyList()).toSummary().messageCount)
    }

    @Test
    fun anImportedSessionNoLongerAsksForImport() {
        val listed = SessionSummary(sessionId = "cli-7", title = "CLI run", rawSource = "cli", isCliSession = true)

        val merged = listed.mergingImportedDetail(
            SessionDetail(sessionId = "cli-7", sessionSource = "webui", isCliSession = false),
        )

        assertFalse(merged.requiresExternalImport)
        assertNull(merged.sourceDisplayLabel)
    }
}
