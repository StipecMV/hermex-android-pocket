package com.uzairansar.hermex.ui.git

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.model.GitPullRequestDto
import com.uzairansar.hermex.core.model.GitPullRequestState
import com.uzairansar.hermex.core.model.gitOpenPullRequest
import com.uzairansar.hermex.core.model.gitPullRequest
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.data.repository.GitRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Mapper cross-product for the ship-info `pr` object (#1391), mirroring iOS
 * `HermesGitClient.pullRequest(_:)` + `InAppBrowserPolicy.opensInApp`: only a positive
 * number and an http/https URL with a non-empty host become a link; an unknown state is nil.
 */
class GitPullRequestMapperTest {
    @Test
    fun validPrMapsWithEveryKnownState() {
        val url = "https://github.com/StipecMV/hermex-android-pocket/pull/12"
        assertEquals(
            GitPullRequestState.OPEN,
            gitPullRequest(GitPullRequestDto(number = 12, url = url, state = "OPEN"))?.state,
        )
        assertEquals(
            GitPullRequestState.MERGED,
            gitPullRequest(GitPullRequestDto(number = 12, url = url, state = "MERGED"))?.state,
        )
        assertEquals(
            GitPullRequestState.CLOSED,
            gitPullRequest(GitPullRequestDto(number = 12, url = url, state = "CLOSED"))?.state,
        )
        val pr = gitPullRequest(GitPullRequestDto(number = 1462, url = url, state = "OPEN"))
        assertEquals(1462, pr?.number)
        assertEquals(url, pr?.url)
    }

    @Test
    fun unknownOrMissingStateIsNullButLinkStillMaps() {
        val url = "https://github.com/a/b/pull/1"
        assertNull(gitPullRequest(GitPullRequestDto(number = 1, url = url, state = "DRAFT"))?.state)
        assertNull(gitPullRequest(GitPullRequestDto(number = 1, url = url, state = null))?.state)
        assertNull(gitPullRequest(GitPullRequestDto(number = 1, url = url, state = "open"))?.state)
    }

    @Test
    fun nonPositiveOrMissingNumberNeverMaps() {
        val url = "https://github.com/a/b/pull/1"
        assertNull(gitPullRequest(GitPullRequestDto(number = 0, url = url)))
        assertNull(gitPullRequest(GitPullRequestDto(number = -3, url = url)))
        assertNull(gitPullRequest(GitPullRequestDto(number = null, url = url)))
        assertNull(gitPullRequest(null))
    }

    @Test
    fun nonWebOrHostlessUrlNeverMaps() {
        assertNull(gitPullRequest(GitPullRequestDto(number = 1, url = "ftp://github.com/a/b")))
        assertNull(gitPullRequest(GitPullRequestDto(number = 1, url = "mailto:a@b.c")))
        assertNull(gitPullRequest(GitPullRequestDto(number = 1, url = "https://")))
        assertNull(gitPullRequest(GitPullRequestDto(number = 1, url = "https:///pull/1")))
        assertNull(gitPullRequest(GitPullRequestDto(number = 1, url = "")))
        assertNull(gitPullRequest(GitPullRequestDto(number = 1, url = null)))
        assertNull(gitPullRequest(GitPullRequestDto(number = 1, url = "not a url")))
        // http is accepted too, and schemes are case-insensitive (iOS lowercases).
        assertEquals(1, gitPullRequest(GitPullRequestDto(number = 1, url = "http://github.com/a"))?.number)
        assertEquals(1, gitPullRequest(GitPullRequestDto(number = 1, url = "HTTPS://github.com/a"))?.number)
    }

    @Test
    fun createdUrlMapsToAnOpenPullRequestWithItsTrailingNumber() {
        val pr = gitOpenPullRequest("https://github.com/o/r/pull/12")
        assertEquals(12, pr?.number)
        assertEquals("https://github.com/o/r/pull/12", pr?.url)
        assertEquals(GitPullRequestState.OPEN, pr?.state)
        assertNull(gitOpenPullRequest("https://github.com/o/r/pull/not-a-number"))
        assertNull(gitOpenPullRequest("ftp://github.com/o/r/pull/12"))
        assertNull(gitOpenPullRequest(null))
    }
}

/**
 * GitViewModel pull-request reads (#1391) over a MockWebServer: the webui `git-info` repo
 * path feeds ship-info; a failed read degrades to no link; the 60s freshness and force
 * semantics match iOS `refreshPullRequest`; a branch switch drops the stored link.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GitViewModelPullRequestTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private val now = AtomicLong(1_000_000L)
    private val shipInfoRequests = AtomicInteger(0)
    private val statusBranch = AtomicReference("main")
    private val shipInfoCode = AtomicInteger(200)
    private val shipInfoBody = AtomicReference("""{"pr":{"number":42,"url":"https://github.com/a/b/pull/42","state":"OPEN"}}""")
    private val repoPath = AtomicReference<String?>("/repo")

    private fun json(body: String, code: Int = 200) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    private fun startServer(): MockWebServer {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/git/status" -> json(
                    """{"git":{"ok":true,"branch":"${statusBranch.get()}","files":[],"changed_count":0}}""",
                )
                "/api/git/branches" -> json("""{"ok":true,"current":"${statusBranch.get()}","branches":{"current":"${statusBranch.get()}","local":[],"remote":[]}}""")
                "/api/git-info" -> json("""{"ok":true,"repo":${repoPath.get()?.let { "\"$it\"" } ?: "null"},"branch":"${statusBranch.get()}"}""")
                "/api/git/review/ship-info" -> {
                    shipInfoRequests.incrementAndGet()
                    val code = shipInfoCode.get()
                    if (code == 200) json(shipInfoBody.get()) else json("""{"error":"not found"}""", code)
                }
                else -> json("""{"error":"unexpected ${request.url.encodedPath}"}""", 404)
            }
        }
        server.start()
        return server
    }

    private fun viewModel(server: MockWebServer): GitViewModel {
        val client = HermesApiClient(server.url("/"), OkHttpClient())
        val vm = GitViewModel("session-1", GitRepository(client), savedStateHandle = null, nowMs = { now.get() })
        return mainDispatcherRule.trackViewModel(vm)
    }

    private fun awaitState(vm: GitViewModel, description: String, predicate: (GitUiState) -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            if (predicate(vm.state.value)) return
            Thread.sleep(10)
        }
        throw AssertionError("Timed out waiting for $description; state=${vm.state.value}")
    }

    @Test
    fun branchPullRequestLoadsFromShipInfo() = runTest {
        val server = startServer()
        try {
            val vm = viewModel(server)
            awaitState(vm, "pull request to land") { it.visiblePullRequest?.number == 42 }
            val pr = vm.state.value.visiblePullRequest
            assertEquals("https://github.com/a/b/pull/42", pr?.url)
            assertEquals(GitPullRequestState.OPEN, pr?.state)
            assertEquals("main", vm.state.value.pullRequestBranch)
            assertEquals(1, shipInfoRequests.get())
        } finally {
            server.close()
        }
    }

    @Test
    fun failedShipInfoReadShowsNoLink() = runTest {
        shipInfoCode.set(404)
        val server = startServer()
        try {
            val vm = viewModel(server)
            awaitState(vm, "pull-request read to settle") { it.pullRequestBranch == "main" }
            assertNull(vm.state.value.pullRequest)
            assertNull(vm.state.value.visiblePullRequest)
            assertEquals(1, shipInfoRequests.get())
        } finally {
            server.close()
        }
    }

    @Test
    fun blankRepoPathSkipsShipInfoRead() = runTest {
        repoPath.set("  ")
        val server = startServer()
        try {
            val vm = viewModel(server)
            awaitState(vm, "pull-request settle") { it.pullRequestBranch == "main" }
            assertNull(vm.state.value.visiblePullRequest)
            assertEquals(0, shipInfoRequests.get())
        } finally {
            server.close()
        }
    }

    @Test
    fun freshnessWindowSkipsReReadAndForceReReads() = runTest {
        val server = startServer()
        try {
            val vm = viewModel(server)
            awaitState(vm, "first read") { it.pullRequestBranch == "main" }
            assertEquals(1, shipInfoRequests.get())

            // Inside the 60s window a plain refresh stands; no second ship-info call.
            vm.refreshPullRequest()
            Thread.sleep(150)
            assertEquals(1, shipInfoRequests.get())

            // Past the window it reads again.
            now.addAndGet(61_000L)
            vm.refreshPullRequest()
            awaitState(vm, "re-read after window") { shipInfoRequests.get() == 2 }

            // Force re-reads even inside the new window (after push/switch on iOS).
            vm.refreshPullRequest(force = true)
            awaitState(vm, "forced re-read") { shipInfoRequests.get() == 3 }
        } finally {
            server.close()
        }
    }

    @Test
    fun branchSwitchDropsLinkUntilReread() = runTest {
        val server = startServer()
        try {
            val vm = viewModel(server)
            awaitState(vm, "pull request on main") { it.visiblePullRequest?.number == 42 }

            // The switch lands on a new branch; the main read must not show there, even
            // before the forced re-read for the new branch completes.
            statusBranch.set("feature")
            shipInfoBody.set("""{"pr":{"number":7,"url":"https://github.com/a/b/pull/7","state":"MERGED"}}""")
            vm.refresh()
            awaitState(vm, "branch switch with stale PR") { it.branch == "feature" && it.pullRequestBranch == "main" }
            assertNull(vm.state.value.visiblePullRequest)

            // The forced re-read for `feature` then lands its own link.
            awaitState(vm, "pull request on feature") { it.visiblePullRequest?.number == 7 }
            assertTrue(vm.state.value.visiblePullRequest?.state == GitPullRequestState.MERGED)
        } finally {
            server.close()
        }
    }

    @Test
    fun suspendedReadsStartNothing() = runTest {
        val server = startServer()
        try {
            val vm = viewModel(server)
            awaitState(vm, "first read") { it.pullRequestBranch == "main" }
            vm.suspendPullRequestReads()
            now.addAndGet(61_000L)
            vm.refreshPullRequest(force = true)
            Thread.sleep(150)
            assertEquals(1, shipInfoRequests.get())

            vm.resumePullRequestReads()
            vm.refreshPullRequest()
            awaitState(vm, "read after resume") { shipInfoRequests.get() == 2 }
        } finally {
            server.close()
        }
    }

    @Test
    fun copyLinkNoticeUsesCatalogueCopiedCopy() = runTest {
        val server = startServer()
        try {
            val vm = viewModel(server)
            awaitState(vm, "pull request") { it.visiblePullRequest?.number == 42 }
            vm.notePullRequestLinkCopied()
            assertEquals("Copied", vm.state.value.notice)
        } finally {
            server.close()
        }
    }
}
