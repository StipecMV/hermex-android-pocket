package com.uzairansar.hermex.core.model

import java.net.URI

/**
 * The checked-out branch's pull request (#1391), as the host's `gh pr view` names it via
 * ship-info: only a number, a web link and a state. Mirrors iOS `GitPullRequest`
 * (`Models/GitWorkspace.swift:404-416`).
 */
data class GitPullRequest(
    val number: Int,
    /** Always a web page the in-app browser policy accepts (http/https + non-empty host). */
    val url: String,
    /** Nil for a state `gh` names that isn't one of these. */
    val state: GitPullRequestState?,
)

enum class GitPullRequestState {
    OPEN,
    MERGED,
    CLOSED,
}

/**
 * The host's `gh` readiness and checked-out branch PR (#1873), mirroring iOS `GitShipInfo`
 * (`Models/GitWorkspace.swift`).
 */
data class GitShipInfo(
    val ghReady: Boolean = false,
    val pullRequest: GitPullRequest? = null,
) {
    companion object {
        val Unavailable = GitShipInfo()
    }
}

/**
 * The create-pr answer's `url` as a PR link: a positive trailing PR number on a web page,
 * with state Open. Mirrors iOS `HermesGitClient.openPullRequest(at:)` (#1873).
 */
fun gitOpenPullRequest(rawUrl: String?): GitPullRequest? {
    val url = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val uri = try {
        URI(url)
    } catch (_: Exception) {
        return null
    }
    val scheme = uri.scheme?.lowercase()
    if (scheme != "http" && scheme != "https") return null
    if (uri.host.isNullOrEmpty()) return null
    val number = uri.path.orEmpty().trimEnd('/').substringAfterLast('/').toIntOrNull()
        ?.takeIf { it > 0 } ?: return null
    return GitPullRequest(number = number, url = url, state = GitPullRequestState.OPEN)
}

/**
 * `pr` as a link, only with a positive number and a web page; a state `gh` adds later is nil.
 * Mirrors iOS `HermesGitClient.pullRequest(_:)` + `InAppBrowserPolicy.opensInApp`
 * (`Features/Chat/InAppBrowserPolicy.swift:8-11`): http/https scheme and non-empty host.
 */
fun gitPullRequest(pr: GitPullRequestDto?): GitPullRequest? {
    val number = pr?.number?.takeIf { it > 0 } ?: return null
    val rawUrl = pr.url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val uri = try {
        URI(rawUrl)
    } catch (_: Exception) {
        return null
    }
    val scheme = uri.scheme?.lowercase()
    if (scheme != "http" && scheme != "https") return null
    if (uri.host.isNullOrEmpty()) return null
    val state = pr.state?.let { raw -> GitPullRequestState.entries.firstOrNull { it.name == raw } }
    return GitPullRequest(number = number, url = rawUrl, state = state)
}
