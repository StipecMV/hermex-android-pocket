package com.uzairansar.hermex.ui.workspace

import com.uzairansar.hermex.core.model.WorkspaceEntry
import com.uzairansar.hermex.ui.chat.ComposerFilePathMatch
import com.uzairansar.hermex.ui.chat.ComposerFilePathPolicy
import kotlinx.serialization.json.JsonObject

/**
 * A host's file-name search over a whole workspace (#352, iOS `FileWorkspaceSearch`,
 * `FileBrowserViewModel.swift:5`): asks the host's `complete.path` for a query the loaded folder
 * can't answer. No search at all leaves the loaded folder's own filter to answer it.
 */
fun interface WorkspaceFileSearch {
    suspend fun search(query: String): List<ComposerFilePathMatch>
}

/** What Files' Workspace section shows for one query (iOS `WorkspaceSearchState`). */
sealed interface WorkspaceSearchState {
    /** The query's answer has not landed: static "Searching…" text. */
    data object Searching : WorkspaceSearchState

    /** Files the loaded folder does not already show, possibly none. */
    data class Found(val matches: List<ComposerFilePathMatch>) : WorkspaceSearchState

    /** The search failed: inline "Try Again", and the loaded folder still filters. */
    data object Unavailable : WorkspaceSearchState
}

/**
 * The latest settled workspace search, stamped with the workspace and query it answered
 * (iOS `FileBrowserViewModel.workspaceSearch`, `FileBrowserViewModel.swift:47-48`).
 */
data class WorkspaceSearchSettlement(
    val scope: String,
    val query: String,
    val state: WorkspaceSearchState,
)

/**
 * Pure policy for the workspace-wide file search: when a query asks the host at all, how its
 * `complete.path` reply becomes rows, and what state the Workspace section draws.
 *
 * Port of iOS `BotFilePathSearch.searchesEveryFolder` / `panelWord` / `matches(from:browsing:)`
 * (`HermesMobile/Features/Bots/BotFilePathSearch.swift`, v2.2.0) and
 * `FileBrowserViewModel.workspaceSearchState(for:in:hiding:)`
 * (`FileBrowserViewModel.swift:310-320`, issue #352).
 */
object WorkspaceFileSearchPolicy {
    /**
     * Whether the search asks the host for [query]: a name of two or more characters with no `/`
     * or line break; spaces are fine. A short or path-shaped query keeps the loaded folder's own
     * filter (iOS `BotFilePathSearch.searchesEveryFolder`).
     */
    fun searchesEveryFolder(query: String): Boolean =
        ComposerFilePathPolicy.searchesEveryFolder(query)

    /**
     * The `@` panel's whole-folder word for [query] (iOS `BotFilePathSearch.panelWord`): a name of
     * two or more characters asks the host's fuzzy search as `@file:name`.
     */
    fun panelWord(query: String): String = ComposerFilePathPolicy.panelWord(query)

    /**
     * The rows from one `complete.path` reply, spelled for the browser (iOS
     * `BotFilePathSearch.matches(from:browsing:)` with `browsing: true`): a query that reaches
     * Files keeps a path with whitespace, which Files opens rather than inserts as a reference.
     */
    fun matchesFromReply(reply: JsonObject): List<ComposerFilePathMatch> =
        ComposerFilePathPolicy.matchesFromReply(reply, browsing = true)

    /** Folders aren't shown: opening one would list every folder above it. */
    fun filesOnly(matches: List<ComposerFilePathMatch>): List<ComposerFilePathMatch> =
        matches.filter { !it.isDirectory }

    /**
     * The Workspace section for [query] in [scope]: null when it doesn't search (no scope, or a
     * short/path-shaped query), [WorkspaceSearchState.Searching] until this query's own answer
     * lands, then the files it found minus those [shownPaths], the loaded folder's matches,
     * already lists. An answer for another workspace never shows.
     */
    fun stateFor(
        query: String,
        scope: String?,
        settled: WorkspaceSearchSettlement?,
        shownPaths: Set<String>,
    ): WorkspaceSearchState? {
        val trimmed = query.trim()
        if (scope == null || !searchesEveryFolder(trimmed)) return null
        if (settled == null || settled.scope != scope || settled.query != trimmed) {
            return WorkspaceSearchState.Searching
        }
        val state = settled.state
        if (state !is WorkspaceSearchState.Found) return state
        return WorkspaceSearchState.Found(state.matches.filter { it.path !in shownPaths })
    }

    /** The section draws unless it has nothing to say: a found-empty answer hides it. */
    fun showsSection(state: WorkspaceSearchState?): Boolean =
        state != null && state != WorkspaceSearchState.Found(emptyList())
}

/** The loaded folder's own filter: the trimmed query appears in the row's name, path or type. */
internal fun WorkspaceEntry.matchesSearch(query: String): Boolean {
    val trimmed = query.trim()
    if (trimmed.isBlank()) return true
    return listOfNotNull(name, path, type)
        .any { it.contains(trimmed, ignoreCase = true) }
}
