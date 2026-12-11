package com.uzairansar.hermex.ui.git

import com.uzairansar.hermex.core.model.DiffLine
import com.uzairansar.hermex.core.model.DiffLineKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewWordDiffTest {

    @Test
    fun highlightsOnlyTheChangedWord() {
        val pair = ReviewWordDiff.ranges(
            deletion = "let total = price * count",
            addition = "let total = price * quantity",
        )
        assertEquals(listOf(20..24), pair.deletion)
        assertEquals(listOf(20..27), pair.addition)
    }

    @Test
    fun adjacentChangesMergeAcrossASingleNeutralCharacter() {
        val pair = ReviewWordDiff.ranges(
            deletion = "let value = foo.bar ?? fallback",
            addition = "let value = baz.qux ?? fallback",
        )
        assertEquals(listOf(12..18), pair.deletion)
        assertEquals(listOf(12..18), pair.addition)
    }

    @Test
    fun rewrittenLinesStayPlainAboveTheCoverageGate() {
        val pair = ReviewWordDiff.ranges(
            deletion = "alpha beta gamma delta",
            addition = "one two three four",
        )
        assertEquals(emptyList<IntRange>(), pair.deletion)
        assertEquals(emptyList<IntRange>(), pair.addition)
    }

    @Test
    fun tooManyRangesStayPlain() {
        val pair = ReviewWordDiff.ranges(
            deletion = "a1 keep b1 keep c1 keep d1 keep e1 keep keep keep keep keep keep keep keep",
            addition = "a2 keep b2 keep c2 keep d2 keep e2 keep keep keep keep keep keep keep keep",
        )
        assertEquals(emptyList<IntRange>(), pair.deletion)
        assertEquals(emptyList<IntRange>(), pair.addition)
    }

    @Test
    fun longLinesAreSkipped() {
        val long = "x".repeat(ReviewWordDiff.maxLineLength + 1)
        val pair = ReviewWordDiff.ranges(deletion = long, addition = long + "y")
        assertEquals(emptyList<IntRange>(), pair.deletion)
        assertEquals(emptyList<IntRange>(), pair.addition)
    }

    @Test
    fun annotatePairsRunsIndexByIndexAndStopsAtContextRows() {
        fun line(id: Int, kind: DiffLineKind, content: String): DiffLine =
            DiffLine(
                id = id,
                kind = kind,
                text = prefixed(kind, content),
                oldLineNumber = null,
                newLineNumber = null,
            )

        val lines = listOf(
            line(0, DiffLineKind.Deletion, "let a = one"),
            line(1, DiffLineKind.Deletion, "let b = two"),
            line(2, DiffLineKind.Addition, "let a = uno"),
            line(3, DiffLineKind.Context, "@@ -9,1 +9,1 @@"),
            line(4, DiffLineKind.Addition, "let b = dos"),
        )
        val annotations = ReviewWordDiff.annotate(lines)

        assertEquals(listOf(8..10), annotations[0])
        assertEquals(listOf(8..10), annotations[2])
        assertTrue(annotations[1].isNullOrEmpty())
        assertTrue(annotations[3].isNullOrEmpty())
        assertTrue(annotations[4].isNullOrEmpty())
    }

    @Test
    fun annotateLeavesContextUntouched() {
        val lines = listOf(
            DiffLine(
                id = 0,
                kind = DiffLineKind.Context,
                text = " let total = price * count",
                oldLineNumber = 1,
                newLineNumber = 1,
            ),
            DiffLine(
                id = 1,
                kind = DiffLineKind.Context,
                text = " let total = price * quantity",
                oldLineNumber = 2,
                newLineNumber = 2,
            ),
        )
        assertTrue(ReviewWordDiff.annotate(lines).isEmpty())
    }

    private fun prefixed(kind: DiffLineKind, content: String): String = when (kind) {
        DiffLineKind.Addition -> "+$content"
        DiffLineKind.Deletion -> "-$content"
        DiffLineKind.Context -> " $content"
    }
}
