package com.uzairansar.hermex.ui.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #642: a skill chip shortens its source (`/device-aliases` → `device-aliases`), and the old
 * offset mapping sent every offset inside a chip to the chip's end. An IME composition that landed
 * inside the chip (the soft keyboard composes the word it is typing; picking the skill from the
 * slash list replaced the draft but kept that stale composition) then mapped to a zero-length
 * visual range, and `LegacyCursorAnchorInfoBuilder.addCharacterBounds` crashed inside
 * `TextLayout.fillBoundingBoxes` with `IllegalArgumentException` (`endOffset must be greater than
 * startOffset`).
 */
class ComposerChipOffsetMappingTest {
    private val catalog = ComposerChipCatalog(
        skills = listOf(SlashSkillSuggestion(name = "device-aliases", slug = "device-aliases")),
    )

    private fun transformed(draft: String): Pair<OffsetMapping, Int> {
        val tokens = ComposerChipTokenizer.tokens(draft, catalog)
        val filter = ComposerChipVisualTransformation(tokens, Color.Unspecified, Color.Unspecified)
        val text = filter.filter(AnnotatedString(draft))
        return text.offsetMapping to text.text.length
    }

    /**
     * What Compose's cursor anchor builder needs from a composition range: a non-empty, in-bounds
     * visual range, and a per-character index that stays inside the array it allocates for it
     * (`addCharacterBounds`: `array = FloatArray((end - start) * 4)`, index `4 * (mapped - start)`).
     */
    private fun assertValidCursorRange(draft: String, start: Int, end: Int) {
        val (mapping, transformedLength) = transformed(draft)
        val transformedStart = mapping.originalToTransformed(start)
        val transformedEnd = mapping.originalToTransformed(end)
        assertTrue(
            "in bounds: $transformedStart..$transformedEnd of $transformedLength (draft \"$draft\", range $start..$end)",
            transformedStart >= 0 && transformedEnd <= transformedLength,
        )
        assertTrue(
            "non-empty: $transformedStart..$transformedEnd (draft \"$draft\", range $start..$end)",
            transformedEnd > transformedStart,
        )
        val span = transformedEnd - transformedStart
        for (offset in start until end) {
            val index = mapping.originalToTransformed(offset) - transformedStart
            assertTrue(
                "array index $index for offset $offset outside 0 until $span (draft \"$draft\", range $start..$end)",
                index in 0 until span,
            )
        }
    }

    @Test
    fun aCompositionInsideAChipMapsToANonEmptyInBoundsVisualRange() {
        // Typing `/dev` with a soft keyboard leaves the composition (1, 4); the skill inserted
        // from the slash list replaces the draft with the chip drawn.
        assertValidCursorRange("/device-aliases ", start = 1, end = 4)
    }

    @Test
    fun aCompositionCoveringTheWholeChipMapsWithoutCollapsing() {
        assertValidCursorRange("/device-aliases ", start = 0, end = 15)
        assertValidCursorRange("/device-aliases ", start = 1, end = 15)
    }

    @Test
    fun aCompositionAfterTheChipStaysValid() {
        assertValidCursorRange("/device-aliases a", start = 16, end = 17)
        assertValidCursorRange("/device-aliases aliases", start = 16, end = 23)
    }

    @Test
    fun theMappingStaysMonotoneAndSpansTheWholeVisualText() {
        val draft = "/device-aliases aliases"
        val (mapping, transformedLength) = transformed(draft)
        assertEquals(0, mapping.originalToTransformed(0))
        assertEquals(transformedLength, mapping.originalToTransformed(draft.length))
        assertEquals(draft.length, mapping.transformedToOriginal(transformedLength))
        var previous = -1
        for (offset in 0..draft.length) {
            val mapped = mapping.originalToTransformed(offset)
            assertTrue("offset $offset mapped backwards: $mapped after $previous", mapped >= previous)
            assertTrue("offset $offset mapped out of bounds: $mapped of $transformedLength", mapped in 0..transformedLength)
            previous = mapped
        }
    }

    @Test
    fun aBotMentionChipIsMappedTheSameWay() {
        // `@work` (5) → `work` (4): the mention chip shortens its source too.
        val bot = com.uzairansar.hermex.ui.bots.BotRoster.fromProfiles(
            listOf(com.uzairansar.hermex.core.model.ProfileSummary(name = "work", displayName = "Work")),
        ).first()
        val botCatalog = ComposerChipCatalog(
            skills = emptyList(),
            bots = mapOf("work" to bot),
        )
        val draft = "@work hello"
        val tokens = ComposerChipTokenizer.tokens(draft, botCatalog)
        assertEquals(1, tokens.size)
        val filter = ComposerChipVisualTransformation(tokens, Color.Unspecified, Color.Unspecified)
        val text = filter.filter(AnnotatedString(draft))
        val mapping = text.offsetMapping
        val transformedLength = text.text.length
        val transformedStart = mapping.originalToTransformed(1)
        val transformedEnd = mapping.originalToTransformed(4)
        assertTrue(
            "mention chip composition: $transformedStart..$transformedEnd of $transformedLength",
            transformedEnd > transformedStart && transformedEnd <= transformedLength,
        )
    }
}
