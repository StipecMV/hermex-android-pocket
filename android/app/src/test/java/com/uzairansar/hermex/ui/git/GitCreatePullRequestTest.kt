package com.uzairansar.hermex.ui.git

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.model.GitPullRequestState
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Create Pull Request from the Git screen (#1873, iOS `GitWorkspaceViewModel` and
 * `HermesGitClient.createPullRequest`): offered only on an attached non-default branch with
 * `ghReady` and no PR, posts the repository path, and surfaces the created or existing PR.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GitCreatePullRequestTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private fun json(body: String, code: Int = 200) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    private class Host {
        val branch = AtomicReference("dev")
        val detached = AtomicBoolean(false)
        val ghReady = AtomicBoolean(true)
        val pr = AtomicReference<String?>(null)
        val prAfterCreate = AtomicReference<String?>(null)
        val created = AtomicBoolean(false)
        val createResponse = AtomicReference<Pair<Int, String>>(
            200 to """{"url":"https://github.com/o/r/pull/12"}""",
        )
        val bodies = mutableListOf<String>()
    }

    private fun startServer(host: Host): MockWebServer {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                return when (path) {
                    "/api/git/status" -> {
                        if (request.url.queryParameter("path") != null) {
                            json(
                                """{"ok":true,"branch":"${host.branch.get()}","detached":${host.detached.get()},"files":[]}""",
                            )
                        } else {
                            json(
                                """{"git":{"ok":true,"branch":"${host.branch.get()}","detached":${host.detached.get()},"files":[],"changed_count":0}}""",
                            )
                        }
                    }
                    "/api/git/branches" -> json(
                        """{"ok":true,"current":"${host.branch.get()}","branches":{"current":"${host.branch.get()}","detached":${host.detached.get()},"local":[{"name":"main","isDefault":true},{"name":"dev","isDefault":false}],"remote":[]}}""",
                    )
                    "/api/git-info" -> json("""{"ok":true,"repo":"/repo","branch":"${host.branch.get()}"}""")
                    "/api/git/review/ship-info" -> json(
                        buildString {
                            val currentPr = if (host.created.get()) {
                                host.prAfterCreate.get() ?: host.pr.get()
                            } else {
                                host.pr.get()
                            }
                            append("""{"ghReady":${host.ghReady.get()},"pr":""")
                            append(currentPr ?: "null")
                            append("}")
                        },
                    )
                    "/api/git/review/create-pr" -> {
                        host.bodies += request.body?.utf8().orEmpty()
                        host.created.set(true)
                        val (code, body) = host.createResponse.get()
                        json(body, code)
                    }
                    else -> json("""{"error":"unexpected $path"}""", 404)
                }
            }
        }
        server.start()
        return server
    }

    private fun viewModel(server: MockWebServer): GitViewModel {
        val client = HermesApiClient(server.url("/"), OkHttpClient())
        return mainDispatcherRule.trackViewModel(
            GitViewModel("session-1", GitRepository(client), savedStateHandle = null),
        )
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
    fun createPullRequestIsOfferedOnlyOnAnAttachedNonDefaultBranchWithGitHubReadyAndNoPullRequest() = runTest {
        val host = Host()
        val server = startServer(host)
        try {
            val cases = listOf(
                Triple("dev", true, true),
                Triple("dev", false, false),
                Triple("main", true, false),
            )
            for ((branch, ghReady, expectOffered) in cases) {
                host.branch.set(branch)
                host.ghReady.set(ghReady)
                host.pr.set(null)
                host.detached.set(false)
                val vm = viewModel(server)
                vm.refresh()
                awaitState(vm, "ship-info for $branch/$ghReady") {
                    it.branch == branch && it.pullRequestBranch == branch && it.ghReady == ghReady
                }
                assertEquals("$branch ghReady=$ghReady", expectOffered, vm.state.value.canCreatePullRequest)
            }

            host.branch.set("dev")
            host.ghReady.set(true)
            host.detached.set(true)
            val detached = viewModel(server)
            detached.refresh()
            awaitState(detached, "detached ship-info") { it.branch == "dev" && it.pullRequestBranch == "dev" }
            assertFalse(detached.state.value.canCreatePullRequest)

            host.detached.set(false)
            host.pr.set("""{"number":42,"url":"https://github.com/o/r/pull/42","state":"OPEN"}""")
            val withPr = viewModel(server)
            withPr.refresh()
            awaitState(withPr, "existing PR") { it.visiblePullRequest?.number == 42 }
            assertFalse(withPr.state.value.canCreatePullRequest)
        } finally {
            server.close()
        }
    }

    @Test
    fun creatingAPullRequestPostsTheRepositoryPathAndShowsIt() = runTest {
        val host = Host()
        val server = startServer(host)
        try {
            val vm = viewModel(server)
            awaitState(vm, "create offered") { it.canCreatePullRequest }

            vm.requestCreatePullRequest()
            assertTrue(vm.state.value.showCreatePullRequestConfirm)

            vm.confirmCreatePullRequest()
            awaitState(vm, "created PR shown") { it.visiblePullRequest?.number == 12 }

            assertEquals(GitPullRequestState.OPEN, vm.state.value.visiblePullRequest?.state)
            assertEquals("Pull request open", vm.state.value.notice)
            assertFalse(vm.state.value.canCreatePullRequest)
            assertTrue(host.bodies.single().contains("\"path\":\"/repo\""))
        } finally {
            server.close()
        }
    }

    @Test
    fun anAlreadyExistingPullRequestIsShownFromShipInfo() = runTest {
        val host = Host()
        host.createResponse.set(
            400 to """{"detail":"a pull request for branch \"dev\" already exists"}""",
        )
        host.prAfterCreate.set("""{"number":9,"url":"https://github.com/o/r/pull/9","state":"OPEN"}""")
        val server = startServer(host)
        try {
            val vm = viewModel(server)
            awaitState(vm, "create offered") { it.canCreatePullRequest }

            vm.confirmCreatePullRequest()
            awaitState(vm, "existing PR shown") { it.visiblePullRequest?.number == 9 }
            assertEquals("https://github.com/o/r/pull/9", vm.state.value.visiblePullRequest?.url)
        } finally {
            server.close()
        }
    }

    @Test
    fun aRefusedCreateShowsTheGenericMessageNeverTheHostPath() = runTest {
        val host = Host()
        host.createResponse.set(
            400 to """{"detail":"gh pr create failed: no commits between main and dev in /Users/agent/projects/app"}""",
        )
        val server = startServer(host)
        try {
            val vm = viewModel(server)
            awaitState(vm, "create offered") { it.canCreatePullRequest }

            vm.confirmCreatePullRequest()
            awaitState(vm, "generic failure") { it.error != null }

            assertEquals(
                "GitHub did not open the pull request. Check the branch on the host.",
                vm.state.value.error,
            )
            assertFalse(vm.state.value.error.orEmpty().contains("/Users"))
        } finally {
            server.close()
        }
    }
}
