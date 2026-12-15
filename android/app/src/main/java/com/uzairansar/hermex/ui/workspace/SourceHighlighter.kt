package com.uzairansar.hermex.ui.workspace

import com.uzairansar.hermex.ui.chat.HermexGrammarLocator
import io.noties.prism4j.Prism4j

/** One syntax colour run inside a row's text, in UTF-16 units of the row content. */
data class SourceHighlightRun(val start: Int, val end: Int, val color: Int)

/** A colour span in the joined source text. */
data class SourceColorRange(val start: Int, val end: Int, val color: Int)

/**
 * Colours per token type, matching the two Highlightr themes the iOS source viewer
 * uses: `github-dark` in dark mode and `xcode` in light mode.
 */
internal object SourceHighlightPalette {
    private val dark = mapOf(
        "keyword" to 0xFFFF7B72.toInt(),
        "atrule" to 0xFFFF7B72.toInt(),
        "selector" to 0xFFFF7B72.toInt(),
        "string" to 0xFFA5D6FF.toInt(),
        "char" to 0xFFA5D6FF.toInt(),
        "attr-value" to 0xFFA5D6FF.toInt(),
        "regex" to 0xFFA5D6FF.toInt(),
        "url" to 0xFFA5D6FF.toInt(),
        "comment" to 0xFF8B949E.toInt(),
        "prolog" to 0xFF8B949E.toInt(),
        "doctype" to 0xFF8B949E.toInt(),
        "cdata" to 0xFF8B949E.toInt(),
        "number" to 0xFF79C0FF.toInt(),
        "boolean" to 0xFF79C0FF.toInt(),
        "constant" to 0xFF79C0FF.toInt(),
        "symbol" to 0xFF79C0FF.toInt(),
        "literal" to 0xFF79C0FF.toInt(),
        "builtin" to 0xFF79C0FF.toInt(),
        "built_in" to 0xFF79C0FF.toInt(),
        "function" to 0xFFD2A8FF.toInt(),
        "title" to 0xFFD2A8FF.toInt(),
        "class-name" to 0xFFD2A8FF.toInt(),
        "tag" to 0xFF7EE787.toInt(),
        "attr-name" to 0xFFFFA657.toInt(),
        "property" to 0xFFFFA657.toInt(),
        "variable" to 0xFFFFA657.toInt(),
        "parameter" to 0xFFFFA657.toInt(),
        "operator" to 0xFFFF7B72.toInt(),
        "namespace" to 0xFFC9D1D9.toInt(),
    )

    private val light = mapOf(
        "keyword" to 0xFF9B2393.toInt(),
        "atrule" to 0xFF9B2393.toInt(),
        "selector" to 0xFF9B2393.toInt(),
        "string" to 0xFFC41A16.toInt(),
        "char" to 0xFFC41A16.toInt(),
        "attr-value" to 0xFFC41A16.toInt(),
        "regex" to 0xFFC41A16.toInt(),
        "url" to 0xFFC41A16.toInt(),
        "comment" to 0xFF6C7986.toInt(),
        "prolog" to 0xFF6C7986.toInt(),
        "doctype" to 0xFF6C7986.toInt(),
        "cdata" to 0xFF6C7986.toInt(),
        "number" to 0xFF1C00CF.toInt(),
        "boolean" to 0xFF1C00CF.toInt(),
        "constant" to 0xFF1C00CF.toInt(),
        "symbol" to 0xFF1C00CF.toInt(),
        "literal" to 0xFF1C00CF.toInt(),
        "builtin" to 0xFF1C00CF.toInt(),
        "built_in" to 0xFF1C00CF.toInt(),
        "function" to 0xFF326D74.toInt(),
        "title" to 0xFF326D74.toInt(),
        "class-name" to 0xFF0B4F79.toInt(),
        "tag" to 0xFF0B4F79.toInt(),
        "attr-name" to 0xFF836C28.toInt(),
        "property" to 0xFF836C28.toInt(),
        "variable" to 0xFF836C28.toInt(),
        "parameter" to 0xFF836C28.toInt(),
        "operator" to 0xFF9B2393.toInt(),
        "namespace" to 0xFF000000.toInt(),
    )

    fun colorFor(type: String, alias: String?, isDark: Boolean): Int? {
        val table = if (isDark) dark else light
        if (alias != null) table[alias]?.let { return it }
        return table[type]
    }
}

/**
 * Runs Prism4j over a contiguous slice of lines and returns colour runs per line.
 * Mirrors iOS `SourceHighlighter`: lines longer than [maxLineLength] are blanked
 * before tokenizing (they draw plain), and whole-text colour runs are split into
 * per-line, line-local offsets.
 */
class SourceHighlighter(
    private val prism4j: Prism4j = Prism4j(HermexGrammarLocator()),
) {
    /** Lines longer than this are blanked before tokenizing; they draw plain. */
    val maxLineLength: Int = MAX_LINE_LENGTH

    /**
     * Colour runs per line, or null when the grammar is unavailable or rejects
     * the language.
     */
    fun highlight(lines: List<String>, language: String, isDark: Boolean): List<List<SourceHighlightRun>>? {
        val ranges = colorRanges(lines, language, isDark) ?: return null
        val source = lines.map { if (it.length > MAX_LINE_LENGTH) "" else it }
        val joined = source.joinToString("\n")
        return runsByLine(joined, ranges, lines.size)
    }

    /** Colour ranges in the joined, blanked source, or null when unsupported. */
    fun colorRanges(lines: List<String>, language: String, isDark: Boolean): List<SourceColorRange>? {
        val grammarName = SourceHighlightLanguage.grammarName(language) ?: return null
        val grammar = prism4j.grammar(grammarName) ?: return null
        val source = lines.map { if (it.length > MAX_LINE_LENGTH) "" else it }
        val joined = source.joinToString("\n")
        val nodes = prism4j.tokenize(joined, grammar)
        val ranges = mutableListOf<SourceColorRange>()
        collect(nodes, null, isDark, ranges)
        return ranges
    }

    private fun collect(
        nodes: List<Prism4j.Node>,
        inheritedColor: Int?,
        isDark: Boolean,
        out: MutableList<SourceColorRange>,
    ) {
        var offset = 0
        // Offsets are accumulated by the caller through `walkAt`; see below.
        for (node in nodes) {
            offset += walk(node, offset, inheritedColor, isDark, out)
        }
    }

    private fun walk(
        node: Prism4j.Node,
        start: Int,
        inheritedColor: Int?,
        isDark: Boolean,
        out: MutableList<SourceColorRange>,
    ): Int {
        if (!node.isSyntax) {
            val text = (node as Prism4j.Text).literal()
            if (inheritedColor != null && text.isNotEmpty()) {
                out += SourceColorRange(start, start + text.length, inheritedColor)
            }
            return text.length
        }
        val syntax = node as Prism4j.Syntax
        val type = syntax.type()
        val alias = syntax.alias()?.takeIf { it.isNotEmpty() }
        val color = SourceHighlightPalette.colorFor(type, alias, isDark) ?: inheritedColor
        val children = syntax.children()
        var cursor = start
        if (children.isNullOrEmpty()) {
            val matched = syntax.matchedString()
            if (color != null && matched.isNotEmpty()) {
                out += SourceColorRange(cursor, cursor + matched.length, color)
            }
            return matched.length
        }
        for (child in children) {
            cursor += walk(child, cursor, color, isDark, out)
        }
        return cursor - start
    }

    companion object {
        const val MAX_LINE_LENGTH = 1_000

        /**
         * Splits whole-string colour runs into per-line runs with line-local
         * offsets. Text left uncoloured has no run and draws in the label colour.
         */
        fun runsByLine(
            text: String,
            colorRanges: List<SourceColorRange>,
            lineCount: Int,
        ): List<List<SourceHighlightRun>> {
            val runs = List(lineCount) { mutableListOf<SourceHighlightRun>() }
            var lineStart = 0
            var runCursor = 0
            for (lineIndex in 0 until lineCount) {
                if (lineStart > text.length) break
                val newline = text.indexOf('\n', lineStart)
                val lineEnd = if (newline == -1) text.length else newline
                while (runCursor < colorRanges.size && colorRanges[runCursor].end <= lineStart) {
                    runCursor += 1
                }
                var index = runCursor
                while (index < colorRanges.size && colorRanges[index].start < lineEnd) {
                    val overlapStart = maxOf(colorRanges[index].start, lineStart)
                    val overlapEnd = minOf(colorRanges[index].end, lineEnd)
                    if (overlapEnd > overlapStart) {
                        runs[lineIndex].add(
                            SourceHighlightRun(
                                start = overlapStart - lineStart,
                                end = overlapEnd - lineStart,
                                color = colorRanges[index].color,
                            ),
                        )
                    }
                    index += 1
                }
                if (newline == -1) break
                lineStart = lineEnd + 1
            }
            return runs
        }
    }
}
