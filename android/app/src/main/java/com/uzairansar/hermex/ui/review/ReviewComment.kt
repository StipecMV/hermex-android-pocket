package com.uzairansar.hermex.ui.review

import com.uzairansar.hermex.core.model.DiffHunk
import com.uzairansar.hermex.core.model.DiffLineKind
import com.uzairansar.hermex.data.share.SharedDraftPolicy

/**
 * One selectable review row: a diff/source line, or the surrounding headers that keep a
 * range selection anchored across hunks. Port of iOS `ReviewDiffRow`.
 */
data class ReviewDiffRow(
    val id: String,
    val fileID: String,
    val line: ReviewDiffLine? = null,
    val isFileHeader: Boolean = false,
    val headerPath: String? = null,
)

/** A drawn line: content without the unified-diff prefix, tabs expanded. */
data class ReviewDiffLine(
    val content: String,
    val change: DiffLineKind,
    val oldLineNumber: Int? = null,
    val newLineNumber: Int? = null,
) {
    /** The number shown in the gutter: the new side, or the old side for a deletion. */
    val displayLineNumber: Int? get() = newLineNumber ?: oldLineNumber
}

/**
 * Line selection on a review surface. A tap selects one line (tapping it again clears),
 * a long press anchors a range and the next tap in the same file ends it. Row ids keep
 * the selection stable across a rows rebuild.
 *
 * Port of iOS `HermesMobile/Features/Workspace/ReviewDiff/ReviewDiffSelection.swift`.
 */
data class ReviewDiffSelection(
    val fileID: String? = null,
    val anchorRowID: String? = null,
    val endRowID: String? = null,
    /** True between a long press and the tap that ends the range. */
    val isAwaitingRangeEnd: Boolean = false,
) {
    val isEmpty: Boolean get() = anchorRowID == null

    fun longPress(rowID: String, fileID: String): ReviewDiffSelection =
        copy(
            fileID = fileID,
            anchorRowID = rowID,
            endRowID = rowID,
            isAwaitingRangeEnd = true,
        )

    fun tap(rowID: String, fileID: String): ReviewDiffSelection {
        if (isAwaitingRangeEnd && this.fileID == fileID) {
            return copy(endRowID = rowID, isAwaitingRangeEnd = false)
        }
        if (anchorRowID == rowID && endRowID == rowID) return clear()
        return copy(
            fileID = fileID,
            anchorRowID = rowID,
            endRowID = rowID,
            isAwaitingRangeEnd = false,
        )
    }

    fun clear(): ReviewDiffSelection = ReviewDiffSelection()

    /** The line rows between anchor and end, inclusive, in either direction. */
    fun selectedRows(rows: List<ReviewDiffRow>): List<ReviewDiffRow> {
        val anchor = anchorRowID ?: return emptyList()
        val end = endRowID ?: return emptyList()
        val anchorIndex = rows.indexOfFirst { it.id == anchor }
        if (anchorIndex < 0) return emptyList()
        val endIndex = rows.indexOfFirst { it.id == end }
        if (endIndex < 0) return emptyList()
        val range = minOf(anchorIndex, endIndex)..maxOf(anchorIndex, endIndex)
        return rows.subList(range.first, range.last + 1)
            .filter { it.line != null && it.fileID == fileID }
    }

    fun selectedRowIDs(rows: List<ReviewDiffRow>): Set<String> =
        selectedRows(rows).map { it.id }.toSet()

    /**
     * The selected diff lines for Comment…: prefixed with `+`, `-`, or a space so the
     * agent sees what was added, removed, or unchanged, in a `diff` fence.
     */
    fun commentContext(rows: List<ReviewDiffRow>): ReviewCommentContext? {
        val path = rows.firstOrNull { it.fileID == fileID && it.isFileHeader }?.headerPath ?: fileID
        return commentContext(rows, path, "diff") { line ->
            when (line.change) {
                DiffLineKind.Addition -> "+" + line.content
                DiffLineKind.Deletion -> "-" + line.content
                DiffLineKind.Context -> " " + line.content
            }
        }
    }

    /**
     * The selected lines of a workspace file for Comment…: unprefixed, in a fence named
     * for the file's language, or a bare fence for plain text.
     */
    fun sourceCommentContext(
        rows: List<ReviewDiffRow>,
        path: String,
        language: String?,
    ): ReviewCommentContext? =
        commentContext(rows, path, language ?: "") { it.content }

    private fun commentContext(
        rows: List<ReviewDiffRow>,
        path: String?,
        language: String,
        quote: (ReviewDiffLine) -> String,
    ): ReviewCommentContext? {
        val lines = selectedRows(rows).mapNotNull { it.line }
        if (path == null || lines.isEmpty()) return null
        val numbers = lines.mapNotNull { it.displayLineNumber }
        val body = lines.map(quote)
        // One backtick longer than any run inside, so selecting a Markdown code block
        // cannot close the fence early.
        val fence = "`".repeat(maxOf(3, longestBacktickRun(body) + 1))
        return ReviewCommentContext(
            path = path,
            lines = if (numbers.isEmpty()) null else numbers.first() to numbers.last(),
            fencedLines = "$fence$language\n${body.joinToString("\n")}\n$fence",
        )
    }

    private fun longestBacktickRun(lines: List<String>): Int {
        var longest = 0
        for (line in lines) {
            var run = 0
            for (character in line) {
                run = if (character == '`') run + 1 else 0
                if (run > longest) longest = run
            }
        }
        return longest
    }
}

/**
 * Selected lines captured when Comment… opens, so the sheet names them and Add quotes
 * them even if the surface's rows change underneath. Port of iOS `ReviewCommentContext`.
 */
data class ReviewCommentContext(
    val path: String,
    /**
     * First and last display line numbers, in row order; null when no line has one. Not
     * a range: a diff can run from a higher old-side number to a lower new-side one.
     */
    val lines: Pair<Int, Int>? = null,
    val fencedLines: String,
) {
    /**
     * What lands in the draft: `path L1-L9`, then `: comment` when there is one, then
     * the fenced lines. A blank comment gives exactly the old "Add to prompt" snippet.
     */
    fun markdown(comment: String = ""): String {
        var heading = path
        val range = lines
        if (range != null) {
            heading += if (range.first == range.second) {
                " L${range.first}"
            } else {
                " L${range.first}-L${range.second}"
            }
        }
        val trimmed = comment.trim()
        if (trimmed.isNotEmpty()) heading += ": $trimmed"
        return "$heading\n$fencedLines"
    }

    /** The sheet's heading, with an en dash between distinct line numbers (iOS). */
    fun sheetHeading(): String {
        val range = lines ?: return path
        val label = if (range.first == range.second) {
            "L${range.first}"
        } else {
            "L${range.first}\u2013L${range.second}"
        }
        return "$path $label"
    }
}

/** Result of [ReviewCommentComposer.add]: the next composer and the Markdown to append. */
data class ReviewCommentComposerAdd(
    val composer: ReviewCommentComposer,
    val markdown: String?,
)

/**
 * The Comment… flow on a review surface. `context` drives the comment sheet; Add turns
 * it into draft Markdown once, and `addedCount` feeds the bar's "N comments added" for
 * this surface's lifetime. The draft itself is the only queue.
 *
 * Port of iOS `ReviewCommentComposer`.
 */
data class ReviewCommentComposer(
    val context: ReviewCommentContext? = null,
    val addedCount: Int = 0,
) {
    fun open(context: ReviewCommentContext?): ReviewCommentComposer = copy(context = context)

    /** The Markdown to append, or null when the context is gone, as after a refresh. */
    fun add(comment: String): ReviewCommentComposerAdd {
        val current = context ?: return ReviewCommentComposerAdd(this, null)
        return ReviewCommentComposerAdd(
            composer = copy(context = null, addedCount = addedCount + 1),
            markdown = current.markdown(comment = comment),
        )
    }

    /**
     * Closes the sheet without adding. Refreshes and content swaps call it so a late
     * Add cannot quote lines that are no longer on screen.
     */
    fun discard(): ReviewCommentComposer = copy(context = null)

    companion object {
        /**
         * The draft with `markdown` appended as its own paragraph, ending in a newline so
         * the next comment or the user's typing starts on a fresh line.
         */
        fun appending(markdown: String, to: String): String =
            SharedDraftPolicy.appendingDraftText(to, markdown)
    }
}

/** Flat rows for the Android diff surface, mirroring iOS `ReviewDiffRowBuilder`. */
object ReviewCommentRows {
    fun diffLineRowID(fileID: String, hunkIndex: Int, lineIndex: Int): String =
        "$fileID:line:$hunkIndex:$lineIndex"

    fun diffHunkRowID(fileID: String, hunkIndex: Int): String = "$fileID:hunk:$hunkIndex"

    fun diffHeaderRowID(fileID: String): String = "$fileID:header"

    fun diffRows(fileID: String, hunks: List<DiffHunk>): List<ReviewDiffRow> {
        val rows = mutableListOf<ReviewDiffRow>()
        rows += ReviewDiffRow(
            id = diffHeaderRowID(fileID),
            fileID = fileID,
            isFileHeader = true,
            headerPath = fileID,
        )
        hunks.forEachIndexed { hunkIndex, hunk ->
            rows += ReviewDiffRow(id = diffHunkRowID(fileID, hunkIndex), fileID = fileID)
            hunk.lines.forEachIndexed { lineIndex, line ->
                val raw = line.text
                val isMarker = raw.startsWith("\\")
                val content = (if (isMarker) raw else raw.drop(1)).replace("\t", "    ")
                rows += ReviewDiffRow(
                    id = diffLineRowID(fileID, hunkIndex, lineIndex),
                    fileID = fileID,
                    line = ReviewDiffLine(
                        content = content,
                        change = line.kind,
                        oldLineNumber = line.oldLineNumber,
                        newLineNumber = line.newLineNumber,
                    ),
                )
            }
        }
        return rows
    }
}
