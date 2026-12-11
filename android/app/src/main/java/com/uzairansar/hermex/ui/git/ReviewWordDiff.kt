package com.uzairansar.hermex.ui.git

import com.uzairansar.hermex.core.model.DiffLine
import com.uzairansar.hermex.core.model.DiffLineKind

/**
 * Word-level highlights for paired deleted/added lines. A run of deletions followed by
 * a run of additions is paired index by index; each pair is diffed by word and the
 * changed words become highlight ranges, subject to gates that keep noisy lines plain.
 *
 * Pure Kotlin port of the iOS ReviewWordDiff (no Compose dependencies). Ranges are
 * [IntRange]s (inclusive ends) over the line content without its diff prefix.
 */
object ReviewWordDiff {
    /** Lines longer than this are never word-diffed. */
    const val maxLineLength = 1000

    /** More ranges than this reads as noise, so the line stays plain. */
    const val maxRangeCount = 4

    /** Highlights covering more than this share of the non-whitespace text mean the
     * line was rewritten, not edited; the line stays plain. */
    const val maxCoverage = 0.45

    data class Pair(val deletion: List<IntRange>, val addition: List<IntRange>)

    /**
     * Adds word-diff ranges to every paired deletion/addition line in [lines].
     * Returns ranges keyed by the line's index in [lines]. Pairs never cross a hunk
     * boundary because this is called per hunk (a context line or the end of the
     * hunk breaks a run).
     */
    fun annotate(lines: List<DiffLine>): Map<Int, List<IntRange>> {
        val result = mutableMapOf<Int, List<IntRange>>()
        var index = 0
        while (index < lines.size) {
            val deleted = mutableListOf<Int>()
            val added = mutableListOf<Int>()
            while (index < lines.size && lines[index].kind == DiffLineKind.Deletion) {
                deleted += index
                index++
            }
            while (index < lines.size && lines[index].kind == DiffLineKind.Addition) {
                added += index
                index++
            }
            if (deleted.isEmpty() && added.isEmpty()) {
                index++
                continue
            }
            for ((deletedIndex, addedIndex) in deleted.zip(added)) {
                val deletedContent = contentOf(lines[deletedIndex])
                val addedContent = contentOf(lines[addedIndex])
                if (deletedContent.isEmpty() || addedContent.isEmpty()) continue
                val pair = ranges(deletion = deletedContent, addition = addedContent)
                if (pair.deletion.isNotEmpty()) {
                    result[deletedIndex] = pair.deletion
                }
                if (pair.addition.isNotEmpty()) {
                    result[addedIndex] = pair.addition
                }
            }
        }
        return result
    }

    /** Content without the diff prefix ('+'/'-' from the parser), when present. */
    internal fun contentOf(line: DiffLine): String {
        val text = line.text
        return when (line.kind) {
            DiffLineKind.Addition -> if (text.startsWith("+")) text.drop(1) else text
            DiffLineKind.Deletion -> if (text.startsWith("-")) text.drop(1) else text
            DiffLineKind.Context -> text
        }
    }

    /** Index of the first content character in [DiffLine.text] (1 when a prefix is present). */
    internal fun contentOffset(line: DiffLine): Int =
        if (line.text.length > contentOf(line).length) line.text.length - contentOf(line).length else 0

    /** Ranges are character offsets. Either side is empty when its gates fail. */
    fun ranges(deletion: String, addition: String): Pair {
        if ((deletion.isEmpty() && addition.isEmpty()) ||
            deletion.length > maxLineLength || addition.length > maxLineLength
        ) {
            return Pair(deletion = emptyList(), addition = emptyList())
        }

        val deletionTokens = tokenize(deletion)
        val additionTokens = tokenize(addition)
        val operations = diff(deletionTokens, additionTokens)

        val deletionSpans = mutableListOf<Span>()
        val additionSpans = mutableListOf<Span>()
        for ((offset, operation) in operations.withIndex()) {
            val isLast = offset == operations.size - 1
            when (operation) {
                is Operation.Equal -> {
                    pushOrJoin(Span(isChanged = false, text = operation.text), deletionSpans, isLast)
                    pushOrJoin(Span(isChanged = false, text = operation.text), additionSpans, isLast)
                }
                is Operation.Removed ->
                    pushOrJoin(Span(isChanged = true, text = operation.text), deletionSpans, isLast)
                is Operation.Added ->
                    pushOrJoin(Span(isChanged = true, text = operation.text), additionSpans, isLast)
            }
        }

        val deletionRanges = trimmed(mergeNearby(rangesFrom(deletionSpans)), deletion)
        val additionRanges = trimmed(mergeNearby(rangesFrom(additionSpans)), addition)
        return Pair(
            deletion = if (passesGates(deletionRanges, deletion)) deletionRanges else emptyList(),
            addition = if (passesGates(additionRanges, addition)) additionRanges else emptyList(),
        )
    }

    private data class Span(val isChanged: Boolean, var text: String)

    /**
     * Consecutive spans of one kind merge. A single neutral character (a dot, a
     * bracket) between two changed words joins the change so the highlight reads as
     * one edit instead of a stutter. The last operation never joins, so a trailing
     * unchanged run stays unhighlighted.
     */
    private fun pushOrJoin(span: Span, spans: MutableList<Span>, isLast: Boolean) {
        if (spans.isEmpty() || isLast) {
            spans += span
            return
        }
        val last = spans.last()
        val joinsSameKind = span.isChanged == last.isChanged
        val joinsSingleNeutral = !span.isChanged && span.text.length == 1 && last.isChanged
        if (joinsSameKind || joinsSingleNeutral) {
            last.text += span.text
            return
        }
        spans += span
    }

    private fun rangesFrom(spans: List<Span>): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        var offset = 0
        for (span in spans) {
            val next = offset + span.text.length
            if (span.isChanged && next > offset) {
                ranges += offset until next
            }
            offset = next
        }
        return ranges
    }

    private fun mergeNearby(ranges: List<IntRange>): List<IntRange> {
        val merged = mutableListOf<IntRange>()
        for (range in ranges) {
            val previous = merged.lastOrNull()
            if (previous != null && range.first - previous.last <= 2) {
                // Swift ranges are half-open: gap of <= 1 between end and next start.
                // IntRange is inclusive, so previous.last is one less than the Swift end.
                merged[merged.lastIndex] = previous.first..range.last
            } else {
                merged += range
            }
        }
        return merged
    }

    private fun trimmed(ranges: List<IntRange>, inContent: String): List<IntRange> =
        ranges.mapNotNull { range ->
            var start = maxOf(0, range.first)
            var end = minOf(inContent.length, range.last + 1)
            while (start < end && inContent[start].isWhitespace()) start++
            while (end > start && inContent[end - 1].isWhitespace()) end--
            if (end > start) start until end else null
        }

    private fun passesGates(ranges: List<IntRange>, inContent: String): Boolean {
        if (ranges.isEmpty() || ranges.size > maxRangeCount) return false
        val meaningful = inContent.count { !it.isWhitespace() }
        if (meaningful == 0) return false
        val highlighted = ranges.sumOf { range ->
            range.count { index -> !inContent[index].isWhitespace() }
        }
        return highlighted.toDouble() / meaningful.toDouble() <= maxCoverage
    }

    /**
     * Runs of word characters, whitespace, and other characters, so "foo.bar" diffs as
     * three tokens and an edit inside a word highlights just that word.
     */
    fun tokenize(text: String): List<String> {
        val tokens = mutableListOf<String>()
        var current = StringBuilder()
        var currentRun: Run? = null
        for (character in text) {
            val run = when {
                character.isLetterOrDigit() || character == '_' -> Run.Word
                character.isWhitespace() -> Run.Space
                else -> Run.Other
            }
            if (run != currentRun && current.isNotEmpty()) {
                tokens += current.toString()
                current = StringBuilder()
            }
            current.append(character)
            currentRun = run
        }
        if (current.isNotEmpty()) tokens += current.toString()
        return tokens
    }

    private enum class Run { Word, Space, Other }

    private sealed interface Operation {
        data class Equal(val text: String) : Operation
        data class Removed(val text: String) : Operation
        data class Added(val text: String) : Operation
    }

    /** Longest-common-subsequence diff over tokens. Lines are capped at
     * [maxLineLength], so the table stays small. */
    private fun diff(old: List<String>, new: List<String>): List<Operation> {
        val rows = old.size
        val columns = new.size
        val table = IntArray((rows + 1) * (columns + 1))
        val stride = columns + 1
        if (rows > 0 && columns > 0) {
            // Suffix table: cell (row, column) is the LCS length of the tails.
            for (row in (rows - 1) downTo 0) {
                for (column in (columns - 1) downTo 0) {
                    table[row * stride + column] = if (old[row] == new[column]) {
                        table[(row + 1) * stride + column + 1] + 1
                    } else {
                        maxOf(
                            table[(row + 1) * stride + column],
                            table[row * stride + column + 1],
                        )
                    }
                }
            }
        }

        val operations = mutableListOf<Operation>()
        var row = 0
        var column = 0
        while (row < rows && column < columns) {
            if (old[row] == new[column]) {
                operations += Operation.Equal(old[row])
                row++
                column++
            } else if (table[(row + 1) * stride + column] >= table[row * stride + column + 1]) {
                operations += Operation.Removed(old[row])
                row++
            } else {
                operations += Operation.Added(new[column])
                column++
            }
        }
        while (row < rows) {
            operations += Operation.Removed(old[row])
            row++
        }
        while (column < columns) {
            operations += Operation.Added(new[column])
            column++
        }
        return operations
    }
}
