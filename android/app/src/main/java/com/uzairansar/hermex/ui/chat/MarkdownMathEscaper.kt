package com.uzairansar.hermex.ui.chat

/**
 * Android renders maths with Markwon's `JLatexMathPlugin` (`inlinesEnabled`), so every
 * pair of `$` on a line becomes an inline-math span. Two prices in one sentence therefore
 * turned the prose between them into TeX (iOS c6cb3a95 / #1337, 28895f2d / #1541).
 *
 * This pass escapes the `$` characters that cannot be maths before Markwon sees the text:
 *
 *  - an opener must be followed by a non-space, non-digit character;
 *  - a closer must be preceded by a non-space character;
 *  - the span body must look like maths (a command, script, brace or operator);
 *  - an opener without a closer ends the scan instead of pairing with a later `$`;
 *  - code spans and fenced blocks are never touched.
 *
 * Escaping is done here rather than inside the renderer because Markwon's LaTeX plugin has
 * no notion of currency; `\$` renders as a literal `$` through the inline parser.
 */
object MarkdownMathEscaper {
    private const val ESCAPED = '\\'

    /**
     * iOS keeps its segmented layout in a bounded `NSCache` (`MarkdownMathLayoutCache`,
     * 240 entries, nothing above 100 000 characters) because a settled reply is re-laid
     * out for every transcript pass (iOS b3395ace / #1628). The same bound is ported here:
     * a settled reply's escape pass is memoised, streaming text (which changes per token)
     * only ever hits the old entry for as long as its text is unchanged.
     */
    internal const val MAX_CACHED_CHARACTER_COUNT = 100_000
    internal const val MAX_CACHED_ENTRIES = 240

    private val escapeCache = object : LinkedHashMap<String, String>(MAX_CACHED_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > MAX_CACHED_ENTRIES
    }

    fun escapeCurrencyDollars(markdown: String): String {
        if (!markdown.contains('$')) return markdown
        if (markdown.length > MAX_CACHED_CHARACTER_COUNT) return escapeCurrencyDollarsUncached(markdown)
        synchronized(escapeCache) { escapeCache[markdown] }?.let { return it }
        val escaped = escapeCurrencyDollarsUncached(markdown)
        synchronized(escapeCache) { escapeCache[markdown] = escaped }
        return escaped
    }

    /** The escape pass without the memo — what a body over [MAX_CACHED_CHARACTER_COUNT] always runs. */
    internal fun escapeCurrencyDollarsUncached(markdown: String): String {
        if (!markdown.contains('$')) return markdown
        val characters = markdown.toCharArray()
        val protected = protectedMask(characters)
        val out = StringBuilder(characters.size + 8)
        var index = 0

        while (index < characters.size) {
            val character = characters[index]
            val alreadyEscaped = index > 0 && characters[index - 1] == ESCAPED
            if (character != '$' || protected[index] || alreadyEscaped) {
                out.append(character)
                index += 1
                continue
            }

            // Display maths: keep `$$ … $$` untouched when it closes.
            if (index + 1 < characters.size && characters[index + 1] == '$' && !protected[index + 1]) {
                val close = findDisplayClose(characters, protected, index + 2)
                if (close != null) {
                    out.append("$$").append(characters, index + 2, close - (index + 2)).append("$$")
                    index = close + 2
                    continue
                }
                out.append(ESCAPED).append('$')
                index += 1
                continue
            }

            val close = findInlineClose(characters, protected, index + 1)
            val body = close?.let { String(characters, index + 1, it - (index + 1)) }
            if (close != null && body != null && looksLikeMath(body)) {
                out.append('$').append(body).append('$')
                index = close + 1
                continue
            }

            out.append(ESCAPED).append('$')
            index += 1
        }

        return out.toString()
    }

    /** True when the text could contain maths at all — the guard iOS uses to skip the scan. */
    fun mayContainMath(markdown: String): Boolean =
        markdown.any { it == '$' || it == '\\' }

    private fun findDisplayClose(characters: CharArray, protected: BooleanArray, from: Int): Int? {
        var index = from
        while (index + 1 < characters.size) {
            if (!protected[index] && characters[index] == '$' && characters[index + 1] == '$') return index
            index += 1
        }
        return null
    }

    private fun findInlineClose(characters: CharArray, protected: BooleanArray, from: Int): Int? {
        if (from >= characters.size) return null
        val openerNeighbour = characters[from]
        if (openerNeighbour.isWhitespace() || openerNeighbour.isDigit()) return null
        var index = from + 1
        while (index < characters.size) {
            if (!protected[index] && characters[index] == '$') {
                val before = characters[index - 1]
                return if (before.isWhitespace()) null else index
            }
            index += 1
        }
        return null
    }

    private fun looksLikeMath(body: String): Boolean {
        if (body.isBlank()) return false
        return body.any { it == '\\' || it == '^' || it == '_' || it == '{' || it == '}' || it == '=' }
    }

    /**
     * Marks characters inside `code spans` and ```fenced blocks``` so their `$` is never escaped.
     */
    private fun protectedMask(characters: CharArray): BooleanArray {
        val mask = BooleanArray(characters.size)
        var index = 0
        var fence: String? = null

        while (index < characters.size) {
            if (fence != null) {
                if (characters.startsWith(fence, index)) {
                    for (offset in fence.indices) mask[index + offset] = true
                    index += fence.length
                    fence = null
                } else {
                    mask[index] = true
                    index += 1
                }
                continue
            }

            if (characters.startsWith("```", index)) {
                fence = "```"
                for (offset in 0 until 3) mask[index + offset] = true
                index += 3
                continue
            }

            if (characters[index] == '`') {
                val close = characters.indexOf('`', index + 1)
                if (close != -1) {
                    for (position in index..close) mask[position] = true
                    index = close + 1
                    continue
                }
            }

            index += 1
        }
        return mask
    }

    private fun CharArray.startsWith(prefix: String, offset: Int): Boolean {
        if (offset + prefix.length > size) return false
        for (position in prefix.indices) {
            if (this[offset + position] != prefix[position]) return false
        }
        return true
    }

    private fun CharArray.indexOf(target: Char, from: Int): Int {
        var index = from
        while (index < size) {
            if (this[index] == target) return index
            index += 1
        }
        return -1
    }
}
