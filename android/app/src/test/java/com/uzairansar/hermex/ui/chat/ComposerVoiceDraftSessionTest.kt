package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * iOS #1812 (`ComposerVoiceDraftUpdateSession`): the first words of a dictation always land,
 * even when the draft changed or an empty draft reported a stale caret; later writes still end
 * the dictation when the user edits.
 */
class ComposerVoiceDraftSessionTest {
    @Test
    fun `the first words join the unchanged draft as before`() {
        val session = ComposerVoiceDraftUpdateSession()
        session.begin("Existing draft ")

        assertEquals("Existing draft spoken words", session.update("spoken words", "Existing draft "))
        assertEquals("Existing draft next result", session.update("next result", "Existing draft spoken words"))
    }

    @Test
    fun `the first words land at the current draft after the draft changed`() {
        val session = ComposerVoiceDraftUpdateSession()
        session.begin("Keep")

        assertEquals("Keep more late", session.update("late", "Keep more"))
    }

    @Test
    fun `the first words still land in an empty draft`() {
        val session = ComposerVoiceDraftUpdateSession()
        session.begin("")

        assertEquals("Bună", session.update("Bună", ""))
    }

    @Test
    fun `the first words land when the user cleared the draft while waiting`() {
        val session = ComposerVoiceDraftUpdateSession()
        session.begin("Draft I typed before recording")

        assertEquals("late words", session.update("late words", ""))
    }

    @Test
    fun `an edit after the first words ends the dictation`() {
        val session = ComposerVoiceDraftUpdateSession()
        session.begin("Keep")

        assertEquals("Keep late", session.update("late", "Keep"))
        assertNull(session.update("later", "Replaced"))
        assertNull(session.update("later", "Keep late"))
    }

    @Test
    fun `an empty transcript writes nothing`() {
        val session = ComposerVoiceDraftUpdateSession()
        session.begin("Keep")

        assertNull(session.update("   ", "Keep"))
    }
}
