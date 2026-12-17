package com.uzairansar.hermex.ui.chat

/**
 * Reduces a reasoning block to the one-line preview its collapsed log row shows
 * (iOS `ReasoningSummaryFormatter.swift`): [summary] for a settled block, [latestThought] while
 * it streams. Pure so the selection and cut rules stay unit-testable.
 *
 * The character limits match iOS exactly: `characterLimit` 80, `scanLimit` 320 (4×) for the
 * settled read, `tailLimit` 2000 for the live read.
 */
object ReasoningSummaryFormatter {
    const val CHARACTER_LIMIT = 80
    const val SCAN_LIMIT = CHARACTER_LIMIT * 4
    const val TAIL_LIMIT = 2_000

    /** The settled preview: the block's beginning with common markdown stripped. */
    fun summary(text: String): String =
        oneLine(stripMarkup(text.take(SCAN_LIMIT)))

    /**
     * The live preview: the newest completed `**heading**` line, else the first sentence of the
     * newest paragraph, stripped and cut like [summary].
     */
    fun latestThought(text: String): String {
        val lines = completeTail(text).split('\n', ignoreCase = false)

        lines.asReversed().firstNotNullOfOrNull(::boldHeading)?.let { heading ->
            return oneLine(stripInlineMarkup(heading))
        }

        val paragraph = ArrayList<String>()
        for (line in lines.asReversed()) {
            if (line.all { it.isWhitespace() }) {
                if (paragraph.isEmpty()) continue
                break
            }
            paragraph.add(0, line)
        }
        val stripped = stripMarkup(paragraph.joinToString("\n")).trimStart()
        val end = sentenceEnd(stripped) ?: stripped.length
        return oneLine(stripped.substring(0, end))
    }

    /** The last [TAIL_LIMIT] characters, dropping a leading fragment the cut left behind. */
    private fun completeTail(text: String): String {
        if (text.length <= TAIL_LIMIT) return text
        val tail = text.substring(text.length - TAIL_LIMIT)
        if (text[text.length - TAIL_LIMIT - 1] == '\n') return tail
        val candidates = listOfNotNull(
            tail.indexOf('\n').takeIf { it >= 0 },
            sentenceEnd(tail),
        )
        val restart = candidates.firstOrNull { tail.substring(it).any { c -> !c.isWhitespace() } }
        return restart?.let { tail.substring(it) } ?: tail
    }

    /**
     * The text of a line that opens with a closed `**…**` span. Matched backtick code spans
     * are skipped before the closing `**` is looked for, so inline code such as
     * ``**Inspecting `**kwargs` handling**`` keeps its stars (iOS #1864).
     */
    private fun boldHeading(line: String): String? {
        val trimmed = line.trimStart()
        if (!trimmed.startsWith("**")) return null
        val content = trimmed.substring(2)
        val chars = content.toCharArray()
        var index = 0
        while (index + 1 < chars.size) {
            when {
                chars[index] == '`' -> {
                    var runEnd = index
                    while (runEnd < chars.size && chars[runEnd] == '`') runEnd++
                    val runLength = runEnd - index
                    val close = closingBackticks(chars, runEnd, runLength, chars.size)
                    index = close?.plus(runLength) ?: runEnd
                }
                chars[index] == '*' && chars[index + 1] == '*' ->
                    return if (index > 0) content.substring(0, index) else null
                else -> index++
            }
        }
        return null
    }

    /** The index just past the first sentence terminator (`.` `!` `?` only before whitespace). */
    private fun sentenceEnd(text: String): Int? {
        var index = 0
        while (index < text.length) {
            when (val c = text[index]) {
                '\u3002', '\uFF01', '\uFF1F' -> return index + 1
                '.', '!', '?' -> {
                    val next = index + 1
                    if (next == text.length || text[next].isWhitespace()) return next
                }
            }
            index++
        }
        return null
    }

    /** Drops each line's leading quote, heading and list markers, then its inline markup. */
    private fun stripMarkup(text: String): String =
        text.split('\n').joinToString("\n") { stripInlineMarkup(stripLeadingMarkers(it)) }

    private fun stripLeadingMarkers(line: String): String {
        var rest = line.trimStart()
        if (rest.startsWith("> ")) rest = rest.substring(2)

        val hashes = rest.takeWhile { it == '#' }.length
        if (hashes > 0 && rest.getOrNull(hashes) == ' ') return rest.substring(hashes + 1)
        if (rest.startsWith("- ") || rest.startsWith("* ") || rest.startsWith("+ ")) {
            return rest.substring(2)
        }
        val digits = rest.takeWhile { it in '0'..'9' }.length
        val afterDigits = rest.substring(digits)
        if (digits > 0 && (afterDigits.startsWith(". ") || afterDigits.startsWith(") "))) {
            return afterDigits.substring(2)
        }
        return rest
    }

    /** Removes backticks and `*` emphasis runs, and reduces `[label](url)` to its label. */
    private fun stripInlineMarkup(line: String): String {
        val chars = line.toCharArray()
        val result = StringBuilder()
        var linkTargetSkip: Pair<Int, Int>? = null
        var index = 0

        while (index < chars.size) {
            val skip = linkTargetSkip
            if (skip != null && index == skip.first) {
                index = skip.second
                linkTargetSkip = null
                continue
            }
            when (chars[index]) {
                '`' -> {
                    var runEnd = index
                    while (runEnd < chars.size && chars[runEnd] == '`') runEnd++
                    val runLength = runEnd - index
                    val spanLimit = skip?.first ?: chars.size
                    val close = closingBackticks(chars, runEnd, runLength, spanLimit)
                    if (close != null) {
                        result.append(chars, runEnd, close - runEnd)
                        index = close + runLength
                    } else {
                        index = runEnd
                    }
                }
                '*' -> {
                    var runEnd = index
                    while (runEnd < chars.size && chars[runEnd] == '*') runEnd++
                    val before = if (index > 0) chars[index - 1] else null
                    val after = if (runEnd < chars.size) chars[runEnd] else null
                    val isAsciiWord = { c: Char? ->
                        c != null && c.code < 128 && (c.isLetterOrDigit())
                    }
                    val literal = (before?.isWhitespace() == true && after?.isWhitespace() == true) ||
                        (isAsciiWord(before) && isAsciiWord(after))
                    if (literal) result.append(chars, index, runEnd - index)
                    index = runEnd
                }
                '[' -> {
                    val labelEnd = if (skip == null) chars.indexOf(']', index + 1) else -1
                    if (labelEnd > index && labelEnd + 1 < chars.size && chars[labelEnd + 1] == '(') {
                        val targetEnd = closingParenthesis(chars, labelEnd + 2)
                        if (targetEnd != null) linkTargetSkip = labelEnd to targetEnd + 1
                        else result.append('[')
                    } else {
                        result.append('[')
                    }
                    index++
                }
                else -> {
                    result.append(chars[index])
                    index++
                }
            }
        }
        return result.toString()
    }

    private fun CharArray.indexOf(target: Char, start: Int): Int {
        for (i in start until size) if (this[i] == target) return i
        return -1
    }

    /** The start of the next backtick run of exactly [length] before [limit]. */
    private fun closingBackticks(chars: CharArray, from: Int, length: Int, limit: Int): Int? {
        var index = from
        while (index < limit) {
            if (chars[index] != '`') {
                index++
                continue
            }
            var runEnd = index
            while (runEnd < limit && chars[runEnd] == '`') runEnd++
            if (runEnd - index == length) return index
            index = runEnd
        }
        return null
    }

    /** The `)` closing a link target past any balanced pairs inside it. */
    private fun closingParenthesis(chars: CharArray, start: Int): Int? {
        var depth = 0
        for (index in start until chars.size) {
            when (chars[index]) {
                '(' -> depth++
                ')' -> {
                    if (depth == 0) return index
                    depth--
                }
            }
        }
        return null
    }

    /** Newline runs collapse to a single space and anything past the limit is cut with `...`. */
    private fun oneLine(text: String): String {
        val result = StringBuilder()
        var count = 0
        var pendingSpace = false

        for (character in text) {
            if (character == '\n') {
                pendingSpace = result.isNotEmpty()
                continue
            }
            if (pendingSpace) {
                result.append(' ')
                count++
                pendingSpace = false
            }
            result.append(character)
            count++
            if (count > CHARACTER_LIMIT) {
                return result.substring(0, CHARACTER_LIMIT) + "..."
            }
        }
        return result.toString().trim()
    }
}
