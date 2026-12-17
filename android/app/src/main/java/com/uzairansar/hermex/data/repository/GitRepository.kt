package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.model.*
import com.uzairansar.hermex.core.network.ApiError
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
     * The checked-out branch's pull request and `gh` readiness (#1391/#1873) for
     * [repositoryRoot], read via ship-info. Mirrors iOS `try?` at the view model: every failure
     * degrades to [GitShipInfo.Unavailable].
     */
    suspend fun shipInfo(repositoryRoot: String): GitShipInfo {
        val root = repositoryRoot.trim()
        if (root.isEmpty()) return GitShipInfo.Unavailable
        return try {
            val response = client.gitShipInfo(root)
            GitShipInfo(
                ghReady = response.ghReady == true,
                pullRequest = gitPullRequest(response.pr),
            )
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            GitShipInfo.Unavailable
        }
    }

    /**
     * Creates a pull request from the repository's checked-out branch (#1873), mirroring iOS
     * `HermesGitClient.createPullRequest(expectedBranch:)`: refuses a detached HEAD or a branch
     * the host switched away from, treats `already exists` by re-reading ship-info, validates
     * the created URL as a web link, and never echoes a host path in its error.
     */
    suspend fun createPullRequest(
        repositoryRoot: String,
        expectedBranch: String? = null,
    ): GitPullRequest? {
        val root = repositoryRoot.trim()
        if (root.isEmpty()) throw GitActionException(PULL_REQUEST_FAILED_MESSAGE)
        val status = try {
            client.gitHostStatus(root)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            throw GitActionException(PULL_REQUEST_FAILED_MESSAGE)
        }
        if (status.detached == true) throw GitActionException(DETACHED_HEAD_MESSAGE)
        if (expectedBranch != null && status.branch != expectedBranch) {
            throw GitActionException(PULL_REQUEST_FAILED_MESSAGE)
        }
        val createdUrl: String?
        try {
            createdUrl = client.gitCreatePullRequest(root).url
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val detail = ((error as? ApiError.Http)?.body ?: error.message).orEmpty()
            if (detail.contains("already exists", ignoreCase = true)) {
                return shipInfo(root).pullRequest ?: throw GitActionException(PULL_REQUEST_FAILED_MESSAGE)
            }
            throw GitActionException(PULL_REQUEST_FAILED_MESSAGE)
        }
        val fallback = gitOpenPullRequest(createdUrl)
        val read = try {
            shipInfo(root).pullRequest
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
        if (read != null && (fallback == null || read.number == fallback.number)) return read
        return fallback
    }

    companion object {
        const val PULL_REQUEST_FAILED_MESSAGE =
            "GitHub did not open the pull request. Check the branch on the host."
        const val DETACHED_HEAD_MESSAGE = "Cannot push from a detached HEAD"
    }
}

/** A git action's catalogue-key message (iOS `HermesGitRefusal`, #1873). */
class GitActionException(message: String) : Exception(message)
