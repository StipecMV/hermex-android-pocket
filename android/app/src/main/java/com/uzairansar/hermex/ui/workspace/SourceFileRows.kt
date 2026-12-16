package com.uzairansar.hermex.ui.workspace

import com.uzairansar.hermex.core.model.DiffLineKind
import com.uzairansar.hermex.ui.review.ReviewDiffLine
import com.uzairansar.hermex.ui.review.ReviewDiffRow

/**
 * Turns file text into the flat rows the source reader draws: one row per line,
 * numbered from one, tabs expanded to four spaces so the character grid holds.
 *
 * Port of iOS `HermesMobile/Features/Workspace/SourceViewer/SourceFileRows.swift`.
 */
object SourceFileRows {
    const val fileID = "source"

    fun rowID(lineIndex: Int): String = "source:line:$lineIndex"

    /** Lines as they will be drawn. A trailing newline does not add an empty last line. */
    fun lines(content: String): List<String> {
        val lines = content.split("\n").map { raw ->
            var line = raw.replace("\t", "    ")
            if (line.endsWith("\r")) line = line.dropLast(1)
            line
        }.toMutableList()
        if (lines.size > 1 && lines.last().isEmpty()) lines.removeAt(lines.lastIndex)
        return lines
    }

    /** One context row per line, keeping the same ids and numbering iOS uses for selection. */
    fun rows(lines: List<String>): List<ReviewDiffRow> =
        lines.mapIndexed { index, line ->
            ReviewDiffRow(
                id = rowID(index),
                fileID = fileID,
                line = ReviewDiffLine(
                    content = line,
                    change = DiffLineKind.Context,
                    oldLineNumber = null,
                    newLineNumber = index + 1,
                ),
            )
        }
}
