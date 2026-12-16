package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.model.*
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.ui.git.GitBranchReviewPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

class GitRepository(private val client: HermesApiClient) {
    suspend fun info(sessionId: String): GitInfoResponse = client.gitInfo(sessionId)
    suspend fun status(sessionId: String): GitStatusResponse = client.gitStatus(sessionId)
    suspend fun branches(sessionId: String): GitBranchesResponse = client.gitBranches(sessionId)
    suspend fun diff(sessionId: String, path: String, kind: String): GitDiffResponse = client.gitDiff(sessionId, path, kind)
    suspend fun fetch(sessionId: String): GitRemoteActionResponse = client.gitFetch(sessionId)
    suspend fun pull(sessionId: String): GitRemoteActionResponse = client.gitPull(sessionId)
    suspend fun push(sessionId: String): GitRemoteActionResponse = client.gitPush(sessionId)
    suspend fun checkout(
        sessionId: String,
        ref: String,
        mode: String,
        newBranch: String? = null,
        track: Boolean? = null,
    ): GitCheckoutResponse = client.gitCheckout(sessionId, ref, mode, newBranch, track)
    suspend fun stashCheckout(
        sessionId: String,
        ref: String,
        mode: String,
        newBranch: String? = null,
        track: Boolean? = null,
    ): GitCheckoutResponse = client.gitStashCheckout(sessionId, ref, mode, newBranch, track)
    suspend fun stage(sessionId: String, paths: List<String>): GitMutationResponse = client.gitStage(sessionId, paths)
    suspend fun unstage(sessionId: String, paths: List<String>): GitMutationResponse = client.gitUnstage(sessionId, paths)
    suspend fun discard(sessionId: String, paths: List<String>, deleteUntracked: Boolean): GitMutationResponse =
        client.gitDiscard(sessionId, paths, deleteUntracked)
    suspend fun commit(sessionId: String, message: String): GitCommitResponse = client.gitCommit(sessionId, message)
    suspend fun commitSelected(sessionId: String, message: String, paths: List<String>): GitCommitResponse =
        client.gitCommitSelected(sessionId, message, paths)
    suspend fun commitMessage(sessionId: String): GitCommitMessageResponse = client.gitCommitMessage(sessionId)
    suspend fun commitMessageSelected(sessionId: String, paths: List<String>): GitCommitMessageResponse =
        client.gitCommitMessageSelected(sessionId, paths)

    /** The repository root a chat's workspace resolves to, or nil outside a repository. */
    suspend fun repositoryRoot(sessionId: String): String? =
        info(sessionId).repo?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * This Branch (#1386): `git/status` at the repository root and `review/list?scope=branch`,
     * mapped as iOS `HermesGitClient.branchReview()` does. Nil outside a repository (a blank
     * root), so the sheet shows its non-repository state rather than an empty range.
     */
    suspend fun branchReview(repositoryRoot: String): GitBranchReview? {
        val root = repositoryRoot.trim()
        if (root.isEmpty()) return null
        return coroutineScope {
            val summary = async { client.gitHostStatus(root) }
            val changes = async { client.gitReviewList(root, "branch") }
            GitBranchReviewPolicy.review(summary.await(), changes.await())
        }
    }

    /**
     * One branch row's diff over its range, `review/diff?path=<root>&file=<path>&scope=branch`
     * (iOS `HermesGitClient.diff(for:in:)`).
     */
    suspend fun branchDiff(repositoryRoot: String, path: String): GitDiffResponse {
        val root = repositoryRoot.trim()
        if (root.isEmpty()) return GitBranchReviewPolicy.diff(null, path)
        val response = client.gitReviewDiff(root, path, "branch")
        return GitBranchReviewPolicy.diff(response.diff, path)
    }

    /**
     * The checked-out branch's pull request (#1391) for [repositoryRoot], read via ship-info.
     * Mirrors iOS `try?`: a failed, timed-out or unreachable read (e.g. a webui host without the
     * ship-info route) shows no link, so every failure degrades to null.
     */
    suspend fun pullRequest(repositoryRoot: String): GitPullRequest? {
        val root = repositoryRoot.trim()
        if (root.isEmpty()) return null
        return try {
            gitPullRequest(client.gitShipInfo(root).pr)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }
}
