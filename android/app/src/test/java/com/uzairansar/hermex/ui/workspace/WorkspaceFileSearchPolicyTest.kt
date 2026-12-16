package com.uzairansar.hermex.ui.workspace

import com.uzairansar.hermex.ui.chat.ComposerFilePathMatch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Port of iOS `FileBrowserViewModelTests` workspace search cases
 * (`HermesMobileTests/FileBrowserViewModelTests.swift:488-590`, v2.2.0, issue #352) and the
 * policy half of `BotFilePathSearch.searchesEveryFolder` / `matches(from:browsing:)`.
 */
class WorkspaceFileSearchPolicyTest {
    private fun hit(path: String, isDirectory: Boolean = false) = ComposerFilePathMatch(
        path = path,
        name = path.split('/').last(),
        parentPath = path.substringBeforeLast('/', missingDelimiterValue = ""),
        isDirectory = isDirectory,
    )

    private fun reply(json: String): JsonObject = Json.parseToJsonElement(json) as JsonObject

    @Test
    fun onlyANameOfTwoOrMoreCharactersWithoutAPathAsksTheHost() {
        listOf("Chat", "Chat Notes", "  Ch", "src/Ch", "S", "", "line\nbreak").forEach { query ->
            assertEquals(
                "query '$query'",
                query == "Chat" || query == "Chat Notes" || query == "  Ch",
                WorkspaceFileSearchPolicy.searchesEveryFolder(query),
            )
        }
        assertEquals("@file:Chat Notes", WorkspaceFileSearchPolicy.panelWord("Chat Notes"))
        assertEquals("src/Ch", WorkspaceFileSearchPolicy.panelWord("src/Ch"))
    }

    @Test
    fun filesBrowseKeepsWhitespaceNamesAndDropsUnnameableRows() {
        val matches = WorkspaceFileSearchPolicy.matchesFromReply(
            reply(
                """
                {"items": [
                  {"text": "@file:docs/Chat Notes.md", "display": "Chat Notes.md", "meta": ""},
                  {"text": "@folder:src/", "display": "src/", "meta": "dir"},
                  {"text": "@diff", "display": "@diff", "meta": "git diff"},
                  {"text": "../secrets", "display": "..", "meta": ""},
                  {"text": "/etc/hosts", "display": "hosts", "meta": ""}
                ]}
                """.trimIndent(),
            ),
        )

        assertEquals(listOf("docs/Chat Notes.md", "src"), matches.map { it.path })
        assertEquals(listOf("Chat Notes.md", "src"), matches.map { it.name })
        assertEquals(listOf("docs", ""), matches.map { it.parentPath })
        assertEquals(listOf(false, true), matches.map { it.isDirectory })
        assertEquals(listOf("docs/Chat Notes.md"), WorkspaceFileSearchPolicy.filesOnly(matches).map { it.path })
    }

    @Test
    fun shortAndPathShapedQueriesKeepTheLoadedFolderFilter() {
        val settled = WorkspaceSearchSettlement(
            scope = "scope",
            query = "Chat",
            state = WorkspaceSearchState.Found(listOf(hit("docs/Chat Notes.md"))),
        )

        assertNull(WorkspaceFileSearchPolicy.stateFor("S", "scope", settled, emptySet()))
        assertNull(WorkspaceFileSearchPolicy.stateFor("HermesMobile/Fe", "scope", settled, emptySet()))
        assertNull(WorkspaceFileSearchPolicy.stateFor("Chat", null, settled, emptySet()))
        assertFalse(WorkspaceFileSearchPolicy.showsSection(null))
    }

    @Test
    fun anAnswerBelongsToItsQueryAndWorkspace() {
        val settled = WorkspaceSearchSettlement(
            scope = "old",
            query = "GitDiff",
            state = WorkspaceSearchState.Found(listOf(hit("GitDiff.swift"))),
        )

        assertEquals(
            WorkspaceSearchState.Found(listOf(hit("GitDiff.swift"))),
            WorkspaceFileSearchPolicy.stateFor("GitDiff", "old", settled, emptySet()),
        )
        // The same query in a moved folder searches again rather than showing the old folder's files.
        assertEquals(
            WorkspaceSearchState.Searching,
            WorkspaceFileSearchPolicy.stateFor("GitDiff", "new", settled, emptySet()),
        )
        // A newer query searches until its own answer lands.
        assertEquals(
            WorkspaceSearchState.Searching,
            WorkspaceFileSearchPolicy.stateFor("Source", "old", settled, emptySet()),
        )
        assertEquals(
            WorkspaceSearchState.Searching,
            WorkspaceFileSearchPolicy.stateFor("GitDiff", "old", null, emptySet()),
        )
    }

    @Test
    fun hitsHideTheLoadedFolderMatchesAndAnEmptyAnswerHidesTheSection() {
        val settled = WorkspaceSearchSettlement(
            scope = "scope",
            query = "Chat",
            state = WorkspaceSearchState.Found(
                listOf(hit("src/Chat/ChatView.swift"), hit("docs/Chat Notes.md")),
            ),
        )

        assertEquals(
            WorkspaceSearchState.Found(listOf(hit("docs/Chat Notes.md"))),
            WorkspaceFileSearchPolicy.stateFor(" Chat ", "scope", settled, setOf("src/Chat/ChatView.swift")),
        )
        assertTrue(
            WorkspaceFileSearchPolicy.showsSection(
                WorkspaceSearchState.Found(listOf(hit("docs/Chat Notes.md"))),
            ),
        )
        assertFalse(WorkspaceFileSearchPolicy.showsSection(WorkspaceSearchState.Found(emptyList())))
        assertTrue(WorkspaceFileSearchPolicy.showsSection(WorkspaceSearchState.Searching))
        assertTrue(WorkspaceFileSearchPolicy.showsSection(WorkspaceSearchState.Unavailable))
    }

    @Test
    fun aFailedSearchReadsAsUnavailableNotEmpty() {
        val failed = WorkspaceSearchSettlement("scope", "GitDiff", WorkspaceSearchState.Unavailable)
        val empty = WorkspaceSearchSettlement("scope", "GitDiff", WorkspaceSearchState.Found(emptyList()))

        assertEquals(
            WorkspaceSearchState.Unavailable,
            WorkspaceFileSearchPolicy.stateFor("GitDiff", "scope", failed, emptySet()),
        )
        assertEquals(
            WorkspaceSearchState.Found(emptyList()),
            WorkspaceFileSearchPolicy.stateFor("GitDiff", "scope", empty, emptySet()),
        )
    }
}
