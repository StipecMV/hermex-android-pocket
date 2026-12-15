package com.uzairansar.hermex.ui.workspace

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
}
