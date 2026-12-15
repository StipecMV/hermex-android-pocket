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

/** Ported expectations from iOS `ToolCallSummaryFormatterTests.swift` (v2.2.0). */
class ToolCallSummaryFormatterTest {

    private fun call(
        name: String?,
        preview: String? = null,
        args: Map<String, JsonElement>? = null,
        isError: Boolean? = null,
    ): ToolCall = ToolCall(name = name, preview = preview, args = args, isError = isError)

    @Test
    fun unwrapsKnownShellWrappers() {
        assertEquals("git status", ToolCallSummaryFormatter.unwrappingShellWrapper("bash -lc \"git status\""))
        assertEquals("ls -la", ToolCallSummaryFormatter.unwrappingShellWrapper("/bin/zsh -c 'ls -la'"))
        assertEquals("make test", ToolCallSummaryFormatter.unwrappingShellWrapper("sh -c make test"))
        assertEquals("Get-ChildItem", ToolCallSummaryFormatter.unwrappingShellWrapper("pwsh -Command 'Get-ChildItem'"))
        assertEquals("dir", ToolCallSummaryFormatter.unwrappingShellWrapper("cmd.exe /c dir"))
        assertEquals("git status", ToolCallSummaryFormatter.unwrappingShellWrapper("git status"))
        assertEquals("bash -lc", ToolCallSummaryFormatter.unwrappingShellWrapper("bash -lc"))
        assertEquals("bash script.sh", ToolCallSummaryFormatter.unwrappingShellWrapper("bash script.sh"))
    }

    @Test
    fun stripsTrailingExitCodeMarker() {
        val stripped = ToolCallSummaryFormatter.strippingTrailingExitCode("hello\n<exited with exit code 2>")
        assertEquals("hello", stripped.first)
        assertEquals(2, stripped.second)

        val markerOnly = ToolCallSummaryFormatter.strippingTrailingExitCode("<exited with exit code 0>")
        assertNull(markerOnly.first)
        assertEquals(0, markerOnly.second)

        val plain = ToolCallSummaryFormatter.strippingTrailingExitCode("  done  ")
        assertEquals("done", plain.first)
        assertNull(plain.second)
    }

    @Test
    fun shellRowUsesUnwrappedCommandAndNonZeroExitCodeFails() {
        val toolCall = call(
            "terminal",
            preview = "make: *** No rule\n<exited with exit code 2>",
            args = mapOf(
                "command" to JsonPrimitive("bash -lc 'make test'"),
                "workdir" to JsonPrimitive("/tmp"),
            ),
        )

        val row = ToolCallSummaryFormatter.row(toolCall, isLive = false) ?: error("expected row")
        assertEquals("terminal", row.icon)
        assertEquals("Ran", row.summary)
        assertEquals("make test", row.detail)
        assertEquals(ToolCallLogStatus.FAILURE, row.status)
    }

    @Test
    fun changedFilePreviewShowsFirstFileAndRemainder() {
        val patch = call(
            "patch",
            args = mapOf(
                "edits" to buildJsonArray {
                    add(buildJsonObject { put("path", "Sources/App/One.swift") })
                    add(buildJsonObject { put("path", "Sources/App/Two.swift") })
                    add(buildJsonObject { put("path", "Sources/App/Three.swift") })
                },
            ),
        )
        val patchRow = ToolCallSummaryFormatter.row(patch, isLive = false) ?: error("expected row")
        assertEquals("Updated", patchRow.summary)
        assertEquals("One.swift +2 more", patchRow.detail)

        val write = call(
            "write_file",
            args = mapOf(
                "path" to JsonPrimitive("~/project/Notes.md"),
                "content" to JsonPrimitive("secret body"),
            ),
        )
        assertEquals("Notes.md", ToolCallSummaryFormatter.row(write, isLive = false)?.detail)
    }

    @Test
    fun editRowsCarryTheirDiffCountsAndSpeakThem() {
        val patch = call(
            "patch",
            preview = """{"success": true, "diff": "--- a/App.swift\n+++ b/App.swift\n@@ -1,2 +1,4 @@\n-old\n+new\n+more\n+last\n keep\n"}""",
            args = mapOf(
                "path" to JsonPrimitive("Sources/App.swift"),
                "old_string" to JsonPrimitive("old"),
                "new_string" to JsonPrimitive("new"),
            ),
        )
        val patchRow = ToolCallSummaryFormatter.row(patch, isLive = false) ?: error("expected row")
        assertEquals(ToolCallDiff.Counts(additions = 3, deletions = 1), patchRow.diffCounts)
        assertEquals("Updated, App.swift, 3 added, 1 removed, Completed", patchRow.accessibilityLabel)

        val write = call(
            "write_file",
            args = mapOf(
                "path" to JsonPrimitive("docs/Notes.md"),
                "content" to JsonPrimitive("one\ntwo"),
            ),
        )
        val writeRow = ToolCallSummaryFormatter.row(write, isLive = false) ?: error("expected row")
        assertEquals(ToolCallDiff.Counts(additions = 2, deletions = null), writeRow.diffCounts)
        assertEquals("Updated, Notes.md, 2 added, Completed", writeRow.accessibilityLabel)
    }

    @Test
    fun nonEditAndUnfinishedRowsCarryNoCounts() {
        val terminal = call(
            "terminal",
            preview = "--- a/x\n+++ b/x\n@@ -1 +1 @@\n-a\n+b",
            args = mapOf("command" to JsonPrimitive("git diff")),
        )
        val terminalRow = ToolCallSummaryFormatter.row(terminal, isLive = false) ?: error("expected row")
        assertNull(terminalRow.diffCounts)
        assertEquals("Ran, git diff, Completed", terminalRow.accessibilityLabel)

        val running = call(
            "patch",
            args = mapOf(
                "path" to JsonPrimitive("App.swift"),
                "old_string" to JsonPrimitive("a"),
                "new_string" to JsonPrimitive("b"),
            ),
        )
        assertNull(
            ToolCallSummaryFormatter.row(running, isLive = true, isCompleted = false)?.diffCounts,
        )
    }

    @Test
    fun readRowShowsLineRangeAndBasename() {
        val toolCall = call(
            "read_file",
            preview = "line 12",
            args = mapOf(
                "path" to JsonPrimitive("/repo/Sources/File.swift"),
                "offset" to JsonPrimitive(12),
                "limit" to JsonPrimitive(20),
            ),
        )
        val row = ToolCallSummaryFormatter.row(toolCall, isLive = false) ?: error("expected row")
        assertEquals("doc.text", row.icon)
        assertEquals("Read", row.summary)
        assertEquals("L12-31 · File.swift", row.detail)
        assertEquals(ToolCallLogStatus.SUCCESS, row.status)
    }

    @Test
    fun failureTextHeuristicsReadTheFirstLineAndTheExitMarker() {
        assertTrue(ToolCallSummaryFormatter.looksLikeFailure("zsh: command not found: foo"))
        assertTrue(ToolCallSummaryFormatter.looksLikeFailure("Error: ENOENT: no such file"))
        assertTrue(ToolCallSummaryFormatter.looksLikeFailure("Error: BLOCKED: Command denied by user."))
        assertTrue(ToolCallSummaryFormatter.looksLikeFailure("make: *** No rule\n<exited with exit code 2>"))
        assertFalse(ToolCallSummaryFormatter.looksLikeFailure("grep: 3 lines mention 'file not found'\n<exited with exit code 0>"))
        assertFalse(ToolCallSummaryFormatter.looksLikeFailure("Successfully wrote 3 files"))
        assertFalse(ToolCallSummaryFormatter.looksLikeFailure("ok\nlater output says no such file"))
    }

    @Test
    fun serverVerdictAndEnvelopeDecideStatus() {
        val succeeded = call(
            "terminal",
            preview = "zsh: command not found: foo",
            args = mapOf("command" to JsonPrimitive("foo")),
            isError = false,
        )
        assertEquals(ToolCallLogStatus.SUCCESS, ToolCallSummaryFormatter.row(succeeded, isLive = false)?.status)

        val failed = call(
            "terminal",
            preview = "all good",
            args = mapOf("command" to JsonPrimitive("foo")),
            isError = true,
        )
        assertEquals(ToolCallLogStatus.FAILURE, ToolCallSummaryFormatter.row(failed, isLive = false)?.status)

        val zeroExit = call(
            "terminal",
            preview = """{"output":"grep: file not found handler matched 3 lines","exit_code":0}""",
            args = mapOf("command" to JsonPrimitive("grep -rn 'file not found' src")),
        )
        assertEquals(ToolCallLogStatus.SUCCESS, ToolCallSummaryFormatter.row(zeroExit, isLive = false)?.status)

        val search = call(
            "search_files",
            preview = "src/errors.swift:12: throw FileError(\"file not found\")\nsrc/io.swift:4: // ENOENT",
            args = mapOf("pattern" to JsonPrimitive("file not found")),
        )
        assertEquals(ToolCallLogStatus.SUCCESS, ToolCallSummaryFormatter.row(search, isLive = false)?.status)

        val denied = call(
            "terminal",
            preview = """{"error":"BLOCKED: Command denied by user.","exit_code":-1}""",
            args = mapOf("command" to JsonPrimitive("rm -rf /tmp/x")),
        )
        assertEquals(ToolCallLogStatus.FAILURE, ToolCallSummaryFormatter.row(denied, isLive = false)?.status)
    }

    @Test
    fun neverCompletedAndLiveRowsReportInterruptedOrRunning() {
        val toolCall = call("terminal", args = mapOf("command" to JsonPrimitive("sleep 60")))
        assertEquals(
            ToolCallLogStatus.INTERRUPTED,
            ToolCallSummaryFormatter.row(toolCall, isLive = false, isCompleted = false)?.status,
        )
        val live = ToolCallSummaryFormatter.row(toolCall, isLive = true, isCompleted = false) ?: error("expected row")
        assertEquals(ToolCallLogStatus.RUNNING, live.status)
        assertEquals("Running", live.statusText)
    }

    @Test
    fun dropsRowsWithoutSignalButKeepsFailures() {
        val empty = ToolCall()
        val failed = ToolCall(isError = true)
        val named = call("terminal")
        val entries = ToolCallSummaryFormatter.entries(listOf(empty, failed, named), isLive = false)
        assertEquals(listOf(null, "terminal"), entries.map { it.toolCall.name })
        assertEquals(ToolCallLogStatus.FAILURE, entries.first().row.status)
    }

    @Test
    fun detailFallsBackToFirstResultLineWhenThereIsNoTarget() {
        val toolCall = call(
            "terminal",
            preview = "  12 files   changed\nmore output\n<exited with exit code 0>",
            args = mapOf("workdir" to JsonPrimitive("/tmp")),
        )
        val row = ToolCallSummaryFormatter.row(toolCall, isLive = false) ?: error("expected row")
        assertEquals("12 files changed", row.detail)
        assertEquals(ToolCallLogStatus.SUCCESS, row.status)
    }

    @Test
    fun unknownToolsUseTheirShortName() {
        val mcp = call(
            "mcp__slack__post",
            args = mapOf("channel" to JsonPrimitive("#ops")),
        )
        val mcpRow = ToolCallSummaryFormatter.row(mcp, isLive = false) ?: error("expected row")
        assertEquals("slack/post", mcpRow.summary)
        assertEquals("powerplug", mcpRow.icon)
        assertNull(mcpRow.detail)

        val clarify = call("clarify", args = mapOf("question" to JsonPrimitive("Which?")))
        assertEquals("clarify", ToolCallSummaryFormatter.row(clarify, isLive = false)?.summary)
    }
}
