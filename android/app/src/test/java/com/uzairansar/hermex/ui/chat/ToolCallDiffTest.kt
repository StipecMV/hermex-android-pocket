package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ToolCall
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ported expectations from iOS `ToolCallDiffTests.swift` (v2.2.0). */
class ToolCallDiffTest {

    /** hermes-agent `patch` output: `difflib.unified_diff` with `a/`/`b/` headers and a trailing newline. */
    private val unifiedDiff = listOf(
        "--- a/HermesMobile/App.swift",
        "+++ b/HermesMobile/App.swift",
        "@@ -9,4 +9,6 @@",
        "     var body: some Scene {",
        "         WindowGroup {",
        "-            ContentView()",
        "+            ContentView(auth: auth)",
        "+                .modelContainer(container)",
        "+                .tint(.accentColor)",
        "         }",
    ).joinToString("\n") + "\n"

    private val replacementArgs: Map<String, JsonElement> = mapOf(
        "path" to JsonPrimitive("HermesMobile/App.swift"),
        "old_string" to JsonPrimitive("let b = 2"),
        "new_string" to JsonPrimitive("let b = 3\nlet c = 4"),
        // The webui stringifies every argument value.
        "replace_all" to JsonPrimitive("False"),
    )

    private fun json(element: JsonElement): String = element.toString()

    private fun patchResult(diff: String): String = json(
        buildJsonObject {
            put("success", true)
            put("diff", diff)
            put("files_modified", buildJsonArray { add(JsonPrimitive("HermesMobile/App.swift")) })
        },
    )

    private fun call(
        name: String,
        preview: String? = null,
        args: Map<String, JsonElement>? = null,
        isError: Boolean? = null,
    ): ToolCall = ToolCall(name = name, preview = preview, args = args, isError = isError)

    // MARK: - Result sources

    @Test
    fun patchResultDiffIsTheSourceAndItsCountsMatch() {
        val toolCall = call("patch", tryPatchResult(diff = unifiedDiff), replacementArgs)

        val diff = ToolCallDiff.resolve(toolCall) ?: error("expected diff")
        assertEquals(ToolCallDiff.Source.RESULT_DIFF, diff.source)
        assertEquals(ToolCallDiff.Counts(additions = 3, deletions = 1), diff.counts)
        assertFalse(diff.isTruncated)
        assertEquals(
            listOf(
                MarkdownDiffLineKind.FileHeader,
                MarkdownDiffLineKind.FileHeader,
                MarkdownDiffLineKind.Hunk,
                MarkdownDiffLineKind.Context,
                MarkdownDiffLineKind.Context,
                MarkdownDiffLineKind.Removed,
                MarkdownDiffLineKind.Added,
                MarkdownDiffLineKind.Added,
                MarkdownDiffLineKind.Added,
                MarkdownDiffLineKind.Context,
            ),
            diff.document.lines.map { it.kind },
        )
        assertTrue(diff.hidesResult)
        assertEquals(setOf("old_string", "new_string"), diff.consumedArgumentKeys)
    }

    private fun tryPatchResult(diff: String): String = patchResult(diff)

    @Test
    fun escapedAndDoubleEncodedResultsResolveTheSameDiff() {
        val plain = patchResult(diff = unifiedDiff)
        val escaped = plain.replace("\"", "\\\"")
        val doubleEncoded = json(JsonPrimitive(plain))
        for (preview in listOf(escaped, doubleEncoded)) {
            val diff = ToolCallDiff.resolve(call("patch", preview, emptyMap()))
            assertNotNull("expected diff for $preview", diff)
            assertEquals(preview, ToolCallDiff.Source.RESULT_DIFF, diff!!.source)
            assertEquals(preview, ToolCallDiff.Counts(additions = 3, deletions = 1), diff.counts)
            assertEquals(
                preview,
                listOf(
                    MarkdownDiffLineKind.FileHeader,
                    MarkdownDiffLineKind.FileHeader,
                    MarkdownDiffLineKind.Hunk,
                    MarkdownDiffLineKind.Context,
                    MarkdownDiffLineKind.Context,
                    MarkdownDiffLineKind.Removed,
                    MarkdownDiffLineKind.Added,
                    MarkdownDiffLineKind.Added,
                    MarkdownDiffLineKind.Added,
                    MarkdownDiffLineKind.Context,
                ),
                diff.document.lines.map { it.kind },
            )
        }
    }

    /**
     * hermes-agent appends AGENTS.md-style subdirectory hints after "\n\n" to the stored result,
     * so a reloaded row's snippet is no longer valid JSON.
     */
    private fun withHints(result: String, paddedTo: Int? = null): String {
        val hinted = result + "\n\n[Subdirectory context discovered: HermesMobile/AGENTS.md]\n# Agent notes\n"
        if (paddedTo == null) return hinted
        val padding = "x".repeat(paddedTo - hinted.codePointCount(0, hinted.length))
        return hinted + padding
    }

    @Test
    fun failedEnvelopeFollowedByHintsResolvesNothing() {
        val failure = json(
            buildJsonObject {
                put("success", false)
                put("error", "Could not find a match for old_string in the file")
            },
        )
        val preview = withHints(failure, paddedTo = 4_000)
        assertEquals(4_000, preview.codePointCount(0, preview.length))

        assertNull(
            "a failed edit never shows its requested args as an applied diff",
            ToolCallDiff.resolve(call("patch", preview, replacementArgs)),
        )
    }

    @Test
    fun envelopeFollowedByHintsKeepsItsResultDiff() {
        val preview = withHints(patchResult(diff = unifiedDiff))

        val diff = ToolCallDiff.resolve(call("patch", preview, replacementArgs)) ?: error("expected diff")
        assertEquals(ToolCallDiff.Source.RESULT_DIFF, diff.source)
        assertEquals(ToolCallDiff.Counts(additions = 3, deletions = 1), diff.counts)
    }

    @Test
    fun plainUnifiedDiffResultIsTheSource() {
        val toolCall = call("mcp_filesystem_edit_file", unifiedDiff, mapOf("path" to JsonPrimitive("App.swift")))

        val diff = ToolCallDiff.resolve(toolCall) ?: error("expected diff")
        assertEquals(ToolCallDiff.Source.RESULT_TEXT, diff.source)
        assertEquals(ToolCallDiff.Counts(additions = 3, deletions = 1), diff.counts)
        assertTrue(diff.hidesResult)
    }

    // MARK: - Argument sources and truncation

    @Test
    fun resultCutAtTheSnippetLimitFallsBackToTheArguments() {
        val longDiff = unifiedDiff + " context line\n".repeat(400)
        val result = patchResult(diff = longDiff)
        val cutPreview = codePointPrefix(result, 4_000)
        val toolCall = call("patch", cutPreview, replacementArgs)

        val diff = ToolCallDiff.resolve(toolCall) ?: error("expected diff")
        assertEquals(ToolCallDiff.Source.ARGUMENT_REPLACEMENT, diff.source)
        assertFalse(diff.isTruncated)
        assertEquals(ToolCallDiff.Counts(additions = 2, deletions = 1), diff.counts)
        assertEquals(
            listOf("-let b = 2", "+let b = 3", "+let c = 4"),
            diff.document.lines.map { it.text },
        )
        assertTrue(diff.hidesResult)
        assertEquals(setOf("old_string", "new_string"), diff.consumedArgumentKeys)
    }

    private fun codePointPrefix(value: String, limit: Int): String {
        val count = value.codePointCount(0, value.length)
        if (count <= limit) return value
        val end = value.offsetByCodePoints(0, limit)
        return value.substring(0, end)
    }

    @Test
    fun paginatedNoticeMarksTheResultCutOff() {
        val longDiff = unifiedDiff + " context line\n".repeat(400)
        val result = patchResult(diff = longDiff)
        val clipped = codePointPrefix(result, 4_096) +
            "\n\n[Tool output truncated in paginated session response; load the full transcript to inspect the complete result.]"

        val diff = ToolCallDiff.resolve(call("patch", clipped, replacementArgs)) ?: error("expected diff")
        assertEquals(ToolCallDiff.Source.ARGUMENT_REPLACEMENT, diff.source)
        assertTrue(diff.hidesResult)
    }

    @Test
    fun replaceAllArgumentsDrawOneReplacementWithoutCounts() {
        val longDiff = unifiedDiff + " context line\n".repeat(400)
        val cutPreview = codePointPrefix(patchResult(diff = longDiff), 4_000)
        val args = replacementArgs + ("replace_all" to JsonPrimitive("True"))

        val diff = ToolCallDiff.resolve(call("patch", cutPreview, args)) ?: error("expected diff")
        assertEquals(ToolCallDiff.Source.ARGUMENT_REPLACEMENT, diff.source)
        assertEquals(listOf("-let b = 2", "+let b = 3", "+let c = 4"), diff.document.lines.map { it.text })
        assertNull(diff.counts)
        assertFalse(diff.isTruncated)
    }

    @Test
    fun cutArgumentMarksTheDiffTruncatedWithoutCounts() {
        val cutPreview = "x".repeat(4_000)
        val toolCall = call(
            "patch",
            cutPreview,
            mapOf(
                "path" to JsonPrimitive("App.swift"),
                // The webui cuts content arguments at 4,000 characters and appends "...".
                "old_string" to JsonPrimitive("line\n".repeat(800) + "..."),
                "new_string" to JsonPrimitive("b"),
            ),
        )

        val diff = ToolCallDiff.resolve(toolCall) ?: error("expected diff")
        assertTrue(diff.isTruncated)
        assertNull(diff.counts)
        assertEquals(801, diff.document.lines.size)
        assertFalse(diff.document.lines.any { it.text.contains("...") })
    }

    @Test
    fun removedLineThatLooksLikeAFileHeaderCountsAsARemoval() {
        val toolCall = call(
            "patch",
            null,
            mapOf(
                "old_string" to JsonPrimitive("-- note\nkeep"),
                "new_string" to JsonPrimitive("keep"),
            ),
        )

        val diff = ToolCallDiff.resolve(toolCall) ?: error("expected diff")
        assertEquals(
            listOf(MarkdownDiffLineKind.Removed, MarkdownDiffLineKind.Removed, MarkdownDiffLineKind.Added),
            diff.document.lines.map { it.kind },
        )
        assertEquals("--- note", diff.document.lines.first().text)
        assertEquals(ToolCallDiff.Counts(additions = 1, deletions = 2), diff.counts)
    }

    @Test
    fun writtenContentIsAllAdditionsWithUnknownDeletions() {
        val toolCall = call(
            "write_file",
            json(buildJsonObject { put("bytes_written", 17); put("dirs_created", false) }),
            mapOf(
                "path" to JsonPrimitive("docs/Notes.md"),
                "content" to JsonPrimitive("# Notes\n\n- one\n"),
            ),
        )

        val diff = ToolCallDiff.resolve(toolCall) ?: error("expected diff")
        assertEquals(ToolCallDiff.Source.ARGUMENT_CONTENT, diff.source)
        assertEquals(listOf("+# Notes", "+", "+- one"), diff.document.lines.map { it.text })
        assertEquals(ToolCallDiff.Counts(additions = 3, deletions = null), diff.counts)
        assertFalse(diff.hidesResult)
        assertEquals(setOf("content"), diff.consumedArgumentKeys)
    }

    // MARK: - No diff

    @Test
    fun nonEditRowsResolveNothing() {
        val terminal = call("terminal", unifiedDiff, mapOf("command" to JsonPrimitive("git diff")))
        assertNull(ToolCallDiff.resolve(terminal))
    }

    @Test
    fun failedOrNoOpEditsResolveNothing() {
        val webuiFailure = call("patch", "Could not find match for old_string in App.swift", replacementArgs)
        val envelopeFailure = call(
            "patch",
            json(buildJsonObject { put("success", false); put("error", "Could not find match") }),
            replacementArgs,
        )
        val noChange = call(
            "patch",
            json(buildJsonObject { put("success", true); put("no_change", true); put("note", "already applied") }),
            replacementArgs,
        )

        assertNull(ToolCallDiff.resolve(webuiFailure))
        assertNull(ToolCallDiff.resolve(envelopeFailure))
        assertNull(ToolCallDiff.resolve(noChange))
    }

    @Test
    fun callTheServerMarkedFailedNeverDrawsItsArguments() {
        val failed = call("patch", null, replacementArgs, isError = true)
        assertNull(ToolCallDiff.resolve(failed))
    }

    // MARK: - Opened body

    @Test
    fun openedContentReplacesTheArgumentsAndResultTheDiffCameFrom() {
        val patch = call("patch", patchResult(diff = unifiedDiff), replacementArgs)
        val opened = ToolCallDisplayFormatter.openedContent(patch)
        assertNotNull(opened.diff)
        assertEquals(listOf("path", "replace_all"), opened.argumentRows.map { it.key })
        assertNull(opened.result)

        val write = call(
            "write_file",
            json(buildJsonObject { put("bytes_written", 5); put("dirs_created", false) }),
            mapOf("path" to JsonPrimitive("Notes.md"), "content" to JsonPrimitive("hello")),
        )
        val openedWrite = ToolCallDisplayFormatter.openedContent(write)
        assertEquals(listOf("path"), openedWrite.argumentRows.map { it.key })
        assertEquals("bytes_written: 5\ndirs_created: false", openedWrite.result?.text)
    }
}
