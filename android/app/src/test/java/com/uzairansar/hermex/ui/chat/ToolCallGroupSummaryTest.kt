package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ToolCall
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ported expectations from iOS `ToolCallGroupSummaryTests.swift` (v2.2.0). */
class ToolCallGroupSummaryTest {

    private fun call(
        name: String,
        preview: String? = null,
        args: Map<String, JsonElement>? = null,
        isError: Boolean? = null,
        isCompleted: Boolean = true,
    ): ToolCall = ToolCall(name = name, preview = preview, args = args, isError = isError)

    private fun summaryOf(
        toolCalls: List<ToolCall>,
        incomplete: Set<ToolCall> = emptySet(),
    ): ToolCallGroupSummary = toolCallGroupSummary(
        toolCalls.mapNotNull { toolCall ->
            ToolCallSummaryFormatter.row(toolCall, isLive = false, isCompleted = toolCall !in incomplete)
                ?.let { row -> ToolCallLogEntry(toolCall, row) }
        },
    )

    @Test
    fun successfulWritesCountDistinctPathsAcrossCalls() {
        val summary = summaryOf(
            listOf(
                call("patch", args = mapOf("path" to JsonPrimitive("Sources/App.swift"))),
                call("patch", args = mapOf("path" to JsonPrimitive("Sources/App.swift"))),
                call(
                    "write_file",
                    args = mapOf(
                        "paths" to buildJsonArray {
                            add(JsonPrimitive("Sources/App.swift"))
                            add(JsonPrimitive("README.md"))
                        },
                    ),
                ),
                // The webui unwraps an MCP filesystem write's success text into plain text.
                call(
                    "mcp__filesystem__write_file",
                    preview = "Successfully wrote to /tmp/a.txt",
                    args = mapOf(
                        "path" to JsonPrimitive("/tmp/a.txt"),
                        "content" to JsonPrimitive("hello"),
                    ),
                    isError = false,
                ),
                // A failure keyword inside the path is not an error.
                call(
                    "mcp__filesystem__write_file",
                    preview = "Successfully wrote to /tmp/ENOENT.md",
                    args = mapOf(
                        "path" to JsonPrimitive("/tmp/ENOENT.md"),
                        "content" to JsonPrimitive("# ENOENT\n"),
                    ),
                    isError = false,
                ),
            ),
        )

        assertEquals(listOf(ToolCallGroupSummary.Part.ChangedFiles(4)), summary.parts)
        assertEquals(0, summary.otherActionCount)
    }

    @Test
    fun unsuccessfulAndPathlessWritesNeverClaimChangedFiles() {
        val unfinished = call("patch", args = mapOf("path" to JsonPrimitive("B.swift")), isCompleted = false)
        val summary = summaryOf(
            listOf(
                call("patch", args = mapOf("path" to JsonPrimitive("A.swift")), isError = true),
                unfinished,
                call("write_file", args = null),
                call(
                    "patch",
                    preview = """{"success": true, "no_change": true}""",
                    args = mapOf("path" to JsonPrimitive("C.swift")),
                ),
                // The webui unwraps a failed edit's error into plain text.
                call("patch", preview = "Could not find match for old_string in D.swift", args = mapOf("path" to JsonPrimitive("D.swift"))),
                call(
                    "patch",
                    preview = "Found 2 matches for old_string. Provide more context to make it unique, or use replace_all=True. Matches:\n  L1: foo\n  L2: foo",
                    args = mapOf(
                        "path" to JsonPrimitive("E.swift"),
                        "old_string" to JsonPrimitive("foo"),
                        "new_string" to JsonPrimitive("bar"),
                    ),
                    isError = false,
                ),
                call(
                    "write_file",
                    preview = "Refusing to overwrite /workspace/a.txt: /workspace/a.txt exists but this task has not seen its full current content (never read, only patched, or only a redacted/partial view). Read the file — every page of it, if it needs offset/limit — or use patch for a targeted edit; a stale conversation copy must not overwrite the current disk content. The file was NOT modified. Reload the current contents with read_file (every page, for a file that needs offset/limit), merge the requested change, then call write_file again. For small edits, prefer patch so existing unrelated changes are preserved.",
                    args = mapOf(
                        "path" to JsonPrimitive("/workspace/a.txt"),
                        "content" to JsonPrimitive("replacement\n"),
                    ),
                    isError = false,
                ),
                call(
                    "patch",
                    preview = ("Found 400 matches for old_string. Matches:\n" + "  L1: foo\n".repeat(400)).take(4_000),
                    args = mapOf(
                        "path" to JsonPrimitive("F.swift"),
                        "old_string" to JsonPrimitive("foo"),
                        "new_string" to JsonPrimitive("bar"),
                    ),
                    isError = false,
                ),
                call(
                    "patch",
                    preview = "old_string and new_string required",
                    args = mapOf("path" to JsonPrimitive("G.swift")),
                    isError = false,
                ),
                call(
                    "patch",
                    preview = "Unknown mode: x",
                    args = mapOf("path" to JsonPrimitive("H.swift"), "mode" to JsonPrimitive("x")),
                    isError = false,
                ),
                call(
                    "mcp__filesystem__edit_file",
                    preview = "Error: ENOENT: no such file",
                    args = mapOf("path" to JsonPrimitive("/tmp/I.md")),
                    isError = false,
                ),
            ),
            incomplete = setOf(unfinished),
        )

        assertEquals(emptyList<ToolCallGroupSummary.Part>(), summary.parts)
        assertEquals(11, summary.otherActionCount)
        assertEquals(1, summary.failedCount)
    }

    @Test
    fun keepsTwoLeadingKindsByPriorityAndCountsTheRestAsOther() {
        val summary = summaryOf(
            listOf(
                call("read_file", args = mapOf("path" to JsonPrimitive("A.swift"))),
                call("search_files", args = mapOf("pattern" to JsonPrimitive("retry"))),
                call("terminal", args = mapOf("command" to JsonPrimitive("make"))),
                call("web_search", args = mapOf("query" to JsonPrimitive("cron syntax"))),
                call("terminal", args = mapOf("command" to JsonPrimitive("make test"))),
                call("skill_view", args = mapOf("name" to JsonPrimitive("triage"))),
            ),
        )

        assertEquals(
            listOf(ToolCallGroupSummary.Part.Commands(2), ToolCallGroupSummary.Part.Searches(2)),
            summary.parts,
        )
        assertEquals(2, summary.otherActionCount)
    }

    @Test
    fun readsNameFilesOnlyWhenEveryReadHasAKnownPath() {
        val known = summaryOf(
            listOf(
                call("read_file", args = mapOf("path" to JsonPrimitive("A.swift"))),
                call("read_file", args = mapOf("path" to JsonPrimitive("A.swift"))),
            ),
        )
        assertEquals(listOf(ToolCallGroupSummary.Part.ReadFiles(1)), known.parts)

        val unknown = summaryOf(
            listOf(
                call("read_file", args = mapOf("path" to JsonPrimitive("A.swift"))),
                call("read_file", args = null),
            ),
        )
        assertEquals(listOf(ToolCallGroupSummary.Part.ReadActions(2)), unknown.parts)
    }

    @Test
    fun sentenceAndAccessibilityLabelReadNaturally() {
        val summary = summaryOf(
            listOf(
                call("patch", args = mapOf("path" to JsonPrimitive("A.swift"))),
                call("patch", args = mapOf("path" to JsonPrimitive("B.swift"))),
                call("terminal", args = mapOf("command" to JsonPrimitive("make"))),
                call("terminal", args = mapOf("command" to JsonPrimitive("make test")), isError = true),
            ),
        )
        assertEquals("Changed 2 files and ran 2 commands", summary.sentence)
        assertEquals("Changed 2 files and ran 2 commands, 1 failed", summary.accessibilityLabel(summary.sentence!!))
        assertEquals("Title", summary.copy(failedCount = 0).accessibilityLabel("Title"))
    }

    @Test
    fun displayFormatterUnwrapsTerminalAndResultEnvelopes() {
        val terminal = ToolCall(
            name = "terminal",
            preview = """{"output":"hello","stderr":"oops","error":"denied","exit_code":2}""",
            args = null,
        )
        val result = ToolCallDisplayFormatter.resultDisplay(terminal.preview, terminal.name)
        assertEquals("hello\noops\nError: denied\nExit code: 2", result?.text)
        assertTrue(result!!.isMonospaced)
        assertEquals(true, ToolCallDisplayFormatter.envelopeReportsFailure(terminal.preview))

        val objectResult = ToolCallDisplayFormatter.resultDisplay("""{"a":1,"b":"two"}""", "read_file")
        assertEquals("a: 1\nb: two", objectResult?.text)

        val plain = ToolCallDisplayFormatter.resultDisplay("plain text", "read_file")
        assertFalse(plain!!.isMonospaced)
        assertNull(ToolCallDisplayFormatter.resultDisplay("   ", "read_file"))
    }
}
