package com.uzairansar.hermex.ui.review

import com.uzairansar.hermex.core.model.DiffLineKind
import com.uzairansar.hermex.ui.workspace.SourceFileRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Port of iOS `HermesMobileTests/ReviewDiffSelectionTests.swift` (v2.2.0): tap/long-press
 * line selection, Comment… context Markdown, fence growth, source fences, and batched
 * draft appends.
 */
class ReviewCommentSelectionTest {
    private val rows: List<ReviewDiffRow> = listOf(
        ReviewDiffRow(id = "f:header", fileID = "f", isFileHeader = true, headerPath = "Sources/App.swift"),
        ReviewDiffRow(id = "f:hunk:0", fileID = "f"),
        ReviewDiffRow(
            id = "f:line:0",
            fileID = "f",
            line = ReviewDiffLine("let a = 1", DiffLineKind.Context, oldLineNumber = 10, newLineNumber = 10),
        ),
        ReviewDiffRow(
            id = "f:line:1",
            fileID = "f",
            line = ReviewDiffLine("old()", DiffLineKind.Deletion, oldLineNumber = 11, newLineNumber = null),
        ),
        ReviewDiffRow(
            id = "f:line:2",
            fileID = "f",
            line = ReviewDiffLine("new()", DiffLineKind.Addition, oldLineNumber = null, newLineNumber = 11),
        ),
        ReviewDiffRow(
            id = "f:line:3",
            fileID = "f",
            line = ReviewDiffLine("}", DiffLineKind.Context, oldLineNumber = 12, newLineNumber = 12),
        ),
        ReviewDiffRow(id = "g:header", fileID = "g", isFileHeader = true, headerPath = "Other.swift"),
        ReviewDiffRow(
            id = "g:line:0",
            fileID = "g",
            line = ReviewDiffLine("x", DiffLineKind.Addition, oldLineNumber = null, newLineNumber = 1),
        ),
    )

    @Test
    fun tapSelectsOneLineAndTappingItAgainClears() {
        var selection = ReviewDiffSelection()
        selection = selection.tap(rowID = "f:line:1", fileID = "f")
        assertEquals(setOf("f:line:1"), selection.selectedRowIDs(rows))
        selection = selection.tap(rowID = "f:line:1", fileID = "f")
        assertTrue(selection.isEmpty)
    }

    @Test
    fun longPressThenTapSelectsTheRangeInEitherDirection() {
        var selection = ReviewDiffSelection()
        selection = selection.longPress(rowID = "f:line:3", fileID = "f")
        assertTrue(selection.isAwaitingRangeEnd)
        assertEquals(
            setOf("f:line:3"),
            selection.selectedRowIDs(rows),
        )
        selection = selection.tap(rowID = "f:line:0", fileID = "f")
        assertFalse(selection.isAwaitingRangeEnd)
        assertEquals(
            setOf("f:line:0", "f:line:1", "f:line:2", "f:line:3"),
            selection.selectedRowIDs(rows),
        )

        selection = selection.tap(rowID = "f:line:2", fileID = "f")
        assertEquals(setOf("f:line:2"), selection.selectedRowIDs(rows))
    }

    @Test
    fun tapInAnotherFileWhileAwaitingStartsFresh() {
        var selection = ReviewDiffSelection()
        selection = selection.longPress(rowID = "f:line:0", fileID = "f")
        selection = selection.tap(rowID = "g:line:0", fileID = "g")
        assertEquals(setOf("g:line:0"), selection.selectedRowIDs(rows))
        assertFalse(selection.isAwaitingRangeEnd)
    }

    /** A comment left empty lands exactly as the old "Add to prompt" snippet did (#399). */
    @Test
    fun uncommentedSnippetIsPathLineRangeAndFencedDiff() {
        var selection = ReviewDiffSelection()
        selection = selection.longPress(rowID = "f:line:0", fileID = "f")
        selection = selection.tap(rowID = "f:line:3", fileID = "f")
        assertEquals(
            "Sources/App.swift L10-L12\n" +
                "```diff\n" +
                " let a = 1\n" +
                "-old()\n" +
                "+new()\n" +
                " }\n" +
                "```",
            selection.commentContext(rows)?.markdown(comment = " \n"),
        )

        selection = selection.tap(rowID = "g:line:0", fileID = "g")
        assertEquals(
            "Other.swift L1\n```diff\n+x\n```",
            selection.commentContext(rows)?.markdown(),
        )
        selection = selection.clear()
        assertNull(selection.commentContext(rows))
    }

    @Test
    fun fenceOutgrowsBackticksInsideTheSelection() {
        val markdown = listOf(
            ReviewDiffRow(id = "m:header", fileID = "m", isFileHeader = true, headerPath = "README.md"),
            ReviewDiffRow(
                id = "m:line:0",
                fileID = "m",
                line = ReviewDiffLine("```swift", DiffLineKind.Addition, oldLineNumber = null, newLineNumber = 4),
            ),
            ReviewDiffRow(
                id = "m:line:1",
                fileID = "m",
                line = ReviewDiffLine("let x = `y`", DiffLineKind.Addition, oldLineNumber = null, newLineNumber = 5),
            ),
        )
        var selection = ReviewDiffSelection()
        selection = selection.longPress(rowID = "m:line:0", fileID = "m")
        selection = selection.tap(rowID = "m:line:1", fileID = "m")
        assertEquals(
            "README.md L4-L5\n" +
                "````diff\n" +
                "+```swift\n" +
                "+let x = `y`\n" +
                "````",
            selection.commentContext(markdown)?.markdown(),
        )
    }

    @Test
    fun sourceSelectionQuotesUnprefixedLinesInALanguageFence() {
        val source = SourceFileRows.rows(
            SourceFileRows.lines("/// Use `x`:\n/// ```\nlet x = 1"),
        )
        var selection = ReviewDiffSelection()
        selection = selection.longPress(rowID = SourceFileRows.rowID(0), fileID = SourceFileRows.fileID)
        selection = selection.tap(rowID = SourceFileRows.rowID(2), fileID = SourceFileRows.fileID)
        assertEquals(
            "Sources/X.swift L1-L3: rename x\n" +
                "````swift\n" +
                "/// Use `x`:\n" +
                "/// ```\n" +
                "let x = 1\n" +
                "````",
            selection.sourceCommentContext(source, path = "Sources/X.swift", language = "swift")?.markdown(comment = "rename x"),
        )
    }

    /**
     * Comments from two files land after what the user typed, in the order added, each a
     * paragraph of its own, and the bar counts them.
     */
    @Test
    fun commentsAppendToTheDraftInOrder() {
        var composer = ReviewCommentComposer()
        var draft = "Can you tighten these up?"
        var selection = ReviewDiffSelection()
        val comments = listOf(
            Triple("f:line:1", "f", "why remove this?"),
            Triple("g:line:0", "g", ""),
            Triple("f:line:2", "f", "and this"),
        )
        for ((rowID, fileID, comment) in comments) {
            selection = selection.tap(rowID = rowID, fileID = fileID)
            composer = composer.open(selection.commentContext(rows))
            val added = composer.add(comment = comment)
            draft = ReviewCommentComposer.appending(requireNotNull(added.markdown), to = draft)
            composer = added.composer
        }
        assertEquals(
            "Can you tighten these up?\n\n" +
                "Sources/App.swift L11: why remove this?\n" +
                "```diff\n-old()\n```\n\n" +
                "Other.swift L1\n" +
                "```diff\n+x\n```\n\n" +
                "Sources/App.swift L11: and this\n" +
                "```diff\n+new()\n```\n",
            draft,
        )
        assertEquals(3, composer.addedCount)
        assertNull(composer.context)
    }

    @Test
    fun discardedContextAddsNothing() {
        val composer = ReviewCommentComposer()
            .open(rows.let { ReviewDiffSelection().tap("f:line:0", "f").commentContext(it) })
            .discard()
        val added = composer.add("late")
        assertNull(added.markdown)
        assertEquals(0, added.composer.addedCount)
    }

    @Test
    fun diffRowsUseStableIDsAndStripTheDiffPrefix() {
        val hunks = com.uzairansar.hermex.core.model.DiffHunkParser.parse(
            "@@ -10,2 +10,2 @@\n let a = 1\n-old()\n+new()\n",
        )
        val built = ReviewCommentRows.diffRows("Sources/App.swift", hunks)
        assertTrue(built.any { it.isFileHeader && it.headerPath == "Sources/App.swift" })
        val lineRows = built.filter { it.line != null }
        assertEquals("let a = 1", lineRows[0].line?.content)
        assertEquals("old()", lineRows[1].line?.content)
        assertEquals("new()", lineRows[2].line?.content)
        val selection = ReviewDiffSelection()
            .longPress(ReviewCommentRows.diffLineRowID("Sources/App.swift", 0, 0), "Sources/App.swift")
            .tap(ReviewCommentRows.diffLineRowID("Sources/App.swift", 0, 2), "Sources/App.swift")
        assertEquals(
            "Sources/App.swift L10-L11\n```diff\n let a = 1\n-old()\n+new()\n```",
            selection.commentContext(built)?.markdown(),
        )
    }
}
