package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.WorkspaceEntry
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.Locale

/** One file or folder row the composer's `@` panel offers. */
data class ComposerFilePathMatch(
    /** Workspace-relative, exactly as the server spelled it. */
    val path: String,
    val name: String,
    /** The folder the entry sits in, empty at the workspace root. */
    val parentPath: String,
    val isDirectory: Boolean,
) {
    companion object {
        const val ROOT_PATH = "."

        /** The folder the row sits in, spelled the way the panel draws it: empty at the root. */
        fun displayParentPath(path: String): String {
            val parent = parentPathOf(path)
            return if (parent == ROOT_PATH) "" else parent
        }

        fun parentPathOf(path: String): String {
            val slash = path.lastIndexOf('/')
            return if (slash < 0) ROOT_PATH else path.substring(0, slash)
        }
    }
}

/** The folder a query names and the segment it is filtering that folder by. */
data class ComposerFilePathRequest(
    val directory: String,
    val segment: String,
) {
    companion object {
        fun parse(query: String): ComposerFilePathRequest {
            val slash = query.lastIndexOf('/')
            if (slash < 0) return ComposerFilePathRequest(ComposerFilePathMatch.ROOT_PATH, query)
            val prefix = query.substring(0, slash)
            val directory = if (prefix.isEmpty()) ComposerFilePathMatch.ROOT_PATH else prefix
            return ComposerFilePathRequest(directory, query.substring(slash + 1))
        }
    }
}

/**
 * Pure policy for the composer's `@` panel: which word one `complete.path` asks the host, how its
 * reply turns into rows, and how a webui `/api/list` answer is filtered and ranked.
 *
 * Port of iOS `BotFilePathSearch` (`HermesMobile/Features/Bots/BotFilePathSearch.swift`) and the
 * pure half of `ComposerFilePathSearch` (`HermesMobile/Features/Chat/FilePathSearch.swift`),
 * v2.2.0, issue #338.
 */
object ComposerFilePathPolicy {
    /** Most rows one panel offers. */
    const val MATCH_LIMIT = 20

    /**
     * The `@` panel's word for a query. A name of two or more characters asks the host's fuzzy
     * search over the whole working folder as `@file:name`, which ranks files and folders alike
     * and skips Profile mentions. A path with `/`, a single character and the bare trigger keep
     * the one-folder listing, so `@src/` lists `src` and `@s` still offers the root's folders.
     */
    fun panelWord(query: String): String =
        if (searchesEveryFolder(query)) "@file:$query" else listingWord(query)

    /**
     * Whether [panelWord] asks the whole-folder search for [query]: a name of two or more
     * characters with no `/` or line break; spaces are fine.
     */
    fun searchesEveryFolder(query: String): Boolean =
        !query.contains('/') &&
            !query.contains('\n') &&
            !query.contains('\r') &&
            !query.any { it.isLineBreakChar() } &&
            query.trim().length >= 2

    /**
     * A one-folder listing's word: the folder the query names, filtered to entries starting with
     * its last component. The host answers only a non-empty word, and `.` is its own spelling for
     * the root.
     */
    fun listingWord(query: String): String = if (query.isEmpty()) "." else query

    /**
     * The panel rows from one `complete.path` reply.
     *
     * A listing word answers plain relative paths; the panel's fuzzy word answers the same
     * root-relative paths spelled `@file:` and `@folder:`. Directories end in `/` and carry
     * `meta: "dir"`. [browsing] keeps a path with whitespace, which Files opens rather than
     * inserts as a reference.
     */
    fun matchesFromReply(reply: JsonObject, browsing: Boolean = false): List<ComposerFilePathMatch> {
        val items = reply["items"] as? JsonArray ?: return emptyList()
        return items.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val rawText = (item["text"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            var path = rawText
            for (prefix in listOf("@file:", "@folder:")) {
                if (path.startsWith(prefix)) path = path.drop(prefix.length)
            }

            if (path.isEmpty() || path.startsWith("@")) return@mapNotNull null
            val meta = (item["meta"] as? JsonPrimitive)?.contentOrNull
            val isDirectory = meta == "dir" || path.endsWith("/")
            while (path.endsWith("/")) path = path.dropLast(1)

            if (
                path.isEmpty() ||
                path.startsWith("/") ||
                (!browsing && path.any { it.isWhitespace() }) ||
                path.split('/').contains("..")
            ) {
                return@mapNotNull null
            }

            ComposerFilePathMatch(
                path = path,
                name = path.split('/').lastOrNull() ?: path,
                parentPath = ComposerFilePathMatch.displayParentPath(path),
                isDirectory = isDirectory,
            )
        }
    }

    /**
     * A webui folder listing's rows, with the same containment rules as iOS
     * `ComposerFilePathSearch.nodes(from:in:)`: a symlink the server marked as outside the
     * workspace, a path with a `..` component, or a path containing whitespace is dropped because
     * a `@` reference could never read it back.
     */
    fun matchesFromEntries(
        entries: List<WorkspaceEntry>,
        directory: String,
    ): List<ComposerFilePathMatch> =
        entries
            .mapNotNull { entry -> matchFromEntry(entry, directory) }
            .filter { match ->
                !climbsOutOfWorkspace(match.path) && !match.path.any { it.isWhitespace() }
            }

    private fun matchFromEntry(entry: WorkspaceEntry, directory: String): ComposerFilePathMatch? {
        if (entry.targetOutsideWorkspace == true) return null
        val trimmedName = entry.name?.trim().orEmpty()
        val trimmedPath = entry.path?.trim().orEmpty()

        val path = when {
            trimmedPath.isNotEmpty() && trimmedPath != ComposerFilePathMatch.ROOT_PATH -> trimmedPath
            trimmedName.isNotEmpty() ->
                if (directory == ComposerFilePathMatch.ROOT_PATH) trimmedName else "$directory/$trimmedName"
            else -> return null
        }
        val name = if (trimmedName.isEmpty()) path.split('/').lastOrNull() ?: path else trimmedName
        return ComposerFilePathMatch(
            path = path,
            name = name,
            parentPath = ComposerFilePathMatch.displayParentPath(path),
            isDirectory = entry.isBrowsableDirectory,
        )
    }

    fun climbsOutOfWorkspace(path: String): Boolean =
        path.split('/').contains("..")

    /**
     * An empty segment is the whole folder in tree order. A typed segment is ranked by
     * [ComposerFileTreeSearch], the same scorer the workspace search field uses, so the same
     * typing finds the same file in both places.
     */
    fun ranked(matches: List<ComposerFilePathMatch>, segment: String): List<ComposerFilePathMatch> {
        if (segment.isEmpty()) {
            return matches
                .sortedWith(
                    compareBy<ComposerFilePathMatch> { !it.isDirectory }
                        .thenBy { it.name.lowercase(Locale.ROOT) }
                        .thenBy { it.name },
                )
                .take(MATCH_LIMIT)
        }

        val query = segment.lowercase(Locale.ROOT)
        return matches
            .mapNotNull { match ->
                val score = ComposerFileTreeSearch.score(
                    value = match.name.lowercase(Locale.ROOT),
                    query = query,
                    fuzzy = true,
                ) ?: return@mapNotNull null
                match to score
            }
            .sortedWith(
                compareBy<Pair<ComposerFilePathMatch, Int>> { it.second }
                    .thenBy { !it.first.isDirectory }
                    .thenBy { it.first.name.lowercase(Locale.ROOT) }
                    .thenBy { it.first.name },
            )
            .take(MATCH_LIMIT)
            .map { it.first }
    }

    private fun Char.isLineBreakChar(): Boolean =
        this == '\u0085' || this == '\u2028' || this == '\u2029' || this == '\u000B' || this == '\u000C'
}

/**
 * Port of iOS `FileTreeSearch` (`HermesMobile/Features/Workspace/FileTree.swift:173`): tokenized,
 * tiered matching for the tree search and the `@` panel. Scores are lower-is-better; a node
 * matches when every query token matches one of its path segments, or fuzzily one of its words.
 */
object ComposerFileTreeSearch {
    private val boundaryMarkers = listOf("/", "-", "_", ".")

    /** Lowercased query split on whitespace and path punctuation. */
    fun tokens(query: String): List<String> =
        query.trim().lowercase(Locale.ROOT)
            .split(Regex("""[\s/\\._-]+"""))
            .filter { it.isNotEmpty() }

    /**
     * Splits `ChatStreamCoordinator.swift` into `chat stream coordinator swift`, keeping acronym
     * runs like `HTTPServer` as `http server`.
     */
    fun splitWords(value: String): List<String> {
        val words = mutableListOf<String>()
        val current = StringBuilder()

        for (index in value.indices) {
            val character = value[index]
            if (!character.isLetterOrDigit()) {
                if (current.isNotEmpty()) {
                    words.add(current.toString())
                    current.clear()
                }
                continue
            }

            if (current.isNotEmpty() && character.isUpperCase()) {
                val previous = value[index - 1]
                val next = value.getOrNull(index + 1)
                val lowerToUpper = previous.isLowerCase() || previous.isDigit()
                val acronymEnd = previous.isUpperCase() && next?.isLowerCase() == true
                if (lowerToUpper || acronymEnd) {
                    words.add(current.toString())
                    current.clear()
                }
            }
            current.append(character)
        }

        if (current.isNotEmpty()) words.add(current.toString())
        return words.map { it.lowercase(Locale.ROOT) }
    }

    /**
     * Tiers: exact 0, prefix 2, boundary 4, substring 6, then fuzzy subsequence at 100 when
     * enabled. Each tier adds position and length penalties. Expects lowercased inputs.
     */
    fun score(value: String, query: String, fuzzy: Boolean): Int? {
        if (value.isEmpty() || query.isEmpty()) return null
        if (value == query) return 0

        val lengthPenalty = minOf(64, maxOf(0, value.length - query.length))
        if (value.startsWith(query)) return 2 + lengthPenalty

        val boundaryIndex = boundaryMarkers
            .mapNotNull { marker ->
                val index = value.indexOf(marker + query)
                if (index < 0) null else index + marker.length
            }
            .minOrNull()
        if (boundaryIndex != null) return 4 + boundaryIndex * 2 + lengthPenalty

        val substringIndex = value.indexOf(query)
        if (substringIndex >= 0) return 6 + substringIndex * 2 + lengthPenalty

        if (!fuzzy) return null
        val subsequence = subsequenceScore(query, value) ?: return null
        return 100 + subsequence
    }

    private fun subsequenceScore(query: String, value: String): Int? {
        var queryIndex = 0
        var firstMatch = -1
        var previousMatch = -1
        var gapPenalty = 0

        for (index in value.indices) {
            if (queryIndex >= query.length) break
            if (value[index] != query[queryIndex]) continue
            if (firstMatch == -1) firstMatch = index
            if (previousMatch != -1) gapPenalty += index - previousMatch - 1
            previousMatch = index
            queryIndex += 1

            if (queryIndex == query.length) {
                val spanPenalty = index - firstMatch + 1 - query.length
                val lengthPenalty = minOf(64, maxOf(0, value.length - query.length))
                return firstMatch * 2 + gapPenalty * 3 + spanPenalty + lengthPenalty
            }
        }

        return null
    }
}
