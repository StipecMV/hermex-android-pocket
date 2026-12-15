package com.uzairansar.hermex.ui.chat

/**
 * The `@…` run the caret is sitting in, if there is one.
 *
 * Android port of iOS `ComposerFileTrigger` (`HermesMobile/Features/Chat/ComposerFileTrigger.swift`,
 * v2.2.0, issue #338). Typing `@` opens the workspace file panel the way `/` opens the command
 * panel. The trigger is found at the caret and reports the range it occupies, so accepting a row
 * replaces only that much and the rest of the draft survives.
 */
data class ComposerFileTrigger(
    /** UTF-16 offset of the `@` inside the draft. */
    val start: Int,
    /** UTF-16 end offset of the trigger inside the draft (caret position). */
    val end: Int,
    /** The trigger's text, `@` included. */
    val text: String,
) {
    /** The workspace path typed so far, without the `@`. */
    val query: String get() = text.drop(1)

    /**
     * What the draft and caret become when the user accepts [replacement].
     *
     * Only the trigger's own range changes. When the completion wants a trailing space and the
     * draft already has one waiting there, the space is dropped and the caret steps over the
     * existing one instead, so accepting a file mid-sentence leaves neither a double space nor a
     * caret stranded in front of one.
     */
    fun applying(replacement: String, draft: String): ComposerCompletion {
        val location = start.coerceIn(0, draft.length)
        val length = (end - start).coerceIn(0, draft.length - location)
        val upperBound = location + length

        var inserted = replacement
        var caretOffset = 0
        if (inserted.endsWith(" ") && upperBound < draft.length && isSpace(draft[upperBound])) {
            inserted = inserted.dropLast(1)
            caretOffset = 1
        }

        val caret = location + inserted.length + caretOffset
        return ComposerCompletion(
            draft = draft.replaceRange(location, upperBound, inserted),
            caret = caret,
        )
    }

    companion object {
        /**
         * The trigger `caret` sits in, or `null` when there is none.
         *
         * A trigger is an `@` that starts the draft or follows whitespace, running forward to the
         * caret and never across whitespace or a line break. Those two rules together are what
         * keep an email address out: the `@` in `foo@bar` follows a letter, and the scan stops at
         * the space in front of `foo` rather than looking further back. A selection with a length
         * is never a trigger: the user is selecting text, not naming a file.
         */
        fun detect(draft: String, caret: Int, selectionLength: Int = 0): ComposerFileTrigger? {
            if (selectionLength != 0) return null
            if (caret < 0 || caret > draft.length) return null

            var index = caret - 1
            while (index >= 0) {
                val unit = draft[index]
                if (isWhitespaceOrNewline(unit)) return null

                if (unit == '@' && (index == 0 || isWhitespaceOrNewline(draft[index - 1]))) {
                    return ComposerFileTrigger(
                        start = index,
                        end = caret,
                        text = draft.substring(index, caret),
                    )
                }
                index -= 1
            }
            return null
        }

        internal fun isWhitespaceOrNewline(unit: Char): Boolean = unit.isWhitespace()

        private fun isSpace(unit: Char): Boolean =
            unit == '\t' || Character.isSpaceChar(unit)
    }
}

/** The draft and caret after a completion or trigger edit. */
data class ComposerCompletion(
    val draft: String,
    val caret: Int,
)
