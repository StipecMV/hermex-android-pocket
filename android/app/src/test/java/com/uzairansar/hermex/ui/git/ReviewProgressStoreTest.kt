package com.uzairansar.hermex.ui.git

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.model.GitDiffResponse
import com.uzairansar.hermex.core.model.GitFileChange
import com.uzairansar.hermex.core.model.GitStatusResponse
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.data.repository.GitRepository
import com.uzairansar.hermex.ui.chat.ChatGitViewModel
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * iOS `ReviewProgressStore` and `ReviewDiffProgress` parity (#355): per-file folds and viewed
 * marks keyed by repository/range scope, persisted only in memory, pruned only by a complete
 * status read, and vouched for by the patch hash of a loaded text diff.
 */
class ReviewProgressStoreTest {
    private fun file(
        path: String,
        additions: Int? = 1,
        deletions: Int? = 1,
        staged: Boolean? = null,
    ) = GitFileChange(path = path, additions = additions, deletions = deletions, staged = staged)

    private fun diff(
        text: String?,
        binary: Boolean? = null,
        tooLarge: Boolean? = null,
        error: String? = null,
    ) = GitDiffResponse(diff = text, binary = binary, tooLarge = tooLarge, error = error)

    private val smallDiff = """
        @@ -1,1 +1,1 @@
        -old
        +new
    """.trimIndent() + "\n"

    @Test
    fun updateKeepsProgressPerFileAndScope() {
        val store = ReviewProgressStore()
        store.update("a.kt", "webui|s1") { it.copy(isCollapsed = true) }
        store.update("a.kt", "webui|s1") { it.copy(viewedPatch = 42) }

        assertEquals(
            ReviewProgressStore.FileProgress(isCollapsed = true, viewedPatch = 42),
            store.files("webui|s1")["a.kt"],
        )
        assertTrue(store.files("webui|s2").isEmpty())
    }

    @Test
    fun pruneForgetsOnlyFilesACompleteStatusNoLongerLists() {
        val store = ReviewProgressStore()
        val scope = gitReviewScope("s1")
        store.update("a.kt", scope) { it.copy(isCollapsed = true) }
        store.update("b.kt", scope) { it.copy(isCollapsed = false, viewedPatch = 7) }
        store.update("a.kt", "webui|s2") { it.copy(isCollapsed = true) }

        store.prune(GitStatusResponse(isGit = true, files = listOf(file("a.kt"))), scope)

        assertEquals(setOf("a.kt"), store.files(scope).keys)
        assertEquals(setOf("a.kt"), store.files("webui|s2").keys)
    }

    @Test
    fun pruneIgnoresFailedCappedUnknownOrNonRepositoryLists() {
        val store = ReviewProgressStore()
        val scope = gitReviewScope("s1")
        val listed = listOf(file("a.kt"))
        store.update("a.kt", scope) { it.copy(isCollapsed = true) }

        store.prune(GitStatusResponse(isGit = true, files = null), scope)
        store.prune(GitStatusResponse(isGit = false, files = listed), scope)
        store.prune(GitStatusResponse(isGit = null, files = listed), scope)
        store.prune(GitStatusResponse(isGit = true, truncated = true, files = listed), scope)
        store.prune(GitStatusResponse(isGit = true, files = listed, error = "boom"), scope)
        store.prune(null, scope)

        assertEquals(setOf("a.kt"), store.files(scope).keys)
    }

    @Test
    fun pruneListedForgetsFilesAWholeListNoLongerNames() {
        val store = ReviewProgressStore()
        val scope = gitReviewScope("s1")
        store.update("a.kt", scope) { it.copy(isCollapsed = true) }
        store.update("b.kt", scope) { it.copy(isCollapsed = false) }

        store.pruneListed(listOf(file(" a.kt ")), scope)

        assertEquals(setOf("a.kt"), store.files(scope).keys)
    }

    @Test
    fun progressScopeMatchesIosRepositoryAndRangeKeys() {
        assertEquals("webui|s1", gitReviewScope("s1"))
        assertEquals("webui|s1", progressScope(gitReviewScope("s1"), GitReviewScope.Uncommitted))
        assertEquals("webui|s1|branch|abc", progressScope("webui|s1", GitReviewScope.Branch, "abc"))
        assertEquals("webui|s1|branch|", progressScope("webui|s1", GitReviewScope.Branch, null))
        assertEquals("webui|s1|since|def", progressScope("webui|s1", GitReviewScope.Since("def")))
    }

    @Test
    fun fileIdFallsBackToWorkspacePathAndSkipsBlankPaths() {
        assertEquals("a.kt", GitFileChange(path = " a.kt ").reviewFileId())
        assertEquals("b.kt", GitFileChange(path = "  ", workspacePath = "b.kt").reviewFileId())
        assertEquals("b.kt", GitFileChange(workspacePath = " b.kt ").reviewFileId())
        assertNull(GitFileChange(path = " ", workspacePath = "").reviewFileId())
        assertEquals("staged", GitFileChange(path = "a.kt", staged = true).reviewDiffKind())
        assertEquals("unstaged", GitFileChange(path = "a.kt", staged = false).reviewDiffKind())
    }

    @Test
    fun patchForVouchesOnlyForLoadedTextPatches() {
        val file = file("a.kt")
        assertNull(ReviewDiffProgress.patchFor(file, ReviewDiffFileState.Loading))
        assertNull(ReviewDiffProgress.patchFor(file, ReviewDiffFileState.Failed("boom")))
        assertNull(ReviewDiffProgress.patchFor(file, ReviewDiffFileState.Loaded(diff(smallDiff, binary = true))))
        assertNull(ReviewDiffProgress.patchFor(file, ReviewDiffFileState.Loaded(diff(smallDiff, tooLarge = true))))
        assertNull(ReviewDiffProgress.patchFor(file, ReviewDiffFileState.Loaded(diff(null))))

        val patch = ReviewDiffProgress.patchFor(file, ReviewDiffFileState.Loaded(diff(smallDiff)))
        assertNotNull(patch)
        assertEquals(patch, ReviewDiffProgress.patchFor(file(" a.kt "), ReviewDiffFileState.Loaded(diff(smallDiff))))
        assertNotEquals(patch, ReviewDiffProgress.patchFor(file, ReviewDiffFileState.Loaded(diff("$smallDiff "))))
        assertNotEquals(
            patch,
            ReviewDiffProgress.patchFor(file("a.kt", staged = true), ReviewDiffFileState.Loaded(diff(smallDiff))),
        )
    }

    @Test
    fun togglingViewedFoldsTheFileAndStoresThePatch() {
        val files = listOf(file("a.kt"), file("b.kt"))
        val scope = gitReviewScope("s1")
        val store = ReviewProgressStore()
        val progress = ReviewDiffProgress(files, initialFileId = null, store = store, scope = scope)
        val patch = ReviewDiffProgress.patchFor(file("a.kt"), ReviewDiffFileState.Loaded(diff(smallDiff)))!!
        progress.apply(
            states = mapOf(
                "a.kt" to ReviewDiffFileState.Loaded(diff(smallDiff)),
                "b.kt" to ReviewDiffFileState.Loading,
            ),
            patches = mapOf("a.kt" to patch),
        )

        progress.toggleViewed("a.kt")

        assertTrue("a.kt" in progress.viewedFileIDs)
        assertTrue("a.kt" in progress.collapsedFileIDs)
        assertEquals(
            ReviewProgressStore.FileProgress(isCollapsed = true, viewedPatch = patch),
            store.files(scope)["a.kt"],
        )

        // Un-viewing clears the patch mark but leaves the file folded, as iOS does.
        progress.toggleViewed("a.kt")

        assertFalse("a.kt" in progress.viewedFileIDs)
        assertTrue("a.kt" in progress.collapsedFileIDs)
        assertEquals(
            ReviewProgressStore.FileProgress(isCollapsed = true, viewedPatch = null),
            store.files(scope)["a.kt"],
        )
    }

    @Test
    fun storedMarkHidesUntilItsPatchLoadsAndClearsOnADifferentPatch() {
        val files = listOf(file("a.kt"), file("b.kt"))
        val scope = gitReviewScope("s1")
        val store = ReviewProgressStore()
        val patch = ReviewDiffProgress.patchFor(file("a.kt"), ReviewDiffFileState.Loaded(diff(smallDiff)))!!
        store.update("a.kt", scope) { it.copy(isCollapsed = true, viewedPatch = patch) }

        // Reopening the review reads the stored fold, but no viewed mark until a patch lands.
        val reopened = ReviewDiffProgress(files, initialFileId = null, store = store, scope = scope)
        assertEquals(setOf("a.kt"), reopened.collapsedFileIDs)
        assertTrue(reopened.viewedFileIDs.isEmpty())

        // A refresh's first publish has no loaded patch: the mark stays stored but hidden.
        reopened.apply(
            states = mapOf(
                "a.kt" to ReviewDiffFileState.Loading,
                "b.kt" to ReviewDiffFileState.Loading,
            ),
            patches = emptyMap(),
        )
        assertTrue(reopened.viewedFileIDs.isEmpty())
        assertEquals(patch, store.files(scope)["a.kt"]?.viewedPatch)

        // The same patch lands: the mark shows again.
        reopened.apply(
            states = mapOf(
                "a.kt" to ReviewDiffFileState.Loaded(diff(smallDiff)),
                "b.kt" to ReviewDiffFileState.Loading,
            ),
            patches = mapOf("a.kt" to patch),
        )
        assertEquals(setOf("a.kt"), reopened.viewedFileIDs)

        // A changed patch clears the mark and opens the file.
        reopened.apply(
            states = mapOf(
                "a.kt" to ReviewDiffFileState.Loaded(diff("$smallDiff \n")),
                "b.kt" to ReviewDiffFileState.Loading,
            ),
            patches = mapOf("a.kt" to ReviewDiffProgress.patchFor(file("a.kt"), ReviewDiffFileState.Loaded(diff("$smallDiff \n")))!!),
        )
        assertTrue(reopened.viewedFileIDs.isEmpty())
        assertFalse("a.kt" in reopened.collapsedFileIDs)
        assertEquals(
            ReviewProgressStore.FileProgress(isCollapsed = false, viewedPatch = null),
            store.files(scope)["a.kt"],
        )
    }

    @Test
    fun toggleFileRevealAndViewedPersistUserChoices() {
        val files = listOf(file("package-lock.json"), file("b.kt"))
        val scope = gitReviewScope("s1")
        val store = ReviewProgressStore()
        val progress = ReviewDiffProgress(files, initialFileId = null, store = store, scope = scope)

        progress.toggleFile("b.kt")
        assertTrue("b.kt" in progress.collapsedFileIDs)
        assertEquals(true, store.files(scope)["b.kt"]?.isCollapsed)

        progress.toggleFile("b.kt")
        assertFalse("b.kt" in progress.collapsedFileIDs)
        assertEquals(false, store.files(scope)["b.kt"]?.isCollapsed)

        progress.reveal("b.kt")
        assertEquals(false, store.files(scope)["b.kt"]?.isCollapsed)

        val patch = ReviewDiffProgress.patchFor(file("b.kt"), ReviewDiffFileState.Loaded(diff(smallDiff)))!!
        progress.apply(
            states = mapOf(
                "package-lock.json" to ReviewDiffFileState.Loading,
                "b.kt" to ReviewDiffFileState.Loaded(diff(smallDiff)),
            ),
            patches = mapOf("b.kt" to patch),
        )
        progress.toggleViewed("b.kt")
        progress.reveal("b.kt")

        assertTrue("b.kt" in progress.viewedFileIDs)
        assertFalse("b.kt" in progress.collapsedFileIDs)
        assertEquals(
            ReviewProgressStore.FileProgress(isCollapsed = false, viewedPatch = patch),
            store.files(scope)["b.kt"],
        )
    }

    @Test
    fun defaultsFoldGeneratedAndLargeFilesOnlyOnceLoaded() {
        val files = listOf(
            file("package-lock.json"),
            file("big.kt", additions = 300, deletions = 200),
            file("small.kt"),
            file("assets/app.min.js"),
        )
        val scope = gitReviewScope("s1")
        val store = ReviewProgressStore()
        val progress = ReviewDiffProgress(files, initialFileId = null, store = store, scope = scope)

        // Loading notices stay open.
        progress.apply(
            states = files.associate { it.reviewFileId()!! to ReviewDiffFileState.Loading },
            patches = emptyMap(),
        )
        assertTrue(progress.collapsedFileIDs.isEmpty())

        // Loaded diffs fold lockfiles, generated output and changes over 400 lines.
        progress.apply(
            states = files.associate { it.reviewFileId()!! to ReviewDiffFileState.Loaded(diff(smallDiff)) },
            patches = emptyMap(),
        )
        assertEquals(setOf("package-lock.json", "big.kt", "assets/app.min.js"), progress.collapsedFileIDs)

        // A binary/large notice stays open once loaded.
        val lockfileProgress = ReviewDiffProgress(
            files = listOf(file("package-lock.json"), file("b.kt")),
            initialFileId = null,
            store = ReviewProgressStore(),
            scope = scope,
        )
        lockfileProgress.apply(
            states = mapOf(
                "package-lock.json" to ReviewDiffFileState.Loaded(diff(smallDiff, binary = true)),
                "b.kt" to ReviewDiffFileState.Loading,
            ),
            patches = emptyMap(),
        )
        assertFalse("package-lock.json" in lockfileProgress.collapsedFileIDs)
    }

    @Test
    fun defaultsSkipSingleFileTheTappedFileAndFilesWithoutStatusCountsMeasureTheirDiff() {
        val single = ReviewDiffProgress(
            files = listOf(file("package-lock.json")),
            initialFileId = null,
            store = ReviewProgressStore(),
            scope = gitReviewScope("s1"),
        )
        single.apply(
            states = mapOf("package-lock.json" to ReviewDiffFileState.Loaded(diff(smallDiff))),
            patches = emptyMap(),
        )
        assertTrue(single.collapsedFileIDs.isEmpty())

        val tapped = ReviewDiffProgress(
            files = listOf(file("package-lock.json"), file("b.kt")),
            initialFileId = "package-lock.json",
            store = ReviewProgressStore(),
            scope = gitReviewScope("s1"),
        )
        tapped.apply(
            states = mapOf(
                "package-lock.json" to ReviewDiffFileState.Loaded(diff(smallDiff)),
                "b.kt" to ReviewDiffFileState.Loading,
            ),
            patches = emptyMap(),
        )
        assertFalse("package-lock.json" in tapped.collapsedFileIDs)

        // Missing counts measure on the first loaded diff: more than 400 changed lines fold.
        val bigDiff = "@@ -1,201 +1,201 @@\n" + "-a\n+b\n".repeat(201)
        val measured = ReviewDiffProgress(
            files = listOf(file("unknown.kt", additions = null, deletions = null), file("other.kt")),
            initialFileId = null,
            store = ReviewProgressStore(),
            scope = gitReviewScope("s1"),
        )
        measured.apply(
            states = mapOf(
                "unknown.kt" to ReviewDiffFileState.Loaded(diff(bigDiff)),
                "other.kt" to ReviewDiffFileState.Loading,
            ),
            patches = emptyMap(),
        )
        assertTrue("unknown.kt" in measured.collapsedFileIDs)

        val smallMeasured = ReviewDiffProgress(
            files = listOf(file("unknown.kt", additions = null, deletions = null), file("other.kt")),
            initialFileId = null,
            store = ReviewProgressStore(),
            scope = gitReviewScope("s1"),
        )
        smallMeasured.apply(
            states = mapOf(
                "unknown.kt" to ReviewDiffFileState.Loaded(diff(smallDiff)),
                "other.kt" to ReviewDiffFileState.Loading,
            ),
            patches = emptyMap(),
        )
        assertFalse("unknown.kt" in smallMeasured.collapsedFileIDs)
    }
}

/**
 * GitViewModel's production review-progress wiring (#355): opening a file loads its patch, marking
 * it viewed folds it and writes through the shared store, and reopening the screen restores the
 * stored fold while a viewed mark waits for its patch to load again.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GitViewModelReviewProgressTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private val filesJson = AtomicReference(
        """[{"path":"a.kt","additions":1,"deletions":1},{"path":"b.kt","additions":2,"deletions":3}]""",
    )

    private fun json(body: String, code: Int = 200) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    private fun startServer(): MockWebServer {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/git/status" -> json(
                    """{"git":{"ok":true,"is_git":true,"branch":"main","files":${filesJson.get()},"changed_count":2}}""",
                )
                "/api/git/branches" -> json("""{"ok":true,"current":"main","branches":{"current":"main","local":[],"remote":[]}}""")
                "/api/git-info" -> json("""{"ok":true,"repo":"/repo","branch":"main"}""")
                "/api/git/diff" -> {
                    val path = request.url.queryParameter("path")
                    json("""{"diff":{"ok":true,"path":"$path","diff":"@@ -1,1 +1,1 @@\n-old\n+new\n"}}""")
                }
                else -> json("""{"error":"unexpected ${request.url.encodedPath}"}""", 404)
            }
        }
        server.start()
        return server
    }

    private fun viewModel(server: MockWebServer, store: ReviewProgressStore): GitViewModel {
        val client = HermesApiClient(server.url("/"), OkHttpClient())
        val vm = GitViewModel(
            "session-1",
            GitRepository(client),
            savedStateHandle = null,
            nowMs = { 1_000_000L },
            reviewProgressStore = store,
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

    @Test
    fun viewedMarkFoldsAndPersistsAcrossReopenUntilItsPatchLoads() = runTest {
        val server = startServer()
        try {
            val store = ReviewProgressStore()
            val scope = gitReviewScope("session-1")
            val vm = viewModel(server, store)
            awaitState(vm, "files and nothing selected") { it.files.size == 2 && !it.isLoading }

            vm.selectFile(GitFileChange(path = "a.kt", additions = 1, deletions = 1))
            awaitState(vm, "a.kt diff") { it.diff != null && it.selectedPath == "a.kt" }

            vm.toggleFileViewed("a.kt")
            val stored = store.files(scope)["a.kt"]
            assertNotNull(stored)
            assertEquals(true, stored?.isCollapsed)
            assertNotNull(stored?.viewedPatch)
            assertTrue("a.kt" in vm.state.value.viewedFileIds)
            assertTrue("a.kt" in vm.state.value.collapsedFileIds)

            // Reopening the screen with the same chat store restores the fold but hides the viewed
            // mark until a.kt's patch loads again.
            val reopened = viewModel(server, store)
            awaitState(reopened, "reopened files") { it.files.size == 2 && !it.isLoading }
            assertTrue("a.kt" in reopened.state.value.collapsedFileIds)
            assertTrue(reopened.state.value.viewedFileIds.isEmpty())

            reopened.selectFile(GitFileChange(path = "a.kt", additions = 1, deletions = 1))
            awaitState(reopened, "a.kt viewed again") { "a.kt" in it.viewedFileIds }
            assertNotNull(store.files(scope)["a.kt"]?.viewedPatch)
        } finally {
            server.close()
        }
    }

    @Test
    fun completeStatusReadPrunesFilesNoLongerListed() = runTest {
        val server = startServer()
        try {
            val store = ReviewProgressStore()
            val scope = gitReviewScope("session-1")
            val vm = viewModel(server, store)
            awaitState(vm, "files") { it.files.size == 2 && !it.isLoading }
            vm.selectFile(GitFileChange(path = "a.kt"))
            awaitState(vm, "a.kt diff") { it.diff != null }
            vm.toggleFileViewed("a.kt")
            assertNotNull(store.files(scope)["a.kt"])

            filesJson.set("""[{"path":"b.kt","additions":2,"deletions":3}]""")
            vm.refresh()
            awaitState(vm, "pruned list") { it.files.size == 1 && !it.isLoading }
            assertNull(store.files(scope)["a.kt"])
        } finally {
            server.close()
        }
    }

    @Test
    fun chatGitViewModelPrunesTheSharedStoreOnACompleteStatusRead() = runTest {
        filesJson.set("""[{"path":"b.kt","additions":2,"deletions":3}]""")
        val server = startServer()
        try {
            val store = ReviewProgressStore()
            val scope = gitReviewScope("session-1")
            store.update("a.kt", scope) { it.copy(isCollapsed = true) }
            store.update("b.kt", scope) { it.copy(isCollapsed = true) }
            val client = HermesApiClient(server.url("/"), OkHttpClient())
            val vm = mainDispatcherRule.trackViewModel(
                ChatGitViewModel("session-1", GitRepository(client), store),
            )
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (System.nanoTime() < deadline && vm.state.value.files.isEmpty()) Thread.sleep(10)
            assertEquals(1, vm.state.value.files.size)
            assertEquals(setOf("b.kt"), store.files(scope).keys)
        } finally {
            server.close()
        }
    }
}
