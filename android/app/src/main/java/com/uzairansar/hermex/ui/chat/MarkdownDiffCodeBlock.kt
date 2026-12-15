package com.uzairansar.hermex.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.uzairansar.hermex.ui.localization.localizedPluralString
import com.uzairansar.hermex.ui.localization.localizedString
import java.util.Locale
import kotlin.math.max

/**
 * The ```diff and ```patch fence renderer, ported 1:1 from iOS `MarkdownDiffCodeBlock.swift`
 * (`7bd1c796`, #793).
 *
 * A settled diff fence is classified line by line: counted `@@ -a,b +c,d @@` hunks bound their
 * lines so a counted `--- x` / `+++ y` line is a change, and git's metadata lines read as file
 * headers. Nothing here touches the highlighter, and a fence that is still streaming, of another
 * language, empty or past the size guards renders as plain code exactly as before.
 */

/** What one line of a diff fence is to the reader. */
internal enum class MarkdownDiffLineKind {
    /** A `+` line. */
    Added,

    /** A `-` line. */
    Removed,

    /** A context line, or anything that is not a count or a header. */
    Context,

    /** A `@@ … @@` header that counts its lines. */
    Hunk,

    /** A `diff `, `index `, `--- `, `+++ `, … header. */
    FileHeader,

    /** A `\ No newline at end of file` note. */
    Note,
}

/** One line of a diff fence, keyed by its index so the list identity survives a re-parse. */
internal data class MarkdownDiffLine(
    val id: Int,
    val kind: MarkdownDiffLineKind,
    val text: String,
)

/** A settled diff fence: every line classified, plus the header's added and removed counts. */
internal data class MarkdownDiffDocument(
    val lines: List<MarkdownDiffLine>,
    val additions: Int,
    val deletions: Int,
) {
    /** Whether the block is long enough to collapse to the first [MarkdownDiffFormatter.COLLAPSED_LINE_LIMIT] lines. */
    val isCollapsible: Boolean
        get() = lines.size > MarkdownDiffFormatter.COLLAPSED_LINE_LIMIT

    /** The rows to draw: every line when expanded or short, otherwise the first `COLLAPSED_LINE_LIMIT`. */
    fun visibleLines(showingAll: Boolean): List<MarkdownDiffLine> =
        if (isCollapsible && !showingAll) lines.take(MarkdownDiffFormatter.COLLAPSED_LINE_LIMIT) else lines
}

internal object MarkdownDiffFormatter {
    /** A settled diff block shows this many lines until the reader expands it. */
    const val COLLAPSED_LINE_LIMIT = 80

    /** Highlighter size guards (`MarkdownHighlightPolicy`): characters, lines, line length. */
    const val MAX_CHARACTERS = 80_000
    const val MAX_LINES = 2_000
    const val MAX_LINE_LENGTH = 4_000

    private val LANGUAGES = setOf("diff", "patch")

    /** Lines outside a counted hunk that describe a file rather than change it. */
    private val FILE_HEADER_PREFIXES = listOf(
        "diff ",
        "index ",
        "--- ",
        "+++ ",
        "new file mode",
        "deleted file mode",
        "old mode",
        "new mode",
        "rename from",
        "rename to",
        "similarity index",
        "dissimilarity index",
        "copy from",
        "copy to",
    )

    /** First token of the fence language, lowercased; nil when there is none. */
    fun normalizedLanguage(language: String?): String? {
        val token = language?.trim()?.split(WHITESPACE)?.firstOrNull()?.trim()?.lowercase(Locale.ROOT)
        return token?.takeIf { it.isNotEmpty() }
    }

    /** Whether a fence language is diff or patch. Reads only the language, so it is a cheap gate. */
    fun isDiffLanguage(language: String?): Boolean = normalizedLanguage(language)?.let { it in LANGUAGES } ?: false

    /**
     * The styled document for a code fence, or nil when the fence renders as plain code: it is
     * still streaming, is not diff or patch, is empty, or is past the highlighter's size guards.
     */
    fun document(code: String, language: String?, isStreaming: Boolean): MarkdownDiffDocument? {
        if (isStreaming) return null
        val normalized = normalizedLanguage(language) ?: return null
        if (normalized !in LANGUAGES) return null
        if (!fitsSizeGuards(code)) return null
        return parse(code)
    }

    /** Whether diff source is non-empty and within the highlighter's size guards. */
    fun fitsSizeGuards(code: String): Boolean {
        if (code.isEmpty()) return false
        if (code.length > MAX_CHARACTERS) return false
        if (lineCount(code, stoppingAfter = MAX_LINES) > MAX_LINES) return false
        if (containsLineLongerThan(MAX_LINE_LENGTH, code)) return false
        return true
    }

    /**
     * Classifies every line. An `@@ -a,b +c,d @@` header opens a hunk whose counts bound it, so a
     * counted `--- x` or `+++ y` line is a change, and the next file's `---`/`+++` lines are
     * headers once the counts run out. Outside a counted hunk (before the first `@@`, after a bare
     * `@@`, or past the counts), prefix rules apply with `--- `/`+++ ` and git's metadata lines
     * read as file headers.
     */
    fun parse(code: String): MarkdownDiffDocument {
        val lines = mutableListOf<MarkdownDiffLine>()
        var additions = 0
        var deletions = 0
        // Old and new lines left in the current counted hunk; nil outside one.
        var remaining: Pair<Long, Long>? = null

        rawLines(code).forEachIndexed { index, text ->
            val kind: MarkdownDiffLineKind
            if (text.startsWith("@@")) {
                kind = MarkdownDiffLineKind.Hunk
                // Compared, never summed: a header like `-1,9223372036854775807` must not overflow.
                val counts = hunkCounts(text)
                remaining = if (counts != null && (counts.first > 0L || counts.second > 0L)) counts else null
            } else {
                val counts = remaining
                val counted = if (counts != null) countedKind(text) else null
                if (counts != null && counted != null) {
                    kind = counted
                    var old = counts.first
                    var new = counts.second
                    when (counted) {
                        MarkdownDiffLineKind.Added -> new -= 1
                        MarkdownDiffLineKind.Removed -> old -= 1
                        MarkdownDiffLineKind.Context -> {
                            old -= 1
                            new -= 1
                        }
                        else -> Unit
                    }
                    remaining = if (old <= 0L && new <= 0L) null else old to new
                } else {
                    remaining = null
                    kind = uncountedKind(text)
                }
            }

            when (kind) {
                MarkdownDiffLineKind.Added -> additions += 1
                MarkdownDiffLineKind.Removed -> deletions += 1
                else -> Unit
            }
            lines += MarkdownDiffLine(id = index, kind = kind, text = text)
        }

        return MarkdownDiffDocument(lines = lines, additions = additions, deletions = deletions)
    }

    /**
     * Inside a counted hunk the first character alone decides; nil for a line that cannot belong
     * to a hunk, which ends it. An empty line is context whose space was trimmed.
     */
    private fun countedKind(line: String): MarkdownDiffLineKind? = when (line.firstOrNull()) {
        '+' -> MarkdownDiffLineKind.Added
        '-' -> MarkdownDiffLineKind.Removed
        ' ', null -> MarkdownDiffLineKind.Context
        '\\' -> MarkdownDiffLineKind.Note
        else -> null
    }

    private fun uncountedKind(line: String): MarkdownDiffLineKind {
        if (FILE_HEADER_PREFIXES.any { line.startsWith(it) }) return MarkdownDiffLineKind.FileHeader
        return when (line.firstOrNull()) {
            '+' -> MarkdownDiffLineKind.Added
            '-' -> MarkdownDiffLineKind.Removed
            '\\' -> MarkdownDiffLineKind.Note
            else -> MarkdownDiffLineKind.Context
        }
    }

    /**
     * The old and new line counts of `@@ -a[,b] +c[,d] @@`, where an omitted count means 1. Nil
     * for a bare `@@` or any header that does not parse.
     *
     * Mirrors `Scanner`'s default skip set (whitespace) before each token, and never sums, so a
     * maximal count only bounds its hunk.
     */
    private fun hunkCounts(line: String): Pair<Long, Long>? {
        var index = 0
        fun skipWhitespace() {
            while (index < line.length && line[index].isWhitespace()) index += 1
        }

        fun scan(text: String): Boolean {
            skipWhitespace()
            if (!line.startsWith(text, index)) return false
            index += text.length
            return true
        }

        fun scanInt(): Long? {
            skipWhitespace()
            val start = index
            if (index < line.length && (line[index] == '+' || line[index] == '-')) index += 1
            val digitsStart = index
            while (index < line.length && line[index].isDigit()) index += 1
            if (index == digitsStart) {
                index = start
                return null
            }
            val parsed = line.substring(start, index).toLongOrNull()
            if (parsed == null) {
                index = start
                return null
            }
            return parsed
        }

        if (!scan("@@")) return null
        if (!scan("-")) return null
        if (scanInt() == null) return null
        val old = if (scan(",")) scanInt() ?: return null else 1L
        if (!scan("+")) return null
        if (scanInt() == null) return null
        val new = if (scan(",")) scanInt() ?: return null else 1L
        if (!scan("@@")) return null
        return max(old, 0L) to max(new, 0L)
    }

    /** The source split into lines, CRLF/CR and the Unicode separators normalized to `\n`. */
    fun rawLines(code: String): List<String> {
        val normalized = code
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace("\u2028", "\n")
            .replace("\u2029", "\n")
        return normalized.split('\n')
    }

    /** Lines in `text`, or a value past `stoppingAfter` as soon as the count passes it. */
    fun lineCount(text: String, stoppingAfter: Int? = null): Int {
        if (text.isEmpty()) return 0
        var count = 1
        var index = 0
        while (index < text.length) {
            val character = text[index]
            if (isLineSeparator(character)) {
                count += 1
                if (stoppingAfter != null && count > stoppingAfter) return count
                index = if (character == '\r' && index + 1 < text.length && text[index + 1] == '\n') index + 2 else index + 1
            } else {
                index += 1
            }
        }
        return count
    }

    /** Whether any line in `text` is longer than `maxLength`. */
    fun containsLineLongerThan(maxLength: Int, text: String): Boolean {
        if (maxLength < 0) return true
        var currentLength = 0
        var index = 0
        while (index < text.length) {
            val character = text[index]
            if (isLineSeparator(character)) {
                currentLength = 0
                index = if (character == '\r' && index + 1 < text.length && text[index + 1] == '\n') index + 2 else index + 1
            } else {
                currentLength += 1
                if (currentLength > maxLength) return true
                index += 1
            }
        }
        return false
    }

    private fun isLineSeparator(character: Char): Boolean =
        character == '\n' || character == '\r' || character == '\u2028' || character == '\u2029'

    private val WHITESPACE = Regex("\\s+")
}

/** Whether the rows draw muted (headers and notes) or primary (changes and context). */
internal val MarkdownDiffLineKind.isMuted: Boolean
    get() = this == MarkdownDiffLineKind.Hunk || this == MarkdownDiffLineKind.FileHeader || this == MarkdownDiffLineKind.Note

/**
 * The header counts beside the fence language: "+7" and "−4", monospaced, as in the review sheet.
 */
@Composable
internal fun DiffCountsLabel(
    additions: Int,
    deletions: Int?,
    modifier: Modifier = Modifier,
) {
    val style = MaterialTheme.typography.labelSmall.copy(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
    )
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "+$additions",
            style = style,
            color = Color(0xFF34C759),
            maxLines = 1,
        )
        if (deletions != null) {
            Text(
                text = "\u2212$deletions",
                style = style,
                color = Color(0xFFFF3B30),
                maxLines = 1,
            )
        }
    }
}

/**
 * A settled diff fence's body: tinted rows, capped at [MarkdownDiffFormatter.COLLAPSED_LINE_LIMIT]
 * lines behind a full-width Show all row. Copy still copies the whole source ([ChatCodeBlock] keeps
 * the fence text).
 */
@Composable
internal fun ChatDiffBody(
    diff: MarkdownDiffDocument,
    wraps: Boolean,
    modifier: Modifier = Modifier,
) {
    var showsAll by remember(diff) { mutableStateOf(false) }
    val lines = diff.visibleLines(showingAll = showsAll)
    val chevron = if (showsAll) "\u2303" else "\u2304"
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = if (diff.isCollapsible) 0.dp else 16.dp),
    ) {
        SelectionContainer {
            if (wraps) {
                Column(Modifier.fillMaxWidth()) {
                    lines.forEach { DiffLineRow(line = it, wraps = true) }
                }
            } else {
                val scrollState = rememberScrollState()
                Row(Modifier.horizontalScroll(scrollState)) {
                    Column {
                        lines.forEach { DiffLineRow(line = it, wraps = false) }
                    }
                }
            }
        }
        if (diff.isCollapsible) {
            HorizontalDivider()
            TextButton(
                onClick = { showsAll = !showsAll },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp),
            ) {
                Text(
                    text = if (showsAll) {
                        localizedPluralString("Show first %lld lines", MarkdownDiffFormatter.COLLAPSED_LINE_LIMIT)
                    } else {
                        localizedPluralString("Show all %lld lines", diff.lines.size)
                    },
                )
                Text(text = chevron, modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}

@Composable
private fun DiffLineRow(
    line: MarkdownDiffLine,
    wraps: Boolean,
) {
    val background = when (line.kind) {
        MarkdownDiffLineKind.Added -> Color(0xFF34C759).copy(alpha = 0.14f)
        MarkdownDiffLineKind.Removed -> Color(0xFFFF3B30).copy(alpha = 0.14f)
        MarkdownDiffLineKind.Hunk -> MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
        else -> Color.Transparent
    }
    val description = diffLineAccessibilityLabel(line)
    Text(
        text = line.text.ifEmpty { " " },
        modifier = Modifier
            .then(if (wraps) Modifier.fillMaxWidth() else Modifier)
            .background(background)
            .semantics { contentDescription = description }
            .padding(horizontal = 14.dp, vertical = 1.5.dp),
        style = MaterialTheme.typography.bodySmall.copy(
            fontFamily = FontFamily.Monospace,
            lineHeight = 18.sp,
        ),
        color = if (line.kind.isMuted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        softWrap = wraps,
    )
}

/** "added, <text>" / "removed, <text>" without the prefix, like the review sheet's rows. */
@Composable
private fun diffLineAccessibilityLabel(line: MarkdownDiffLine): String {
    val change = when (line.kind) {
        MarkdownDiffLineKind.Added -> localizedString("added")
        MarkdownDiffLineKind.Removed -> localizedString("removed")
        else -> return if (line.text.isEmpty()) localizedString("blank") else line.text
    }
    val dropped = line.text.drop(1)
    val content = if (dropped.isEmpty()) localizedString("blank") else dropped
    return "$change, $content"
}
