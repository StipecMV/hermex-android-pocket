package com.uzairansar.hermex.ui.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

/**
 * Draws every [ComposerChipToken] as one atomic chip-like run: the draft keeps `source`, the
 * editor shows the chip's [ComposerChipToken.label] in a raised span, and the offset mapping keeps
 * the caret from landing inside the chip (iOS `ComposerChipTextView` attachment mapping).
 */
class ComposerChipVisualTransformation(
    private val tokens: List<ComposerChipToken>,
    private val chipBackground: Color,
    private val chipContent: Color,
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        if (tokens.isEmpty()) return TransformedText(text, OffsetMapping.Identity)

        val draft = text.text
        val rendered = buildAnnotatedString {
            var cursor = 0
            for (token in tokens) {
                if (token.rangeStart < cursor || token.rangeEnd > draft.length) continue
                if (token.rangeStart > cursor) {
                    append(draft.substring(cursor, token.rangeStart))
                }
                pushStyle(
                    SpanStyle(
                        color = chipContent,
                        background = chipBackground,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
                append(token.label)
                pop()
                cursor = token.rangeEnd
            }
            if (cursor < draft.length) append(draft.substring(cursor))
        }
        return TransformedText(rendered, ComposerChipOffsetMapping(tokens, draft.length))
    }
}

private class ComposerChipOffsetMapping(
    private val tokens: List<ComposerChipToken>,
    private val sourceLength: Int,
) : OffsetMapping {
    override fun originalToTransformed(offset: Int): Int {
        val bounded = offset.coerceIn(0, sourceLength)
        var sourceCursor = 0
        var displayCursor = 0

        for (token in tokens) {
            if (token.rangeStart < sourceCursor || token.rangeEnd > sourceLength) continue
            val gap = token.rangeStart - sourceCursor
            if (bounded <= token.rangeStart) {
                return displayCursor + (bounded - sourceCursor).coerceAtLeast(0)
            }
            if (bounded < token.rangeEnd) {
                return if (bounded <= token.rangeStart) {
                    displayCursor + gap
                } else {
                    displayCursor + gap + token.label.length
                }
            }
            sourceCursor = token.rangeEnd
            displayCursor += gap + token.label.length
        }

        return displayCursor + (bounded - sourceCursor).coerceAtLeast(0)
    }

    override fun transformedToOriginal(offset: Int): Int {
        val displayLength = tokens.sumOf { it.label.length } +
            (sourceLength - tokens.sumOf { it.rangeEnd - it.rangeStart })
        val bounded = offset.coerceIn(0, displayLength)
        var sourceCursor = 0
        var displayCursor = 0

        for (token in tokens) {
            if (token.rangeStart < sourceCursor || token.rangeEnd > sourceLength) continue
            val gap = token.rangeStart - sourceCursor
            val chipEnd = displayCursor + gap + token.label.length
            if (bounded <= displayCursor + gap) {
                return sourceCursor + (bounded - displayCursor).coerceAtLeast(0)
            }
            if (bounded < chipEnd) {
                return token.rangeEnd
            }
            sourceCursor = token.rangeEnd
            displayCursor = chipEnd
        }

        return sourceCursor + (bounded - displayCursor).coerceAtLeast(0)
    }
}
