package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Port of iOS `ComposerFileTriggerTests` (`HermesMobileTests/ComposerFileTriggerTests.swift`,
 * v2.2.0): the `@…` run at the caret and what accepting a row does to the draft.
 */
class ComposerFileTriggerTest {
    @Test
    fun detectsTriggerAtStartOfDraft() {
        val trigger = ComposerFileTrigger.detect(draft = "@src", caret = 4)

        assertEquals("@src", trigger?.text)
        assertEquals("src", trigger?.query)
        assertEquals(0, trigger?.start)
        assertEquals(4, trigger?.end)
    }

    @Test
    fun detectsABareAtWithNothingTypedYet() {
        val trigger = ComposerFileTrigger.detect(draft = "@", caret = 1)

        assertEquals("@", trigger?.text)
        assertEquals("", trigger?.query)
    }

    @Test
    fun detectsTriggerMidSentence() {
        val trigger = ComposerFileTrigger.detect(draft = "please read @src/Chat", caret = 21)

        assertEquals("@src/Chat", trigger?.text)
        assertEquals("src/Chat", trigger?.query)
        assertEquals(12, trigger?.start)
        assertEquals(21, trigger?.end)
    }

    @Test
    fun anEmailAddressIsNotATrigger() {
        assertNull(ComposerFileTrigger.detect(draft = "mail me@example.com", caret = 19))
        assertNull(ComposerFileTrigger.detect(draft = "me@example.com", caret = 14))
    }

    @Test
    fun theTriggerEndsAtWhitespace() {
        assertNull(ComposerFileTrigger.detect(draft = "@src/main.swift now", caret = 19))
        assertNull(ComposerFileTrigger.detect(draft = "@src/main.swift ", caret = 16))
    }

    @Test
    fun theTriggerStopsAtTheCaretRatherThanTheEndOfTheWord() {
        val trigger = ComposerFileTrigger.detect(draft = "@src/main.swift", caret = 4)

        assertEquals("@src", trigger?.text)
        assertEquals(0, trigger?.start)
        assertEquals(4, trigger?.end)
    }

    @Test
    fun aSelectionIsNeverATrigger() {
        assertNull(
            ComposerFileTrigger.detect(draft = "@src", caret = 1, selectionLength = 3),
        )
    }

    @Test
    fun applyingReplacesOnlyTheTriggerAndLeavesTheCaretAfterIt() {
        val draft = "please read @src and stop"
        val trigger = requireNotNull(ComposerFileTrigger.detect(draft = draft, caret = 16))
        val completed = trigger.applying("@src/main.swift ", draft)

        assertEquals("please read @src/main.swift and stop", completed.draft)
        assertEquals(28, completed.caret)
    }

    @Test
    fun applyingCollapsesADoubleSpaceAndStepsOverTheExistingOne() {
        val draft = "read @src now"
        val trigger = requireNotNull(ComposerFileTrigger.detect(draft = draft, caret = 9))
        val completed = trigger.applying("@README.md ", draft)

        assertEquals("read @README.md now", completed.draft)
        assertEquals(16, completed.caret)
    }

    @Test
    fun applyingAnEmptyReplacementRemovesTheTrigger() {
        val draft = "read @src now"
        val trigger = requireNotNull(ComposerFileTrigger.detect(draft = draft, caret = 9))
        val completed = trigger.applying("", draft)

        assertEquals("read  now", completed.draft)
        assertEquals(5, completed.caret)
    }

    @Test
    fun applyingAFolderKeepsTheCaretInsideTheReference() {
        val draft = "@sr"
        val trigger = requireNotNull(ComposerFileTrigger.detect(draft = draft, caret = 3))
        val completed = trigger.applying("@src/", draft)

        assertEquals("@src/", completed.draft)
        assertEquals(5, completed.caret)
    }
}
