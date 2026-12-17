package com.uzairansar.hermex.ui.git

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.model.GitReviewFile
import com.uzairansar.hermex.core.model.GitReviewListResponse
import com.uzairansar.hermex.core.model.GitStatusResponse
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Pure This Branch mapping and gating (#1386), mirroring iOS `HermesGitClient.branchReview`,
 * `GitWorkspaceViewModel.showsScopePicker` and `HermesGitClient.diff(for:in:)`.
 */
class GitBranchReviewPolicyTest {
    @Test
    fun onlyAHermesRepositoryOffersThisBranch() {
        assertTrue(GitBranchReviewPolicy.showsScopePicker(isHermes = true, hasRepository = true))
        assertFalse(GitBranchReviewPolicy.showsScopePicker(isHermes = false, hasRepository = true))
        assertFalse(GitBranchReviewPolicy.showsScopePicker(isHermes = true, hasRepository = false))
        assertFalse(GitBranchReviewPolicy.showsScopePicker(isHermes = false, hasRepository = false))
    }

    @Test
    fun branchRowsKeepOnlyPathAndCountsAndNullBaseWhenNoneFound() {
        val review = GitBranchReviewPolicy.review(
            summary = GitStatusResponse(branch = "feature/x", detached = true),
            changes = GitReviewListResponse(
                base = "1a2b3c",
                files = listOf(
                    GitReviewFile(path = "Sources/New.swift", added = 12, removed = 0, status = "M", staged = false),
                    GitReviewFile(path = "Old.swift", added = 0, removed = 7, status = "M", staged = false),
                    GitReviewFile(path = "", added = 1, removed = 1),
                    GitReviewFile(path = null, added = 1, removed = 1),
                ),
            ),
        )
        assertEquals("feature/x", review.branch)
        assertEquals("1a2b3c", review.base)
        assertTrue(review.detached)
        assertEquals(listOf("Sources/New.swift", "Old.swift"), review.files.map { it.path })
        assertEquals(listOf(12, 0), review.files.map { it.additions })
        assertEquals(listOf(0, 7), review.files.map { it.deletions })
        assertEquals(12, review.totalAdditions)
        assertEquals(7, review.totalDeletions)
        // The host marks every row `M` and `staged: false`; that says nothing about the change.
        assertTrue(review.files.all { it.status == null && it.staged == null && it.untracked == null })

        val noBase = GitBranchReviewPolicy.review(
            summary = GitStatusResponse(branch = null, detached = false),
            changes = GitReviewListResponse(base = "", files = emptyList()),
        )
        assertNull(noBase.base)
        assertEquals(GitBranchReviewPolicy.BranchEmptyState.NoBaseBranch, GitBranchReviewPolicy.emptyState(noBase))
        assertEquals(
            GitBranchReviewPolicy.BranchEmptyState.NoChanges,
            GitBranchReviewPolicy.emptyState(review),
        )
    }

    @Test
    fun rowPathAnchorsPathsAndRefusesAnUnmatchedSymlinkFolder() {
        assertEquals(
            "App.swift",
            GitRowPathPolicy.rowPath("/tmp/app/App.swift", folder = "/private/tmp/app", root = "/private/tmp/app"),
        )
        assertEquals(
            "Sources/Model.swift",
            GitRowPathPolicy.rowPath("/repo/Sources/Model.swift", folder = "/repo", root = "/repo"),
        )
        assertNull(
            GitRowPathPolicy.rowPath("App.swift", folder = "/Users/me/current", root = "/Users/me/projects/app"),
        )
    }

    @Test
    fun branchDiffMapsTextBinaryAndTooLargeLikeIos() {
        val patch = "@@ -1,1 +1,1 @@\n-old\n+new\n"
        val mapped = GitBranchReviewPolicy.diff(patch, "a.kt")
        assertEquals("a.kt", mapped.path)
        assertEquals(patch, mapped.diff)
        assertEquals(false, mapped.binary)
        assertEquals(false, mapped.isTooLarge)

        val binary = GitBranchReviewPolicy.diff(
            "diff --git a/logo.png b/logo.png\nBinary files a/logo.png and b/logo.png differ\n",
            "logo.png",
        )
        assertEquals(true, binary.binary)
        assertTrue(binary.diff?.contains("Binary files") == true)

        val large = "x".repeat(GitBranchReviewPolicy.MAXIMUM_DIFF_BYTES + 1)
        val tooLarge = GitBranchReviewPolicy.diff(large, "big.txt")
        assertEquals(true, tooLarge.isTooLarge)
        assertNull(tooLarge.diff)
    }
}

/**
 * GitViewModel This Branch wiring (#1386) over a MockWebServer: the scope picker appears only on a
 * Hermes repository, the branch range reads `git/status?path=<root>` and
 * `review/list?path=<root>&scope=branch`, each diff reads `review/diff?path=<root>&file=&scope=branch`,
 * and a failed or empty answer is distinct from a clean branch.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GitViewModelBranchScopeTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private val listCode = AtomicInteger(200)
    private val listBody = AtomicReference(
        """{"base":"1a2b3c","files":[{"path":"Sources/New.swift","added":12,"removed":0,"status":"M","staged":false},{"path":"Old.swift","added":0,"removed":7,"status":"M","staged":false}]}""",
    )
    private val diffBody = AtomicReference("""{"diff":"@@ -1,1 +1,1 @@\n-old\n+new\n"}""")
    private val statusBranch = AtomicReference("feature")
    private val detached = AtomicReference(true)
    private val statusFiles = AtomicReference("[]")
    private val repo = AtomicReference("/repo")
    private val seen = mutableListOf<String>()

    private fun json(body: String, code: Int = 200) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    private fun startServer(): MockWebServer {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                synchronized(seen) {
                    seen += "${request.url.encodedPath}?${request.url.encodedQuery.orEmpty()}" +
                        " path=${request.url.queryParameter("path")}" +
                        " scope=${request.url.queryParameter("scope")}" +
                        " file=${request.url.queryParameter("file")}"
                }
                return when (request.url.encodedPath) {
                    "/api/git/status" -> if (request.url.queryParameter("path") != null) {
                        json(
                            """{"ok":true,"branch":"${statusBranch.get()}","detached":${detached.get()},"files":${statusFiles.get()},"changed":0,"ahead":0,"behind":0}""",
                        )
                    } else {
                        json(
                            """{"git":{"ok":true,"is_git":true,"branch":"main","files":${statusFiles.get()},"changed_count":0}}""",
                        )
                    }
                    "/api/git/branches" -> json("""{"ok":true,"current":"main","branches":{"current":"main","local":[],"remote":[]}}""")
                    "/api/git-info" -> json("""{"ok":true,"repo":"/repo","branch":"main"}""")
                    "/api/git/review/ship-info" -> json("""{"pr":null}""")
                    "/api/git/review/list" -> {
                        val code = listCode.get()
                        json(listBody.get(), code)
                    }
                    "/api/git/review/diff" -> json(diffBody.get())
                    else -> json("""{"error":"unexpected"}""", 404)
                }
            }
        }
        server.start()
        return server
    }

    private fun viewModel(
        server: MockWebServer,
        store: ReviewProgressStore = ReviewProgressStore(),
        isHermes: Boolean = true,
    ): GitViewModel {
        val client = HermesApiClient(server.url("/"), OkHttpClient())
        val vm = GitViewModel(
            "session-1",
            GitRepository(client),
            savedStateHandle = null,
            nowMs = { 1_000_000L },
            reviewProgressStore = store,
            isHermes = isHermes,
        )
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

    private fun requests(prefix: String): List<String> = synchronized(seen) {
        seen.filter { it.startsWith(prefix) }
    }

    @Test
    fun hermesRepositoryOffersThisBranchAndReadsTheBranchRange() = runTest {
        val server = startServer()
        try {
            val vm = viewModel(server)
            awaitState(vm, "status to load") { it.hasRepository && !it.isLoading }
            assertTrue(vm.state.value.showsScopePicker)

            vm.selectScope(GitReviewScope.Branch)
            awaitState(vm, "branch review to land") { it.branchReview != null && !it.isLoadingBranch }
            val review = vm.state.value.branchReview!!
            assertEquals(GitReviewScope.Branch, vm.state.value.scope)
            assertEquals("1a2b3c", review.base)
            assertEquals("feature", review.branch)
            assertTrue(review.detached)
            assertEquals(listOf("Sources/New.swift", "Old.swift"), review.files.map { it.path })
            assertEquals(listOf(12, 0), review.files.map { it.additions })
            assertEquals(listOf(0, 7), review.files.map { it.deletions })
            assertEquals(review.files, vm.state.value.visibleFiles)
            assertTrue(review.files.all { it.status == null && it.staged == null })

            assertTrue(
                requests("/api/git/review/list").any { it.contains("path=/repo") && it.contains("scope=branch") },
            )
            assertTrue(requests("/api/git/status").any { it.contains("path=/repo") })
            assertNull(vm.state.value.branchErrorMessage)
        } finally {
            server.close()
        }
    }

    @Test
    fun webuiRepositoryNeverOffersThisBranch() = runTest {
        val server = startServer()
        try {
            val vm = viewModel(server, isHermes = false)
            awaitState(vm, "status to load") { it.hasRepository && !it.isLoading }
            assertFalse(vm.state.value.showsScopePicker)
        } finally {
            server.close()
        }
    }

    @Test
    fun selectingABranchFileReadsItsRangeDiff() = runTest {
        val server = startServer()
        try {
            val vm = viewModel(server)
            awaitState(vm, "status to load") { it.hasRepository && !it.isLoading }
            vm.selectScope(GitReviewScope.Branch)
            awaitState(vm, "branch review") { it.branchReview != null && !it.isLoadingBranch }

            val file = vm.state.value.branchReview!!.files.first()
            vm.selectFile(file)
            awaitState(vm, "branch diff") { it.diff != null }

            assertEquals("@@ -1,1 +1,1 @@\n-old\n+new\n", vm.state.value.diff?.diff)
            val diffRequests = requests("/api/git/review/diff")
            assertTrue(diffRequests.any {
                it.contains("path=/repo") && it.contains("file=Sources/New.swift") && it.contains("scope=branch")
            })
        } finally {
            server.close()
        }
    }

    @Test
    fun failedBranchReadShowsRetryableFailureAndRetryLands() = runTest {
        listCode.set(500)
        listBody.set("""{"detail":"boom"}""")
        val server = startServer()
        try {
            val vm = viewModel(server)
            awaitState(vm, "status to load") { it.hasRepository && !it.isLoading }
            vm.selectScope(GitReviewScope.Branch)
            awaitState(vm, "branch failure") { it.branchErrorMessage != null && !it.isLoadingBranch }
            assertNull(vm.state.value.branchReview)
            assertFalse(vm.state.value.hasLoadedBranch)

            // An empty answer with no base means no base branch was found, not a failure.
            listCode.set(200)
            listBody.set("""{"base":null,"files":[]}""")
            vm.retryBranch()
            awaitState(vm, "no-base branch answer") { it.branchReview != null && !it.isLoadingBranch }
            val noBase = vm.state.value.branchReview!!
            assertNull(noBase.base)
            assertTrue(noBase.files.isEmpty())
            assertNull(vm.state.value.branchErrorMessage)
            assertEquals(GitBranchReviewPolicy.BranchEmptyState.NoBaseBranch, GitBranchReviewPolicy.emptyState(noBase))

            // A base with no committed files is a clean branch, distinct from no base.
            listBody.set("""{"base":"1a2b3c","files":[]}""")
            vm.refresh()
            awaitState(vm, "empty branch range") { it.branchReview?.base == "1a2b3c" }
            val clean = vm.state.value.branchReview!!
            assertTrue(clean.files.isEmpty())
            assertEquals(GitBranchReviewPolicy.BranchEmptyState.NoChanges, GitBranchReviewPolicy.emptyState(clean))
        } finally {
            server.close()
        }
    }

    @Test
    fun branchProgressIsPrunedOnlyInItsOwnRangeScope() = runTest {
        statusFiles.set("""[{"path":"Gone.swift","additions":1,"deletions":0}]""")
        val server = startServer()
        try {
            val store = ReviewProgressStore()
            val branchScope = progressScope(gitReviewScope("session-1"), GitReviewScope.Branch, "1a2b3c")
            val uncommittedScope = gitReviewScope("session-1")
            store.update("Sources/New.swift", branchScope) { it.copy(isCollapsed = true) }
            store.update("Gone.swift", branchScope) { it.copy(isCollapsed = true) }
            store.update("Gone.swift", uncommittedScope) { it.copy(isCollapsed = true) }

            val vm = viewModel(server, store)
            awaitState(vm, "status to load") { it.hasRepository && !it.isLoading }
            // The working tree's status never prunes branch progress.
            assertEquals(setOf("Sources/New.swift", "Gone.swift"), store.files(branchScope).keys)

            vm.selectScope(GitReviewScope.Branch)
            awaitState(vm, "branch review") { it.branchReview != null && !it.isLoadingBranch }
            assertEquals(setOf("Sources/New.swift"), store.files(branchScope).keys)
            assertEquals(setOf("Gone.swift"), store.files(uncommittedScope).keys)
        } finally {
            server.close()
        }
    }
}
