package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ports `HermesMobileTests/MarkdownDiffFormatterTests.swift` (iOS `7bd1c796`, #793). */
class MarkdownDiffCodeBlockTest {
    private fun kinds(code: String): List<MarkdownDiffLineKind> = MarkdownDiffFormatter.parse(code).lines.map { it.kind }

    /** Joins lines the way a fenced block's body arrives: no leading or trailing newline. */
    private fun fenced(vararg lines: String): String = lines.joinToString("\n")

    /**
     * The design mock's two-file patch: a removed `--- TODO` SQL comment inside a counted hunk
     * is a deletion, and a context line whose leading space was trimmed still counts.
     */
    @Test
    fun multiFileGitDiffCountsDashedLinesInsideCountedHunks() {
        val document = MarkdownDiffFormatter.parse(
            fenced(
                "diff --git a/Sources/Store/SessionStore.swift b/Sources/Store/SessionStore.swift",
                "index 3f2a9c1..8b41d07 100644",
                "--- a/Sources/Store/SessionStore.swift",
                "+++ b/Sources/Store/SessionStore.swift",
                "@@ -41,8 +41,11 @@ final class SessionStore {",
                "     func pinned(for server: ServerID) -> [Session] {",
                "-        sessions.filter { \$0.isPinned }",
                "+        sessions",
                "+            .filter { \$0.serverID == server && \$0.isPinned }",
                "+            .sorted { \$0.updatedAt > \$1.updatedAt }",
                "     }",
                "",
                "     func archive(_ id: Session.ID) async throws {",
                "-        try await client.send(.archive(id))",
                "+        let result = try await client.send(.archive(id))",
                "+        guard result.ok else { throw StoreError.rejected }",
                "         cache.remove(id)",
                "     }",
                "diff --git a/db/migrations/0042_sessions.sql b/db/migrations/0042_sessions.sql",
                "index 91ce0aa..c07d2f4 100644",
                "--- a/db/migrations/0042_sessions.sql",
                "+++ b/db/migrations/0042_sessions.sql",
                "@@ -3,6 +3,6 @@ CREATE TABLE sessions (",
                "   server_id TEXT NOT NULL,",
                "   pinned INTEGER NOT NULL DEFAULT 0,",
                "   updated_at INTEGER NOT NULL",
                " );",
                "--- TODO: drop after 2.4",
                "-CREATE INDEX sessions_pinned ON sessions (pinned);",
                "+CREATE INDEX sessions_server_pinned",
                "+  ON sessions (server_id, pinned, updated_at DESC);",
            ),
        )

        assertEquals(7, document.additions)
        assertEquals(4, document.deletions)
        assertEquals(8, document.lines.count { it.kind == MarkdownDiffLineKind.FileHeader })
        assertEquals(MarkdownDiffLineKind.Removed, document.lines.first { it.text.startsWith("--- TODO") }.kind)
        assertEquals(MarkdownDiffLineKind.Context, document.lines[11].kind)
    }

    /**
     * Plain `diff -u` output has no `diff --git` line; the first hunk's counts end it, so the next
     * file's `---`/`+++` lines are headers, not a deletion and an addition.
     */
    @Test
    fun multiFilePatchWithoutGitLinesEndsEachHunkByItsCounts() {
        val document = MarkdownDiffFormatter.parse(
            fenced(
                "--- a/one.txt",
                "+++ b/one.txt",
                "@@ -1,2 +1,2 @@",
                " keep",
                "-old",
                "+new",
                "--- a/two.txt",
                "+++ b/two.txt",
                "@@ -1 +1,2 @@",
                " keep",
                "+added",
            ),
        )

        assertEquals(
            listOf(
                MarkdownDiffLineKind.FileHeader, MarkdownDiffLineKind.FileHeader, MarkdownDiffLineKind.Hunk,
                MarkdownDiffLineKind.Context, MarkdownDiffLineKind.Removed, MarkdownDiffLineKind.Added,
                MarkdownDiffLineKind.FileHeader, MarkdownDiffLineKind.FileHeader, MarkdownDiffLineKind.Hunk,
                MarkdownDiffLineKind.Context, MarkdownDiffLineKind.Added,
            ),
            document.lines.map { it.kind },
        )
        assertEquals(2, document.additions)
        assertEquals(1, document.deletions)
    }

    @Test
    fun countedChangesThatLookLikeFileHeadersStayChanges() {
        assertEquals(
            listOf(
                MarkdownDiffLineKind.Hunk,
                MarkdownDiffLineKind.Removed,
                MarkdownDiffLineKind.Context,
                MarkdownDiffLineKind.Added,
            ),
            kinds(
                fenced(
                    "@@ -1,2 +1,2 @@",
                    "--- x",
                    " keep",
                    "+++ y",
                ),
            ),
        )
    }

    @Test
    fun omittedHunkCountMeansOneLine() {
        assertEquals(
            listOf(
                MarkdownDiffLineKind.Hunk,
                MarkdownDiffLineKind.Removed,
                MarkdownDiffLineKind.Added,
                MarkdownDiffLineKind.FileHeader,
            ),
            kinds(
                fenced(
                    "@@ -1 +1 @@",
                    "-a",
                    "+b",
                    "--- a/next",
                ),
            ),
        )
    }

    /** Agent-written counts can be anything; an `Long.MAX_VALUE` count must bound the hunk, not trap. */
    @Test
    fun maximalHunkCountsDoNotOverflow() {
        assertEquals(
            listOf(
                MarkdownDiffLineKind.Hunk,
                MarkdownDiffLineKind.Removed,
                MarkdownDiffLineKind.Added,
                MarkdownDiffLineKind.Removed,
            ),
            kinds(
                fenced(
                    "@@ -1,9223372036854775807 +1,9223372036854775807 @@",
                    "-a",
                    "+b",
                    "--- c",
                ),
            ),
        )
    }

    /**
     * LLMs write a bare `@@`: no counts bound the hunk, so prefix rules apply and a `--- `/`+++ `
     * pair reads as the next file's headers.
     */
    @Test
    fun bareHunkHeaderFallsBackToPrefixRules() {
        val document = MarkdownDiffFormatter.parse(
            fenced(
                "--- a/x",
                "+++ b/x",
                "@@",
                " context",
                "-removed",
                "+added",
                "--- a/y",
                "+++ b/y",
                "@@",
                "-- sql comment",
                "+new",
            ),
        )

        assertEquals(
            listOf(
                MarkdownDiffLineKind.FileHeader, MarkdownDiffLineKind.FileHeader, MarkdownDiffLineKind.Hunk,
                MarkdownDiffLineKind.Context, MarkdownDiffLineKind.Removed, MarkdownDiffLineKind.Added,
                MarkdownDiffLineKind.FileHeader, MarkdownDiffLineKind.FileHeader, MarkdownDiffLineKind.Hunk,
                MarkdownDiffLineKind.Removed, MarkdownDiffLineKind.Added,
            ),
            document.lines.map { it.kind },
        )
        assertEquals(2, document.additions)
        assertEquals(2, document.deletions)
    }

    @Test
    fun noNewlineMarkerCountsTowardNeitherSide() {
        val document = MarkdownDiffFormatter.parse(
            fenced(
                "@@ -1 +1 @@",
                "-old",
                "\\ No newline at end of file",
                "+new",
                "\\ No newline at end of file",
            ),
        )

        assertEquals(
            listOf(
                MarkdownDiffLineKind.Hunk,
                MarkdownDiffLineKind.Removed,
                MarkdownDiffLineKind.Note,
                MarkdownDiffLineKind.Added,
                MarkdownDiffLineKind.Note,
            ),
            document.lines.map { it.kind },
        )
        assertEquals(1, document.additions)
        assertEquals(1, document.deletions)
    }

    @Test
    fun diffWithoutHunkHeadersUsesPrefixRules() {
        val document = MarkdownDiffFormatter.parse(
            fenced(
                "--- a/file",
                "+++ b/file",
                " keep",
                "-gone",
                "+here",
            ),
        )

        assertEquals(
            listOf(
                MarkdownDiffLineKind.FileHeader, MarkdownDiffLineKind.FileHeader, MarkdownDiffLineKind.Context,
                MarkdownDiffLineKind.Removed, MarkdownDiffLineKind.Added,
            ),
            document.lines.map { it.kind },
        )
        assertEquals(1, document.additions)
        assertEquals(1, document.deletions)
    }

    @Test
    fun crlfInputSplitsIntoLinesWithoutCarriageReturns() {
        val document = MarkdownDiffFormatter.parse("@@ -1 +1 @@\r\n-a\r\n+b")

        assertEquals(
            listOf(MarkdownDiffLineKind.Hunk, MarkdownDiffLineKind.Removed, MarkdownDiffLineKind.Added),
            document.lines.map { it.kind },
        )
        assertEquals(listOf("@@ -1 +1 @@", "-a", "+b"), document.lines.map { it.text })
    }

    /**
     * Only a settled diff or patch fence within the highlighter's size guards is styled;
     * everything else keeps today's plain code block.
     */
    @Test
    fun documentStylesOnlySettledDiffFencesWithinSizeGuards() {
        val diff = "@@ -1 +1 @@\n-a\n+b"

        assertNotNull(MarkdownDiffFormatter.document(diff, language = "diff", isStreaming = false))
        assertNotNull(MarkdownDiffFormatter.document(diff, language = "Patch", isStreaming = false))
        assertNull(MarkdownDiffFormatter.document(diff, language = "diff", isStreaming = true))
        assertNull(MarkdownDiffFormatter.document(diff, language = "swift", isStreaming = false))
        assertNull(MarkdownDiffFormatter.document(diff, language = null, isStreaming = false))

        val tooManyLines = List(MarkdownDiffFormatter.MAX_LINES + 1) { "+x" }.joinToString("\n")
        assertNull(MarkdownDiffFormatter.document(tooManyLines, language = "diff", isStreaming = false))

        val longLine = "+" + "x".repeat(MarkdownDiffFormatter.MAX_LINE_LENGTH)
        assertNull(MarkdownDiffFormatter.document(longLine, language = "diff", isStreaming = false))
    }

    @Test
    fun longDiffCollapsesToTheFirstEightyLinesUntilExpanded() {
        val long = MarkdownDiffFormatter.parse(
            List(MarkdownDiffFormatter.COLLAPSED_LINE_LIMIT + 1) { "+x" }.joinToString("\n"),
        )
        assertTrue(long.isCollapsible)
        assertEquals(80, long.visibleLines(showingAll = false).size)
        assertEquals(81, long.visibleLines(showingAll = true).size)
        assertEquals(81, long.additions)

        val short = MarkdownDiffFormatter.parse(
            List(MarkdownDiffFormatter.COLLAPSED_LINE_LIMIT) { "+x" }.joinToString("\n"),
        )
        assertFalse(short.isCollapsible)
        assertEquals(80, short.visibleLines(showingAll = false).size)
    }

    @Test
    fun isDiffLanguageReadsOnlyTheFenceLanguage() {
        assertTrue(MarkdownDiffFormatter.isDiffLanguage("diff"))
        assertTrue(MarkdownDiffFormatter.isDiffLanguage("  Patch "))
        assertTrue(MarkdownDiffFormatter.isDiffLanguage("diff title=foo"))
        assertFalse(MarkdownDiffFormatter.isDiffLanguage("swift"))
        assertFalse(MarkdownDiffFormatter.isDiffLanguage(null))
        assertFalse(MarkdownDiffFormatter.isDiffLanguage("   "))
    }
}
