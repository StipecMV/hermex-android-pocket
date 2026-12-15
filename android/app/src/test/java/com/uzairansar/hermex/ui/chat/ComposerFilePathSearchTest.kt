package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.WorkspaceEntry
import com.uzairansar.hermex.transport.HermesCalls
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Port of iOS `BotFilePathSearchTests`, `FilePathSearchTests` containment/ranking and the
 * `complete.path` call shape (`HermesMobileTests/BotFilePathTests.swift`,
 * `HermesMobileTests/FilePathSearchTests.swift`, v2.2.0).
 */
class ComposerFilePathSearchTest {
    @Test
    fun panelSearchesEveryFolderOnlyForANameOfTwoOrMoreCharacters() {
        assertEquals(
            listOf(".", "s", "src/Ch", "@file:View"),
            listOf("", "s", "src/Ch", "View").map(ComposerFilePathPolicy::panelWord),
        )
        assertEquals(
            listOf(".", "View"),
            listOf("", "View").map(ComposerFilePathPolicy::listingWord),
        )
    }

    @Test
    fun plainAndDirectiveItemsDecodeToRows() {
        val reply = Json.parseToJsonElement(
            """
            {"items": [
              {"text": "src/", "display": "src/", "meta": "dir"},
              {"text": "README.md", "display": "README.md", "meta": ""},
              {"text": "@file:research/notes.md", "display": "notes.md", "meta": "research"},
              {"text": "@folder:src/", "display": "src/", "meta": "dir"},
              {"text": ".env", "display": ".env", "meta": ""}
            ]}
            """.trimIndent(),
        ) as kotlinx.serialization.json.JsonObject

        val matches = ComposerFilePathPolicy.matchesFromReply(reply)

        assertEquals(listOf("src", "README.md", "research/notes.md", "src", ".env"), matches.map { it.path })
        assertEquals(listOf(true, false, false, true, false), matches.map { it.isDirectory })
        assertEquals("src", matches[0].name)
        assertEquals("", matches[0].parentPath)
        assertEquals("notes.md", matches[2].name)
        assertEquals("research", matches[2].parentPath)
    }

    @Test
    fun unnameableEntriesAreDropped() {
        val reply = Json.parseToJsonElement(
            """
            {"items": [
              {"text": "@diff", "display": "@diff", "meta": "git diff"},
              {"text": "@url:https://example.com", "display": "example", "meta": ""},
              {"text": "my notes.md", "display": "my notes.md", "meta": ""},
              {"text": "../secrets", "display": "..", "meta": ""},
              {"text": "/etc/hosts", "display": "hosts", "meta": ""},
              {"text": "@file:", "display": "", "meta": ""}
            ]}
            """.trimIndent(),
        ) as kotlinx.serialization.json.JsonObject

        assertTrue(ComposerFilePathPolicy.matchesFromReply(reply).isEmpty())
        assertTrue(
            ComposerFilePathPolicy.matchesFromReply(
                Json.parseToJsonElement("""{"items": null}""") as kotlinx.serialization.json.JsonObject,
            ).isEmpty(),
        )
    }

    @Test
    fun directoryListingDropsEscapeEntriesAndWhitespaceNames() {
        val entries = listOf(
            WorkspaceEntry(name = "..", path = "..", type = "dir", isDir = true),
            WorkspaceEntry(name = "escape", path = "escape", type = "symlink", targetOutsideWorkspace = true),
            WorkspaceEntry(name = "src", path = "src", type = "dir", isDir = true),
            WorkspaceEntry(name = "README.md", path = "README.md", type = "file", isDir = false),
            WorkspaceEntry(name = "My File.swift", path = "src/My File.swift", type = "file"),
        )

        val matches = ComposerFilePathPolicy.matchesFromEntries(entries, directory = ".")

        assertEquals(listOf("src", "README.md"), matches.map { it.path })
        assertTrue(matches.first().isDirectory)
        assertFalse(matches.last().isDirectory)
    }

    @Test
    fun queryThatClimbsOutOfWorkspaceIsRefused() {
        assertTrue(ComposerFilePathPolicy.climbsOutOfWorkspace("../etc"))
        assertFalse(ComposerFilePathPolicy.climbsOutOfWorkspace("src/Chat"))
        assertEquals(
            ComposerFilePathRequest(directory = "src", segment = "Ch"),
            ComposerFilePathRequest.parse("src/Ch"),
        )
        assertEquals(
            ComposerFilePathRequest(directory = ".", segment = "Ch"),
            ComposerFilePathRequest.parse("Ch"),
        )
    }

    @Test
    fun rankingMatchesTheTreeSearchTiersAndFoldersFirst() {
        val nodes = listOf(
            ComposerFilePathMatch("src/Chat", "Chat", "src", isDirectory = true),
            ComposerFilePathMatch("src/chores.md", "chores.md", "src", false),
            ComposerFilePathMatch("src/Main.swift", "Main.swift", "src", false),
        )

        assertEquals(
            listOf("src/Chat", "src/chores.md"),
            ComposerFilePathPolicy.ranked(nodes, "Ch").map { it.path },
        )
        assertEquals(
            listOf("src/Chat", "src/chores.md", "src/Main.swift"),
            ComposerFilePathPolicy.ranked(nodes, "").map { it.path },
        )
    }

    @Test
    fun completePathParamsMatchIosCallShape() {
        val params = HermesCalls.completePath(word = "@file:View", sessionId = "session-1", profile = "default")

        assertEquals("@file:View", params["word"]?.toString()?.trim('"'))
        assertEquals("session-1", params["session_id"]?.toString()?.trim('"'))
        assertEquals("default", params["profile"]?.toString()?.trim('"'))
    }
}
