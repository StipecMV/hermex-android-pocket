package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.ui.bots.BotMentions
import com.uzairansar.hermex.ui.bots.BotSummary
import java.util.Locale

/**
 * What a chip stands for. The kind picks the glyph and decides whether tapping the chip does
 * anything: a file opens on the source viewer; skills are inert; a bot mention names a roster
 * bot in a Bot Chat (iOS `ComposerChipKind.bot`).
 */
enum class ComposerChipKind {
    Skill,
    File,
    Bot,
}

/**
 * A skill or workspace-file reference in the draft that the composer draws as one atomic chip.
 *
 * `rangeStart`/`rangeEnd` and `source` are always in draft coordinates. The chip is a picture of
 * `source`, never a replacement for it, so what the server receives and what the draft store keeps
 * is exactly the text the user would have typed (`ComposerChipTokenizer.sourceText`).
 *
 * Android port of iOS `ComposerChipToken` (`HermesMobile/Features/Chat/ComposerChipToken.swift`,
 * v2.2.0, issue #338).
 */
data class ComposerChipToken(
    /** UTF-16 start offset of the reference inside the draft. */
    val rangeStart: Int,
    /** UTF-16 end offset (exclusive) of the reference inside the draft. */
    val rangeEnd: Int,
    /** The exact draft substring the chip stands for, `/` or `@` included. */
    val source: String,
    /** What the chip reads on screen: a skill's name, or a file's last path component. */
    val label: String,
    val kind: ComposerChipKind,
) {
    /** The workspace-relative path a file chip names, or `null` for a skill. */
    val filePath: String?
        get() = if (kind == ComposerChipKind.File) source.drop(1) else null
}

/**
 * The references a draft can draw as chips, in the shape the tokenizer needs.
 *
 * Built from the composer's skills and picked workspace files, and compared by value so the editor
 * redraws only when a reference changes.
 */
data class ComposerChipCatalog(
    /** Lowercased slug to chip label. */
    private val labelsBySlug: Map<String, String>,
    /** Workspace-relative paths, exactly as the server spells them. */
    private val filePaths: Set<String>,
    /** Friendly mention form (lowercased) to the roster bot it names (iOS `bots`). */
    val bots: Map<String, BotSummary> = emptyMap(),
) {
    /**
     * A slug that is also a built-in command is left out: `/model` is the command, whatever a
     * server happens to call its skills.
     */
    constructor(
        skills: List<SlashSkillSuggestion>,
        filePaths: Set<String> = emptySet(),
        bots: Map<String, BotSummary> = emptyMap(),
    ) : this(
        labelsBySlug = buildMap {
            for (skill in skills) {
                val slug = skill.slug.lowercase(Locale.ROOT)
                if (slug.isEmpty() || slug in SlashAutocompletePolicy.builtInNames) continue
                put(slug, skill.name)
            }
        },
        filePaths = filePaths,
        bots = bots,
    )

    val isEmpty: Boolean
        get() = labelsBySlug.isEmpty() && filePaths.isEmpty() && bots.isEmpty()

    fun labelForSlug(slug: String): String? = labelsBySlug[slug.lowercase(Locale.ROOT)]

    /**
     * Paths are compared exactly: the server's filesystem decides case, and a path the app has
     * never been handed is not a reference.
     */
    fun containsFile(path: String): Boolean = path in filePaths

    /** The same skills with [paths] as the files a chip may be drawn for. */
    fun withFilePaths(paths: Set<String>): ComposerChipCatalog =
        ComposerChipCatalog(labelsBySlug = labelsBySlug, filePaths = paths, bots = bots)

    companion object {
        val empty = ComposerChipCatalog(emptyMap(), emptySet())
    }
}

/**
 * Finds the references in a draft. Pure: the same draft and catalog always produce the same chips,
 * which is what lets a pasted or restored draft come back with its chips intact without storing
 * anything beside the text.
 */
object ComposerChipTokenizer {
    /**
     * Every reference in [draft] worth drawing as a chip.
     *
     * A reference is a `/` or `@` that starts the draft or follows whitespace, a name the catalog
     * knows, and whitespace after it. A skill's name runs to the end of its slug; a file's path
     * runs to the next whitespace, because a path is one unbroken word. The trailing whitespace is
     * what says the user is done typing, so a half-typed `/ask-ma` or `@src/Cha` stays ordinary
     * editable text. [preservingTrailing] keeps a chip at the very end of the draft drawn after
     * its trailing space is deleted, so backspacing the space a completion added does not flicker
     * the chip back into text.
     *
     * [isComplete] says the text is finished rather than being typed, which is what a sent message
     * is: a reference that ends the message is a whole reference, so the transcript draws the chip
     * the composer was still waiting for a space to confirm.
     */
    fun tokens(
        inDraft: String,
        catalog: ComposerChipCatalog,
        preservingTrailing: List<ComposerChipToken> = emptyList(),
        isComplete: Boolean = false,
    ): List<ComposerChipToken> {
        if (catalog.isEmpty) return emptyList()

        val tokens = mutableListOf<ComposerChipToken>()
        var index = 0

        while (index < inDraft.length) {
            val marker = inDraft[index]
            if (
                (marker != '/' && marker != '@') ||
                !(index == 0 || isWhitespaceOrNewline(inDraft[index - 1]))
            ) {
                index += 1
                continue
            }

            var end = index + 1
            while (end < inDraft.length && isBodyUnit(inDraft[end], marker)) {
                end += 1
            }

            if (end <= index + 1) {
                index += 1
                continue
            }

            val start = index
            val source = inDraft.substring(start, end)
            index = end

            val body = source.drop(1)
            val kind: ComposerChipKind
            val label: String
            if (marker == '/') {
                val skillLabel = catalog.labelForSlug(body) ?: continue
                kind = ComposerChipKind.Skill
                label = skillLabel
            } else {
                if (!catalog.containsFile(body)) continue
                kind = ComposerChipKind.File
                label = body.split('/').lastOrNull() ?: body
            }

            val isClosed = end < inDraft.length && isWhitespaceOrNewline(inDraft[end])
            val isPreservedTail = end == inDraft.length &&
                (
                    isComplete || preservingTrailing.any { token ->
                        token.rangeStart == start && token.rangeEnd == end && token.source == source
                    }
                )
            if (!isClosed && !isPreservedTail) continue

            tokens.add(
                ComposerChipToken(
                    rangeStart = start,
                    rangeEnd = end,
                    source = source,
                    label = label,
                    kind = kind,
                ),
            )
        }

        if (catalog.bots.isNotEmpty()) {
            for ((range, form) in BotMentions.proseMentions(inDraft)) {
                val bot = catalog.bots[form] ?: continue
                val start = range.first
                val end = range.last + 1
                val source = inDraft.substring(start, end)
                val isClosed = end < inDraft.length && isWhitespaceOrNewline(inDraft[end])
                val isPreservedTail = end == inDraft.length &&
                    (
                        isComplete || preservingTrailing.any { token ->
                            token.rangeStart == start && token.rangeEnd == end && token.source == source
                        }
                    )
                if (!isClosed && !isPreservedTail) continue
                if (tokens.any { it.rangeStart < end && it.rangeEnd > start }) continue
                tokens.add(
                    ComposerChipToken(
                        rangeStart = start,
                        rangeEnd = end,
                        source = source,
                        label = bot.name,
                        kind = ComposerChipKind.Bot,
                    ),
                )
            }
            tokens.sortBy { it.rangeStart }
        }
        return tokens
    }

    /**
     * [draft] with every chip reference replaced by the chip's label, which is what accessibility
     * should read: the editor's chips carry the same label, so both composer states are heard the
     * same way.
     */
    fun spokenText(inDraft: String, tokens: List<ComposerChipToken>): String =
        replaceTokens(inDraft, tokens) { token -> token.label }

    /**
     * The prompt text a draft with chips stands for: the exact draft, with each chip contributing
     * its own `source`. This is iOS `NSAttributedString.composerSourceText` (the chip is a picture
     * of `source`, never a replacement): sending, saving and copying never see the rendered label.
     */
    fun sourceText(inDraft: String, tokens: List<ComposerChipToken>): String =
        replaceTokens(inDraft, tokens) { token -> token.source }

    private inline fun replaceTokens(
        inDraft: String,
        tokens: List<ComposerChipToken>,
        replacement: (ComposerChipToken) -> String,
    ): String {
        if (tokens.isEmpty()) return inDraft

        val spoken = StringBuilder(inDraft.length)
        var cursor = 0

        for (token in tokens) {
            if (token.rangeStart < cursor) continue
            if (token.rangeStart > cursor) {
                spoken.append(inDraft, cursor, token.rangeStart)
            }
            spoken.append(replacement(token))
            cursor = token.rangeEnd
        }

        if (cursor < inDraft.length) {
            spoken.append(inDraft, cursor, inDraft.length)
        }

        return spoken.toString()
    }

    /**
     * Every `@…` run in [text] that could name a workspace file, in the order they appear and
     * without repeats.
     *
     * Deliberately the same scan the tokenizer uses — an `@` that starts the text or follows
     * whitespace, running to the next whitespace — and deliberately without a "looks like a
     * filename" heuristic. Whether a candidate is a file is the server's answer to give, and
     * guessing here would mean a real reference silently failing to draw.
     *
     * [isComplete] carries the tokenizer's meaning: without it a reference that ends the text is
     * still being typed, so `@sr` on the way to `@src/x.swift` is not offered as something to look
     * up.
     */
    fun fileReferenceCandidates(inText: String, isComplete: Boolean = false): List<String> {
        val candidates = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        var index = 0

        while (index < inText.length) {
            if (
                inText[index] != '@' ||
                !(index == 0 || isWhitespaceOrNewline(inText[index - 1]))
            ) {
                index += 1
                continue
            }

            var end = index + 1
            while (end < inText.length && isBodyUnit(inText[end], '@')) {
                end += 1
            }

            val path = inText.substring(index + 1, end)
            val isClosed = end < inText.length || isComplete
            index = end

            if (!isClosed || path.isEmpty() || !seen.add(path)) continue
            candidates.add(path)
        }

        return candidates
    }

    /**
     * Whether [draft] holds anything that could become a chip once the skill list or the session's
     * picked files arrive.
     */
    fun mayContainReference(draft: String): Boolean {
        var index = 0
        while (index < draft.length - 1) {
            val marker = draft[index]
            if (
                (marker == '/' || marker == '@') &&
                (index == 0 || isWhitespaceOrNewline(draft[index - 1])) &&
                isBodyUnit(draft[index + 1], marker)
            ) {
                return true
            }
            index += 1
        }
        return false
    }

    /**
     * Whether [unit] continues a reference opened by [marker].
     *
     * A file path is any run of non-whitespace, since `/`, `.`, and `-` are all ordinary path
     * characters. A skill slug is narrower: `SlashSkillFormatter` only ever emits lowercase
     * letters, digits, and hyphens, and the rest are accepted so a hand-typed `/Ask_Matt` is
     * scanned as one word and rejected by the catalog rather than cut in half.
     */
    private fun isBodyUnit(unit: Char, marker: Char): Boolean {
        if (marker != '/') return !isWhitespaceOrNewline(unit)
        return unit.isLetterOrDigit() || unit == '-' || unit == '_'
    }

    private fun isWhitespaceOrNewline(unit: Char): Boolean = unit.isWhitespace()
}
