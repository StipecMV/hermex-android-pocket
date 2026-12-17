package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ToolCall
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Ported 1:1 from iOS `ToolCallDiff.swift` (v2.2.0).
 *
 * A file edit's change, resolved from an edit-type tool call so its log row can show
 * "+N −M" and its opened body can draw the red and green diff rows. Pure: [resolve] reads
 * only the call, and parsed documents are cached by source text, so rebuilding rows on
 * every body pass never re-parses a diff.
 */
internal data class ToolCallDiff(
    val document: MarkdownDiffDocument,
    val source: Source,
    /** The server cut part of the source off, so the diff is partial. */
    val isTruncated: Boolean,
    /** The collapsed row's "+N −M"; null when the diff would undercount the edit. */
    val counts: Counts?,
    /** Argument keys the diff stands in for in the opened body. */
    val consumedArgumentKeys: Set<String>,
    /** Whether the opened body drops the Result section. */
    val hidesResult: Boolean,
) {
    /** Where the diff text came from, in the order [resolve] tries them. */
    enum class Source {
        /** The result envelope's `diff` (hermes-agent `patch`): the real change, with context lines. */
        RESULT_DIFF,

        /** A result that is itself a unified diff (MCP editors). */
        RESULT_TEXT,

        /** An args `patch` or `diff` string. */
        ARGUMENT_PATCH,

        /** Args `old_string`/`new_string` as removed and added lines. */
        ARGUMENT_REPLACEMENT,

        /** Args `content` (`write_file`) as added lines. The old file is never sent. */
        ARGUMENT_CONTENT,
    }

    data class Counts(
        val additions: Int,
        /** `null` when the source cannot know them (written content). */
        val deletions: Int?,
    )

    companion object {

        /** The webui's result snippet cap (`_TOOL_RESULT_SNIPPET_MAX`). A cut result has no marker. */
        private const val SNIPPET_LIMIT = 4_000

        /** The webui cuts content arguments at the snippet cap and appends this. */
        private const val ARGUMENT_CUT_MARKER = "..."

        /** Appended when a paginated session load clips a `role: tool` message. */
        private const val PAGINATED_NOTICE = "\n\n[Tool output truncated in paginated session response;"

        /** Argument keys that describe the change itself rather than where it went. */
        private val CHANGE_ARGUMENT_KEYS = listOf("patch", "diff", "old_string", "new_string", "content")

        private val WRITE_ERROR_LEAD = Regex(
            "^(?:" + listOf(
                "could not find",
                """found \d+ (?:approximate )?matches""",
                "old_string is (?:empty|only whitespace)",
                "no edit was applied",
                "escape-drift detected",
                "failed to",
                "refusing to (?:write|overwrite)",
                "post-write verification failed",
                "(?:write|delete|move) denied:",
                "path required",
                "old_string and new_string required",
                "patch content required",
                "unknown mode:",
                "error:",
            ).joinToString("|") + ")",
            RegexOption.IGNORE_CASE,
        )

        /**
         * The diff for a `.write` row (names containing `write`, `patch` or `edit`), or null
         * when the call is not an edit, failed, or carries nothing to diff.
         */
        fun resolve(toolCall: ToolCall): ToolCallDiff? {
            if (ToolCallSummaryFormatter.kind(toolCall.name ?: toolCall.function?.name) !=
                ToolCallSummaryFormatter.Kind.WRITE || toolCall.isError == true
            ) {
                return null
            }

            val result = ResultReading(toolCall.preview)
            if (result.reportsNoChange) return null
            val args = toolCall.args ?: emptyMap()

            val candidates = mutableListOf<() -> Candidate?>(
                { result.envelopeDiff?.let { Candidate(Source.RESULT_DIFF, it, isTruncated = false) } },
                { result.plainDiff?.let { Candidate(Source.RESULT_TEXT, it, isTruncated = result.isCutOff) } },
            )
            if (result.allowsArgumentDiff) {
                candidates += listOf(
                    { patchCandidate(args) },
                    { replacementCandidate(args) },
                    { contentCandidate(args) },
                )
            }

            var partial: Candidate? = null
            for (makeCandidate in candidates) {
                val candidate = makeCandidate() ?: continue
                if (!candidate.isTruncated) {
                    return diff(candidate, args, result.isCutOff)
                }
                if (partial == null) partial = candidate
            }
            return partial?.let { diff(it, args, result.isCutOff) }
        }

        /**
         * Whether a write's result says its args did not land: an envelope reporting an error,
         * failure, or no-op, or a plain-text result that reads as an error.
         */
        fun resultReportsNoChange(toolCall: ToolCall): Boolean =
            ResultReading(toolCall.preview).reportsNoChange

        private data class Candidate(
            val source: Source,
            val text: String,
            val isTruncated: Boolean,
            /** The argument keys it was built from; null for a result source. */
            val consumedKeys: Set<String>? = null,
            /** A synthetic header line that only keeps the parser counting. */
            val hasSyntheticHeader: Boolean = false,
            /** False when the text shows less than the edit changed, though none of it was cut. */
            val hasExactCounts: Boolean = true,
        )

        /**
         * What the result preview says about the edit, across the webui snippet, the paginated
         * message fallback, and the gateway's re-encoded result.
         */
        private class ResultReading(preview: String?) {
            var envelopeDiff: String? = null
            var plainDiff: String? = null
            var isCutOff: Boolean = false
            var reportsNoChange: Boolean = false
            var allowsArgumentDiff: Boolean = true

            init {
                if (preview != null && preview.trim().isNotEmpty()) {
                    parse(preview)
                }
            }

            private fun parse(preview: String) {
                val noticeIndex = preview.indexOf(PAGINATED_NOTICE)
                val parsed = if (noticeIndex < 0) ToolCallDisplayFormatter.parsedJSONValue(preview) else null
                val plainText: String? = when {
                    parsed is JsonObject -> {
                        read(parsed)
                        return
                    }
                    parsed != null && parsed.isJsonString() -> unescaped(parsed.jsonString())
                    parsed == null -> {
                        // Python slices by code point, so the cap is counted in scalars.
                        // Never unescaped: a cut JSON envelope would then read as a diff.
                        isCutOff = noticeIndex >= 0 || codePointCount(preview) == SNIPPET_LIMIT
                        if (noticeIndex >= 0) preview.substring(0, noticeIndex) else preview
                    }
                    else -> null
                }

                if (plainText != null) {
                    leadingEnvelope(plainText)?.let {
                        isCutOff = false
                        read(it)
                        return
                    }
                }

                if (plainText != null && looksLikeUnifiedDiff(plainText)) {
                    plainDiff = plainText
                } else if (plainText != null && looksLikeWriteError(plainText)) {
                    // An anchored write-error lead still reports no change when a long
                    // rejection was cut at the preview limit (#1865).
                    allowsArgumentDiff = false
                    reportsNoChange = true
                } else if (!isCutOff) {
                    // The webui unwraps a failed edit's `error` into plain text, so any
                    // other complete, non-envelope result means the args did not land.
                    allowsArgumentDiff = false
                }
            }

            private fun read(envelope: JsonObject) {
                // A failed or already-applied edit changed nothing, whatever the args asked for.
                reportsNoChange = hasValue(envelope["error"]) ||
                    envelope["success"]?.jsonBoolOrNull() == false ||
                    envelope["no_change"]?.jsonBoolOrNull() == true
                val diff = envelope["diff"]
                if (diff != null && diff.isJsonString()) {
                    val text = diff.jsonString()
                    if (text.trim().isNotEmpty()) envelopeDiff = unescaped(text)
                }
            }

            private fun leadingEnvelope(text: String): JsonObject? {
                val lineEnd = text.indexOf('\n')
                if (lineEnd < 0) return null
                return ToolCallDisplayFormatter.parsedJSONValue(text.substring(0, lineEnd)) as? JsonObject
            }

            private fun hasValue(value: JsonElement?): Boolean = when {
                value == null || value is JsonNull -> false
                value.isJsonString() -> value.jsonString().trim().isNotEmpty()
                else -> true
            }
        }

        private fun looksLikeWriteError(text: String): Boolean =
            WRITE_ERROR_LEAD.containsMatchIn(text.trim())

        private fun patchCandidate(args: Map<String, JsonElement>): Candidate? {
            for (key in listOf("patch", "diff")) {
                val value = args[key]?.takeIf { it.isJsonString() }?.jsonString() ?: continue
                if (value.trim().isEmpty()) continue
                return Candidate(
                    source = Source.ARGUMENT_PATCH,
                    text = strippingCutMarker(value),
                    isTruncated = isCutArgument(value),
                    consumedKeys = setOf(key),
                )
            }
            return null
        }

        /**
         * `-` lines from the old text and `+` lines from the new, behind a counted header so a
         * line like `-- note` reads as a removal, not a `--- ` file header.
         */
        private fun replacementCandidate(args: Map<String, JsonElement>): Candidate? {
            val old = string(args["old_string"])
            val new = string(args["new_string"])
            if (old == null && new == null) return null

            val removed = lines(old?.let { strippingCutMarker(it) } ?: "").map { "-$it" }
            val added = lines(new?.let { strippingCutMarker(it) } ?: "").map { "+$it" }
            if (removed.isEmpty() && added.isEmpty()) return null

            return Candidate(
                source = Source.ARGUMENT_REPLACEMENT,
                text = (listOf("@@ -1,${removed.size} +1,${added.size} @@") + removed + added)
                    .joinToString("\n"),
                isTruncated = old == null || new == null ||
                    old?.let { isCutArgument(it) } == true ||
                    new?.let { isCutArgument(it) } == true,
                consumedKeys = setOf("old_string", "new_string").filter { args[it] != null }.toSet(),
                hasSyntheticHeader = true,
                hasExactCounts = !replacesAll(args),
            )
        }

        /** The gateway sends `replace_all` as a bool; the webui stringifies it ("True"). */
        private fun replacesAll(args: Map<String, JsonElement>): Boolean =
            when (val value = args["replace_all"]) {
                null, is JsonNull -> false
                else -> value.jsonBoolOrNull() ?: (value.jsonStringOrNull()?.lowercase() == "true")
            }

        private fun contentCandidate(args: Map<String, JsonElement>): Candidate? {
            val content = string(args["content"]) ?: return null
            val added = lines(strippingCutMarker(content)).map { "+$it" }
            if (added.isEmpty()) return null
            return Candidate(
                source = Source.ARGUMENT_CONTENT,
                text = (listOf("@@ -1,0 +1,${added.size} @@") + added).joinToString("\n"),
                isTruncated = isCutArgument(content),
                consumedKeys = setOf("content"),
                hasSyntheticHeader = true,
            )
        }

        private fun diff(
            candidate: Candidate,
            args: Map<String, JsonElement>,
            resultIsCutOff: Boolean,
        ): ToolCallDiff? {
            val text = droppingFinalLineBreak(candidate.text)
            val parsed = document(text) ?: return null

            val usesResult = candidate.consumedKeys == null
            val document = if (candidate.hasSyntheticHeader) {
                MarkdownDiffDocument(
                    lines = parsed.lines.drop(1),
                    additions = parsed.additions,
                    deletions = parsed.deletions,
                )
            } else {
                parsed
            }
            val counts = if (candidate.isTruncated || !candidate.hasExactCounts) {
                null
            } else {
                Counts(
                    additions = document.additions,
                    deletions = if (candidate.source == Source.ARGUMENT_CONTENT) null else document.deletions,
                )
            }
            return ToolCallDiff(
                document = document,
                source = candidate.source,
                isTruncated = candidate.isTruncated,
                counts = counts,
                consumedArgumentKeys = candidate.consumedKeys
                    ?: CHANGE_ARGUMENT_KEYS.filter { string(args[it]) != null }.toSet(),
                hidesResult = usesResult || resultIsCutOff,
            )
        }

        /** Parsed once per source within the chat highlighter's size guards. */
        private fun document(text: String): MarkdownDiffDocument? {
            synchronized(cache) {
                cache[text]?.let { return it }
            }
            if (!MarkdownDiffFormatter.fitsSizeGuards(text)) return null
            val parsed = MarkdownDiffFormatter.parse(text)
            synchronized(cache) {
                cache[text] = parsed
            }
            return parsed
        }

        private val cache = object : LinkedHashMap<String, MarkdownDiffDocument>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MarkdownDiffDocument>?): Boolean =
                size > 128
        }

        /** Mirrors upstream `_cliLooksLikePatchDiff`. */
        private fun looksLikeUnifiedDiff(text: String): Boolean {
            var hasOldHeader = false
            var hasNewHeader = false
            for (line in text.lineSequence()) {
                if (line.startsWith("--- ")) hasOldHeader = true
                if (line.startsWith("+++ ")) hasNewHeader = true
                if (line.startsWith("diff --git ") || line.startsWith("@@ ") ||
                    (hasOldHeader && hasNewHeader)
                ) {
                    return true
                }
            }
            return false
        }

        /** An escaped preview can leave literal `\n` sequences; a real diff always has line breaks. */
        private fun unescaped(text: String): String =
            if (text.any { it == '\n' || it == '\r' || it == '\u2028' || it == '\u2029' }) {
                text
            } else {
                ToolCallDisplayFormatter.normalizedDisplayString(text)
            }

        /** A webui argument cut at the cap: exactly 4,003 code points ending in `...`. */
        private fun isCutArgument(value: String): Boolean =
            codePointCount(value) == SNIPPET_LIMIT + ARGUMENT_CUT_MARKER.length &&
                value.endsWith(ARGUMENT_CUT_MARKER)

        private fun strippingCutMarker(value: String): String =
            if (isCutArgument(value)) value.dropLast(ARGUMENT_CUT_MARKER.length) else value

        private fun codePointCount(value: String): Int = value.codePointCount(0, value.length)

        /** The text's lines as the diff parser splits them. */
        private fun lines(text: String): List<String> {
            if (text.isEmpty()) return emptyList()
            return MarkdownDiffFormatter.rawLines(droppingFinalLineBreak(text))
        }

        private fun droppingFinalLineBreak(text: String): String =
            if (text.endsWith("\n") || text.endsWith("\r")) text.dropLast(1) else text

        private fun string(value: JsonElement?): String? =
            value?.takeIf { it is JsonPrimitive && it.isString }?.jsonString()
    }
}
