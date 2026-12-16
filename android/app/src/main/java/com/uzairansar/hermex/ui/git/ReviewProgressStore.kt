package com.uzairansar.hermex.ui.git

import com.uzairansar.hermex.core.model.DiffHunkParser
import com.uzairansar.hermex.core.model.DiffLineKind
import com.uzairansar.hermex.core.model.GitDiffResponse
import com.uzairansar.hermex.core.model.GitFileChange
import com.uzairansar.hermex.core.model.GitStatusResponse
import java.util.Objects

/**
 * The file key a review keeps fold and viewed progress under: the changed file's display path,
 * mirroring iOS `GitFile.id` (`stablePath`). Trimmed so `" a.kt "` and `"a.kt"` are the same file.
 */
internal fun GitFileChange.reviewFileId(): String? =
    listOfNotNull(path, workspacePath)
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() }

/** The diff kind a file's review reads, mirroring iOS `GitFile.preferredDiffKind`. */
internal fun GitFileChange.reviewDiffKind(): String =
    if (staged == true) "staged" else "unstaged"

/**
 * The repository a chat's review progress is kept under, mirroring iOS
 * `WebUIGitClient.reviewScope`. Android's git routes (`/api/git/...?session_id=`) are the webui
 * session routes, so the session is the whole scope.
 */
fun gitReviewScope(sessionId: String): String = "webui|$sessionId"

/**
 * Which changes a review reads, mirroring iOS `GitReviewScope`: the working tree's uncommitted
 * ones, what a branch committed since its base, or a turn's range since its base.
 */
sealed interface GitReviewScope {
    object Uncommitted : GitReviewScope
    object Branch : GitReviewScope
    data class Since(val base: String) : GitReviewScope
}

/**
 * The `ReviewProgressStore` key for a review in [scope], mirroring iOS
 * `GitDataClient.progressScope(_:base:)`: [reviewScope] for uncommitted changes; for a branch,
 * that key with the merge-base its rows were read against; for a turn's range, that key with its
 * base. So no range's progress or pruning reaches another's, and a moved base starts afresh.
 */
fun progressScope(reviewScope: String, scope: GitReviewScope, base: String? = null): String =
    when (scope) {
        GitReviewScope.Uncommitted -> reviewScope
        GitReviewScope.Branch -> "$reviewScope|branch|${base ?: ""}"
        is GitReviewScope.Since -> "$reviewScope|since|${scope.base}"
    }

/**
 * A chat's review progress (iOS `ReviewProgressStore`): the files the user folded or opened and
 * the patches they marked viewed, per repository scope, so the git screen and a turn's diff
 * reopen where the user left them. The app owns one in memory: closing the chat or switching
 * servers drops it when the process ends, and nothing here is persisted or logged. The storage
 * shape is iOS's: scope -> file id -> [ReviewFileProgress].
 *
 * A turn's diff shows only some of the changes, so a file is forgotten only when a complete
 * status read no longer lists it ([prune]).
 */
class ReviewProgressStore {
    /** iOS `ReviewProgressStore.FileProgress`. */
    data class FileProgress(
        /** The user's own fold (true) or unfold (false); nil leaves the file to its default. */
        val isCollapsed: Boolean? = null,
        /**
         * The patch the user marked viewed (`ReviewDiffProgress.patchFor`); nil when unviewed, or
         * marked before a patch had loaded.
         */
        val viewedPatch: Int? = null,
    )

    private val scopes: MutableMap<String, MutableMap<String, FileProgress>> = mutableMapOf()

    fun files(scope: String): Map<String, FileProgress> = scopes[scope]?.toMap() ?: emptyMap()

    fun update(fileId: String, scope: String, change: (FileProgress) -> FileProgress) {
        val files = scopes.getOrPut(scope) { mutableMapOf() }
        files[fileId] = change(files[fileId] ?: FileProgress())
    }

    /**
     * Forgets the files a successful, complete status read no longer lists. A failed read, a
     * capped or unknown list, or a folder outside a repository proves nothing.
     */
    fun prune(status: GitStatusResponse?, scope: String) {
        val loaded = status ?: return
        if (loaded.error != null || loaded.isGit != true || loaded.truncated == true) return
        val files = loaded.files ?: return
        pruneListed(files, scope)
    }

    /**
     * Forgets the files a whole list of [scope]'s changes no longer names, as a branch's
     * `review/list` is.
     */
    fun pruneListed(files: List<GitFileChange>, scope: String) {
        val listed = files.mapNotNull { it.reviewFileId() }.toSet()
        val current = scopes[scope] ?: return
        scopes[scope] = current.filterKeys { it in listed }.toMutableMap()
    }
}

/** What the host knows about one file's diff while the review is on screen. */
sealed interface ReviewDiffFileState {
    object Loading : ReviewDiffFileState
    data class Loaded(val diff: GitDiffResponse) : ReviewDiffFileState
    data class Failed(val message: String) : ReviewDiffFileState
}

/**
 * One open review's folds and viewed marks (iOS `ReviewDiffProgress`): the diff screen's render
 * state, written through to the chat's [ReviewProgressStore]. It opens with the stored choices,
 * except that the file the user tapped reads open without changing what is stored, and a stored
 * viewed mark shows only while its file's patch in the current load matches, so a refresh hides
 * it until the patch loads again; a different patch clears the mark and opens the file. Marking a
 * file viewed folds it; un-viewing leaves it folded. Files the user hasn't chosen for take
 * [ReviewDiffDefaultCollapse].
 */
class ReviewDiffProgress(
    files: List<GitFileChange>,
    initialFileId: String?,
    private val store: ReviewProgressStore,
    private val scope: String?,
) {
    var collapsedFileIDs: Set<String> = emptySet()
        private set
    var viewedFileIDs: Set<String> = emptySet()
        private set
    private val defaults = ReviewDiffDefaultCollapse(files, initialFileId)
    /** The latest publish's patch per file; a file still loading, failed, binary or too large has none. */
    private var patches: Map<String, Int> = emptyMap()

    init {
        if (scope != null) {
            val stored = store.files(scope)
            for (file in files) {
                val fileId = file.reviewFileId() ?: continue
                val isCollapsed = stored[fileId]?.isCollapsed ?: continue
                defaults.settle(fileId)
                if (isCollapsed && fileId != initialFileId) {
                    collapsedFileIDs = collapsedFileIDs + fileId
                }
            }
        }
    }

    fun toggleFile(fileId: String) {
        defaults.settle(fileId)
        val isCollapsed = fileId !in collapsedFileIDs
        collapsedFileIDs = if (isCollapsed) collapsedFileIDs + fileId else collapsedFileIDs - fileId
        val scope = scope ?: return
        store.update(fileId, scope) { it.copy(isCollapsed = isCollapsed) }
    }

    /**
     * Opens a file the user jumped to. It counts as their choice, so no default refolds it, and
     * its viewed mark stays.
     */
    fun reveal(fileId: String) {
        defaults.settle(fileId)
        collapsedFileIDs = collapsedFileIDs - fileId
        val scope = scope ?: return
        store.update(fileId, scope) { it.copy(isCollapsed = false) }
    }

    fun toggleViewed(fileId: String) {
        defaults.settle(fileId)
        val isViewed = fileId !in viewedFileIDs
        viewedFileIDs = if (isViewed) viewedFileIDs + fileId else viewedFileIDs - fileId
        if (isViewed) {
            collapsedFileIDs = collapsedFileIDs + fileId
        }
        val scope = scope ?: return
        // A mark made before the patch loaded vouches for nothing, so only this review shows it.
        val patch = if (isViewed) patches[fileId] else null
        val isCollapsed = fileId in collapsedFileIDs
        store.update(fileId, scope) {
            it.copy(viewedPatch = patch, isCollapsed = isCollapsed)
        }
    }

    /**
     * Takes the loader's latest file states and the patches loaded so far, checking each stored
     * viewed mark against them before the defaults fold anything. A file without a patch yet
     * (loading, failed, binary or too large) hides its mark and keeps it stored.
     */
    fun apply(states: Map<String, ReviewDiffFileState>, patches: Map<String, Int>) {
        val scope = scope
        if (scope != null) {
            for ((fileId, stored) in store.files(scope)) {
                val viewedPatch = stored.viewedPatch ?: continue
                val patch = patches[fileId]
                if (patch == null) {
                    viewedFileIDs = viewedFileIDs - fileId
                    continue
                }
                if (viewedPatch == patch) {
                    viewedFileIDs = viewedFileIDs + fileId
                    continue
                }
                viewedFileIDs = viewedFileIDs - fileId
                collapsedFileIDs = collapsedFileIDs - fileId
                defaults.settle(fileId)
                store.update(fileId, scope) { ReviewProgressStore.FileProgress(isCollapsed = false, viewedPatch = null) }
            }
        }
        this.patches = patches
        val collapsed = collapsedFileIDs.toMutableSet()
        defaults.apply(states, collapsed)
        collapsedFileIDs = collapsed
    }

    companion object {
        /**
         * What a viewed mark vouches for, mirroring iOS `ReviewDiffProgress.patch(for:state:)`:
         * a loaded text patch with its path and kind. The loader computes it next to the file's
         * rows. Swift's `Hasher` is seeded per launch, which suits memory that dies with the chat.
         */
        fun patchFor(file: GitFileChange, state: ReviewDiffFileState): Int? {
            val diff = (state as? ReviewDiffFileState.Loaded)?.diff ?: return null
            if (diff.binary == true || diff.isTooLarge) return null
            val text = diff.diff ?: return null
            val fileId = file.reviewFileId() ?: return null
            return Objects.hash(fileId, file.reviewDiffKind(), text)
        }
    }
}

/**
 * Which files a multi-file review folds by default (iOS `ReviewDiffDefaultCollapse`): lockfiles,
 * generated output, and changes of more than [maxChangedLines] added and deleted lines, so the
 * real edits come first. A default fold covers only a loaded diff: loading, binary, too-large and
 * failed notices read in the open. A header tap or viewed toggle settles the file, so no later
 * load or refresh folds or unfolds it again.
 */
internal class ReviewDiffDefaultCollapse(
    files: List<GitFileChange>,
    initialFileId: String?,
) {
    private enum class Default {
        /** Folds whenever its loaded diff is showing. */
        Fold,

        /** Its status counts were missing, so the first loaded diff decides. */
        Measure,
    }

    /** Files the user hasn't toggled whose default folds them, or hasn't been measured yet. */
    private val defaults = mutableMapOf<String, Default>()

    init {
        // A single file, or the one the user tapped, is what they came to read.
        if (files.size > 1) {
            for (file in files) {
                val fileId = file.reviewFileId() ?: continue
                if (fileId == initialFileId) continue
                if (isGenerated(fileId)) {
                    defaults[fileId] = Default.Fold
                } else if (file.additions != null && file.deletions != null) {
                    if (file.additions + file.deletions > maxChangedLines) {
                        defaults[fileId] = Default.Fold
                    }
                } else {
                    defaults[fileId] = Default.Measure
                }
            }
        }
    }

    /** Records the user's own collapse or viewed choice; no default touches the file again. */
    fun settle(fileId: String) {
        defaults.remove(fileId)
    }

    /**
     * Folds or unfolds each defaulted file for the latest file states: folded while its loaded
     * diff shows, open while it shows a notice. A file awaiting measurement is decided by its
     * first loaded diff, counting added and deleted lines, not context.
     */
    fun apply(states: Map<String, ReviewDiffFileState>, collapsedFileIDs: MutableSet<String>) {
        if (defaults.isEmpty()) return
        for ((fileId, current) in defaults.entries.toList()) {
            when (val state = states[fileId]) {
                null, ReviewDiffFileState.Loading, is ReviewDiffFileState.Failed -> {
                    collapsedFileIDs.remove(fileId)
                }
                is ReviewDiffFileState.Loaded -> {
                    val diff = state.diff
                    if (diff.binary == true || diff.isTooLarge || diff.diff.isNullOrBlank()) {
                        collapsedFileIDs.remove(fileId)
                        continue
                    }
                    val hunks = DiffHunkParser.parse(diff.diff)
                    if (hunks.isEmpty()) {
                        collapsedFileIDs.remove(fileId)
                        continue
                    }
                    if (current == Default.Measure) {
                        val changed = hunks.sumOf { hunk -> hunk.lines.count { it.kind != DiffLineKind.Context } }
                        if (changed > maxChangedLines) {
                            defaults[fileId] = Default.Fold
                        } else {
                            defaults.remove(fileId)
                            continue
                        }
                    }
                    collapsedFileIDs.add(fileId)
                }
            }
        }
    }

    companion object {
        const val maxChangedLines = 400

        private val lockfileNames: Set<String> = setOf(
            "package-lock.json", "yarn.lock", "pnpm-lock.yaml", "Package.resolved", "Podfile.lock",
            "Gemfile.lock", "Cargo.lock", "composer.lock", "poetry.lock", "uv.lock", "go.sum",
        )
        private val generatedSuffixes = listOf(".snap", ".min.js", ".min.css", ".map")
        private val generatedDirectories: Set<String> = setOf(
            "node_modules", "dist", ".next", ".cache", "__snapshots__",
        )

        private fun isGenerated(path: String): Boolean {
            val components = path.split('/').filter { it.isNotEmpty() }
            val name = components.lastOrNull() ?: return false
            if (name in lockfileNames) return true
            val lowercased = name.lowercase()
            if (generatedSuffixes.any { lowercased.endsWith(it) }) return true
            return components.dropLast(1).any { it in generatedDirectories }
        }
    }
}
