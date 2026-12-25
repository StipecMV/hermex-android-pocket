package com.uzairansar.hermex.ui.chat

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Issue #642: picking a skill from the slash list replaced the draft with `copy(text = …)`, which
 * kept the IME's composing region of the typed prefix. Once the chip shortened the text that
 * composition mapped to an empty visual range and the cursor anchor builder crashed.
 */
class ComposerDraftFieldSyncTest {

    @Test
    fun aReplacedDraftDropsTheStaleCompositionAndPutsTheCaretAtTheEnd() {
        val current = TextFieldValue(
            text = "/dev",
            selection = TextRange(4),
            composition = TextRange(1, 4),
        )

        val replaced = composerFieldForReplacedDraft(current, "/device-aliases ")

        assertEquals("/device-aliases ", replaced?.text)
        assertEquals(TextRange(16), replaced?.selection)
        assertNull("a replaced draft must not keep the IME composition", replaced?.composition)
    }

    @Test
    fun anUnchangedDraftLeavesTheFieldAlone() {
        val current = TextFieldValue(
            text = "/device-aliases ",
            selection = TextRange(16),
            composition = TextRange(1, 4),
        )

        assertNull(composerFieldForReplacedDraft(current, "/device-aliases "))
    }
}
