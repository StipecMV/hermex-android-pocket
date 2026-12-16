package com.uzairansar.hermex.ui.git

import com.uzairansar.hermex.core.model.GitBranchReview
import com.uzairansar.hermex.core.model.GitDiffResponse
import com.uzairansar.hermex.core.model.GitFileChange
import com.uzairansar.hermex.core.model.GitReviewListResponse
import com.uzairansar.hermex.core.model.GitStatusResponse

/**
 * Pure mapping and gating for the This Branch diff scope, mirroring iOS `GitWorkspaceViewModel`
 * (`showsScopePicker`, `loadBranch`) and `HermesGitClient` (`branchReview(summary:changes:)`,
 * `diff(_:path:kind:)`, #1386).
 */
object GitBranchReviewPolicy {
    /** Only a Hermes repository offers This Branch: webui has no branch range. */
    fun showsScopePicker(isHermes: Boolean, hasRepository: Boolean): Boolean =
        isHermes && hasRepository

    /**
     * `git/status` and the branch's `review/list` as one [GitBranchReview]. Rows keep only their
     * path and counts: the host's `M` and `staged: false` say nothing about the change.
     */
    fun review(summary: GitStatusResponse, changes: GitReviewListResponse): GitBranchReview {
        val files = changes.files.orEmpty().mapNotNull { row ->
            val path = row.path ?: return@mapNotNull null
            if (path.isEmpty()) return@mapNotNull null
            GitFileChange(path = path, additions = row.added, deletions = row.removed)
        }
        return GitBranchReview(
            files = files,
            base = changes.base?.takeIf { it.isNotEmpty() },
            branch = summary.branch,
            detached = summary.detached == true,
        )
    }

    /**
     * The branch diff endpoint's patch text as a [GitDiffResponse]: over the 512 KiB cap it is
     * too large to show, and a patch with no hunk that names a binary file difference is binary.
     * Mirrors iOS `HermesGitClient.diff(_:path:kind:)`.
     */
    fun diff(text: String?, path: String): GitDiffResponse {
        val patch = text.orEmpty()
        val tooLarge = patch.toByteArray(Charsets.UTF_8).size > MAXIMUM_DIFF_BYTES
        return GitDiffResponse(
            path = path,
            diff = if (tooLarge) null else text,
            binary = isBinary(patch),
            tooLarge = tooLarge,
        )
    }

    /** A diff with no hunk whose patch says the file is binary, as iOS `isBinary`. */
    private fun isBinary(text: String): Boolean =
        !text.contains("\n@@") &&
            text.split('\n').any { it.startsWith("Binary files ") && it.endsWith(" differ") }

    /** The empty branch range's two distinct states: no base branch, or a clean branch. */
    enum class BranchEmptyState {
        NoBaseBranch,
        NoChanges,
    }

    fun emptyState(review: GitBranchReview): BranchEmptyState =
        if (review.base == null) BranchEmptyState.NoBaseBranch else BranchEmptyState.NoChanges

    /** iOS `HermesGitClient.maximumDiffBytes`. */
    const val MAXIMUM_DIFF_BYTES = 512 * 1024
}
