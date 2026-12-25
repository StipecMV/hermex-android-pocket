package com.uzairansar.hermex.ui.chat

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/**
 * The composer's [TextFieldValue] for a programmatically replaced [draft], or null when the field
 * already shows that text.
 *
 * A replacement (a slash completion — picking a skill — a file or bot completion, a voice
 * transcript, a restored draft) must drop the IME's composing region. `copy(text = …)` carries the
 * old composition over, and with a chip that shortens the text (`/device-aliases` → `device-aliases`)
 * the stale range maps to a zero-length visual range: `LegacyCursorAnchorInfoBuilder.addCharacterBounds`
 * then throws `IllegalArgumentException` inside `TextLayout.fillBoundingBoxes` (#642).
 */
internal fun composerFieldForReplacedDraft(current: TextFieldValue, draft: String): TextFieldValue? =
    if (draft == current.text) {
        null
    } else {
        TextFieldValue(text = draft, selection = TextRange(draft.length))
    }
