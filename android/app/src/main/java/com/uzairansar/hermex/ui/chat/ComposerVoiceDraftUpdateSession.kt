package com.uzairansar.hermex.ui.chat

/**
 * Where one dictation's words land in the composer draft (iOS
 * `ComposerVoiceDraftUpdateSession`, `ComposerVoiceInputController.swift:1180-1239`, #1812).
 *
 * The first write always lands: when the draft still matches what the session saw, the words
 * join it as before; when the draft changed while the user waited (host STT writes once, after
 * a wait; an empty draft can report a stale caret or publish generation), the first words fall
 * back to an insertion at the current draft instead of being dropped. Every later write still
 * ends the dictation when the draft changed, so dictation never overwrites an edit. Android's
 * composer inserts at the end of the draft rather than at a caret, so "insertion at the
 * current caret clamped to the draft" is [voiceDictationDraft] over the current draft.
 */
internal class ComposerVoiceDraftUpdateSession {
    private data class Ownership(
        val prefixText: String,
        val expectedText: String,
        val hasWritten: Boolean,
    )

    private var ownership: Ownership? = null

    /** Takes the draft and caret of the moment dictation started. */
    fun begin(draft: String) {
        ownership = Ownership(prefixText = draft, expectedText = draft, hasWritten = false)
    }

    /**
     * The draft after [transcript] lands, or null when this update must not be written: an empty
     * transcript changes nothing, and an edit after the first words ends the dictation.
     */
    fun update(transcript: String, currentDraft: String): String? {
        val owned = ownership ?: return null
        val spoken = transcript.trim()
        if (spoken.isEmpty()) return null
        if (!owned.hasWritten) {
            val base = if (currentDraft == owned.expectedText) owned.expectedText else currentDraft
            val separator = if (base.isBlank() || base.last().isWhitespace()) "" else " "
            val prefix = base + separator
            val next = prefix + spoken
            ownership = Ownership(prefixText = prefix, expectedText = next, hasWritten = true)
            return next
        }
        if (currentDraft != owned.expectedText) {
            ownership = null
            return null
        }
        val next = owned.prefixText + spoken
        ownership = Ownership(prefixText = owned.prefixText, expectedText = next, hasWritten = true)
        return next
    }
}
