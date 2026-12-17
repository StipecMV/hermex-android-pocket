package com.uzairansar.hermex.ui.git

import androidx.lifecycle.ViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.uzairansar.hermex.core.model.GitBranchRef
import com.uzairansar.hermex.core.model.GitBranchReview
import com.uzairansar.hermex.core.model.GitBranchesResponse
import com.uzairansar.hermex.core.model.GitCommitResponse
import com.uzairansar.hermex.core.model.GitDiffResponse
import com.uzairansar.hermex.core.model.GitFileChange
import com.uzairansar.hermex.core.model.GitMutationResponse
import com.uzairansar.hermex.core.model.GitPullRequest
import com.uzairansar.hermex.core.model.GitShipInfo
import com.uzairansar.hermex.core.network.ApiError
import com.uzairansar.hermex.core.runSuspendCatching
import com.uzairansar.hermex.data.repository.GitActionException
import com.uzairansar.hermex.data.repository.GitRepository
import com.uzairansar.hermex.ui.SavedStatePolicy
import com.uzairansar.hermex.ui.setBoundedString
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

data class GitBranchOption(
    val name: String,
    val mode: String,
    val subject: String? = null,
    val upstream: String? = null,
    val ahead: Int? = null,
    val behind: Int? = null,
    val isCurrent: Boolean = false,
    val isDefault: Boolean? = null,
) {
    val displayName: String = name.removePrefix("refs/heads/")
}


data class GitCheckoutSelection(
    val ref: String,
    val mode: String,
    val newBranch: String? = null,
    val track: Boolean = false,
) {
    val displayName: String = newBranch ?: ref.removePrefix("refs/heads/")
}

data class GitUiState(
    val branch: String? = null,
    val branches: List<GitBranchOption> = emptyList(),
    val newBranchName: String = "",
    val files: List<GitFileChange> = emptyList(),
    val changedCount: Int = 0,
    val totalAdditions: Int = 0,
    val totalDeletions: Int = 0,
    val truncated: Boolean = false,
    val selectedPath: String? = null,
    val selectedKind: String = "unstaged",
    val selectedPaths: Set<String> = emptySet(),
    val diff: GitDiffResponse? = null,
    val commitMessage: String = "",
    val messageWasTruncated: Boolean = false,
    val pushAfterCommit: Boolean = false,
    val isLoading: Boolean = true,
    val isMutating: Boolean = false,
    val pendingCheckout: GitCheckoutSelection? = null,
    val pendingDirtyCheckout: GitCheckoutSelection? = null,
    val showPushConfirm: Boolean = false,
    val showDiscardConfirm: Boolean = false,
    val pendingDiscardPaths: List<String> = emptyList(),
    val pendingDiscardDeletesFiles: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    /** The last pull-request answer (#1391); shown only via [visiblePullRequest]'s branch gate. */
    val pullRequest: GitPullRequest? = null,
    /** The branch [pullRequest] was read on; a switch drops the link at once (iOS parity). */
    val pullRequestBranch: String? = null,
    /** Whether the host's `gh` is ready on [pullRequestBranch] (#1873). */
    val ghReady: Boolean = false,
    /** The checked-out HEAD is detached, so no pull request can be created (#1873). */
    val detached: Boolean = false,
    /** Confirmation dialog for Create Pull Request (#1873). */
    val showCreatePullRequestConfirm: Boolean = false,
    /** Per-file folds and viewed marks for the open review (iOS `ReviewDiffProgress`). */
    val collapsedFileIds: Set<String> = emptySet(),
    val viewedFileIds: Set<String> = emptySet(),
    /** The selected diff scope: Uncommitted or This Branch, never a turn's range (#1386). */
    val scope: GitReviewScope = GitReviewScope.Uncommitted,
    /** Whether this repository is a Hermes host, whose review routes have a branch range. */
    val isHermes: Boolean = false,
    /** True once a real git status has loaded (`is_git == true`). */
    val hasRepository: Boolean = false,
    /** This Branch's last answer; nil until one lands, after a failed read, and outside a repo. */
    val branchReview: GitBranchReview? = null,
    val isLoadingBranch: Boolean = false,
    val branchErrorMessage: String? = null,
    val hasLoadedBranch: Boolean = false,
) {
    /** The current branch's pull request; nil when read on another branch (iOS `pullRequest`). */
    val visiblePullRequest: GitPullRequest?
        get() = if (pullRequestBranch != null && pullRequestBranch == branch) pullRequest else null

    /**
     * Whether the Git screen offers Create Pull Request (#1873, iOS
     * `GitWorkspaceViewModel.canCreatePullRequest`): GitHub is ready, the branch has no PR,
     * it is attached, and it is a local branch that is not the default branch.
     */
    val canCreatePullRequest: Boolean
        get() {
            val current = branch ?: return false
            if (pullRequestBranch != current) return false
            if (!ghReady || pullRequest != null || detached) return false
            val local = branches.firstOrNull { it.mode == "local" && it.name == current } ?: return false
            return local.isDefault == false
        }

    /** Whether the sheet offers This Branch: a Hermes repository, since webui has no branch range. */
    val showsScopePicker: Boolean
        get() = GitBranchReviewPolicy.showsScopePicker(isHermes, hasRepository)

    /** The files of the selected scope: branch rows under This Branch, else uncommitted rows. */
    val visibleFiles: List<GitFileChange>
        get() = if (scope == GitReviewScope.Branch) branchReview?.files.orEmpty() else files
}

class GitViewModel(
    private val sessionId: String,
    private val repository: GitRepository,
    private val savedStateHandle: SavedStateHandle? = null,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val reviewProgressStore: ReviewProgressStore = ReviewProgressStore(),
    private val isHermes: Boolean = false,
) : ViewModel() {
    private val baseReviewScope: String = gitReviewScope(sessionId)
    private val reviewScope: String =
        progressScope(baseReviewScope, GitReviewScope.Uncommitted)
    private var review: ReviewDiffProgress? = null
    private var uncommittedReview: ReviewDiffProgress? = null
    private var branchReviewProgress: ReviewDiffProgress? = null
    private var branchRoot: String? = null
    private var branchJob: Job? = null
    private var branchGeneration = 0L
    /** The latest loaded diff per file; cleared by a refresh, as iOS reloads every diff then. */
    private val loadedDiffs = mutableMapOf<String, GitDiffResponse>()
    private val failedDiffs = mutableMapOf<String, String>()
    private val loadedPatches = mutableMapOf<String, Int>()
    private val _state = MutableStateFlow(
        GitUiState(
            newBranchName = savedStateHandle?.get<String>(SAVED_NEW_BRANCH_NAME)
                ?.let { SavedStatePolicy.boundedInput(it) }
                .orEmpty(),
            commitMessage = savedStateHandle?.get<String>(SAVED_COMMIT_MESSAGE)
                ?.let { SavedStatePolicy.boundedInput(it) }
                .orEmpty(),
            pushAfterCommit = savedStateHandle?.get<Boolean>(SAVED_PUSH_AFTER_COMMIT) ?: false,
            isHermes = isHermes,
        ),
    )
    val state: StateFlow<GitUiState> = _state
    private var diffJob: Job? = null
    private var refreshJob: Job? = null
    private var refreshGeneration = 0L
    // Pull request (#1391), mirroring iOS `GitWorkspaceViewModel.refreshPullRequest`:
    // 60s freshness, one read in flight, a generation so only the latest read lands.
    private var pullRequestJob: Job? = null
    private var pullRequestGeneration = 0L
    private var pullRequestFreshUntilMs: Long = 0L
    private var pullRequestReadsSuspended = false

    init {
        refresh()
    }

    fun refresh(clearNotice: Boolean = true, clearError: Boolean = true) {
        if (_state.value.scope == GitReviewScope.Branch) {
            loadBranch(clearNotice = clearNotice, clearError = clearError)
            return
        }
        cancelBranchRead()
        refreshJob?.cancel()
        val generation = ++refreshGeneration
        refreshJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    isLoading = true,
                    error = if (clearError) null else it.error,
                    notice = if (clearNotice) null else it.notice,
                )
            }
            runSuspendCatching {
                coroutineScope {
                    val status = async { repository.status(sessionId) }
                    val branches = async { runSuspendCatching { repository.branches(sessionId) }.getOrNull() }
                    status.await() to branches.await()
                }
            }
                .onSuccess { (status, branches) ->
                    if (generation != refreshGeneration) return@onSuccess
                    val current = branches?.branches?.current ?: branches?.current ?: status.branch
                    val files = status.files.orEmpty()
                    val validPaths = files.mapNotNull { it.serverPath() }.toSet()
                    val previousSelection = _state.value.selectedPath to _state.value.selectedKind
                    _state.update { previous ->
                        val selectedPath = previous.selectedPath?.takeIf { it in validPaths }
                        previous.copy(
                            branch = current,
                            branches = branches.toOptions(current),
                            files = files,
                            changedCount = status.changedCount ?: files.size,
                            totalAdditions = status.totalAdditions ?: files.sumOf { file -> file.additions ?: 0 },
                            totalDeletions = status.totalDeletions ?: files.sumOf { file -> file.deletions ?: 0 },
                            truncated = status.truncated == true,
                            selectedPaths = previous.selectedPaths.intersect(validPaths),
                            selectedPath = selectedPath,
                            diff = null,
                            isLoading = false,
                            hasRepository = status.isGit == true,
                            detached = status.detached == true || branches?.branches?.detached == true,
                            error = status.error ?: if (clearError) null else previous.error,
                        )
                    }
                    if (status.error == null) {
                        // A complete status read forgets the files it no longer lists (iOS
                        // `GitWorkspaceViewModel.loadStatus` -> `ReviewProgressStore.prune`).
                        reviewProgressStore.prune(status, reviewScope)
                    }
                    loadedDiffs.clear()
                    failedDiffs.clear()
                    loadedPatches.clear()
                    val review = ReviewDiffProgress(
                        files = files,
                        initialFileId = null,
                        store = reviewProgressStore,
                        scope = reviewScope,
                    )
                    this@GitViewModel.review = review
                    uncommittedReview = review
                    publishReview()
                    if (status.error == null) {
                        previousSelection.first
                            ?.let { path -> files.firstOrNull { it.serverPath() == path } }
                            ?.let { file -> loadDiff(file, file.defaultDiffKind(), reveal = false) }
                    }
                    // A branch switch can change the PR; the first load reads it (iOS force after switch).
                    val branchChanged = _state.value.pullRequestBranch != null && _state.value.pullRequestBranch != current
                    refreshPullRequest(force = branchChanged)
                    if (_state.value.pullRequestBranch == null) refreshPullRequest()
                }
                .onFailure { error ->
                    if (error is CancellationException || generation != refreshGeneration) return@onFailure
                    _state.update { it.copy(isLoading = false, error = error.friendlyGitMessage("Could not load git status.")) }
                }
        }
    }

    /**
     * Switches the Changes sheet's scope, mirroring iOS `GitWorkspaceViewModel.scope` with its
     * `.task(id:)` load (#1386). This Branch reads on first arrival and keeps its answer until
     * refreshed; a read still out when leaving is cancelled and publishes nothing, so returning
     * after a cancelled first read asks again.
     */
    fun selectScope(scope: GitReviewScope) {
        if (scope != GitReviewScope.Uncommitted && scope != GitReviewScope.Branch) return
        if (_state.value.scope == scope) return
        if (scope != GitReviewScope.Branch) cancelBranchRead()
        val progress = if (scope == GitReviewScope.Branch) branchReviewProgress else uncommittedReview
        review = progress
        _state.update { state ->
            state.copy(
                scope = scope,
                selectedPath = null,
                selectedKind = "unstaged",
                selectedPaths = emptySet(),
                diff = null,
                error = null,
                notice = null,
                collapsedFileIds = progress?.collapsedFileIDs ?: emptySet(),
                viewedFileIds = progress?.viewedFileIDs ?: emptySet(),
            )
        }
        if (scope == GitReviewScope.Branch && !_state.value.hasLoadedBranch) {
            loadBranch()
        }
    }

    /** Retry for This Branch's "Try Again". */
    fun retryBranch() {
        if (_state.value.scope == GitReviewScope.Branch) loadBranch()
    }

    private fun cancelBranchRead() {
        branchJob?.cancel()
        branchJob = null
        branchGeneration += 1
        if (_state.value.isLoadingBranch) {
            _state.update { it.copy(isLoadingBranch = false) }
        }
    }

    /**
     * Reads This Branch (#1386), mirroring iOS `GitWorkspaceViewModel.loadBranch`: the branch
     * summary and `review/list?scope=branch`, keyed in [ReviewProgressStore] apart from the
     * working tree. A failed read drops the last answer so the sheet shows a retryable failure,
     * never a stale or empty range; a cancelled read publishes nothing.
     */
    private fun loadBranch(clearNotice: Boolean = true, clearError: Boolean = true) {
        branchJob?.cancel()
        val generation = ++branchGeneration
        branchJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    isLoadingBranch = true,
                    branchErrorMessage = null,
                    error = if (clearError) null else it.error,
                    notice = if (clearNotice) null else it.notice,
                )
            }
            runSuspendCatching {
                val root = repository.repositoryRoot(sessionId)
                if (root == null) null else root to repository.branchReview(root)
            }.onSuccess { loaded ->
                if (generation != branchGeneration) return@onSuccess
                val root = loaded?.first
                val branchReview = loaded?.second
                branchRoot = root
                branchJob = null
                if (branchReview == null) {
                    branchReviewProgress = null
                    if (_state.value.scope == GitReviewScope.Branch) review = null
                    _state.update { state ->
                        val branchState = state.copy(
                            branchReview = null,
                            hasLoadedBranch = true,
                            isLoadingBranch = false,
                            branchErrorMessage = null,
                        )
                        if (state.scope == GitReviewScope.Branch) {
                            branchState.copy(
                                selectedPath = null,
                                diff = null,
                                collapsedFileIds = emptySet(),
                                viewedFileIds = emptySet(),
                            )
                        } else {
                            branchState
                        }
                    }
                    return@onSuccess
                }
                val branchScope = progressScope(baseReviewScope, GitReviewScope.Branch, branchReview.base)
                reviewProgressStore.pruneListed(branchReview.files, branchScope)
                val progress = ReviewDiffProgress(
                    files = branchReview.files,
                    initialFileId = null,
                    store = reviewProgressStore,
                    scope = branchScope,
                )
                branchReviewProgress = progress
                if (_state.value.scope == GitReviewScope.Branch) review = progress
                loadedDiffs.clear()
                failedDiffs.clear()
                loadedPatches.clear()
                _state.update {
                    it.copy(
                        branchReview = branchReview,
                        hasLoadedBranch = true,
                        isLoadingBranch = false,
                        branchErrorMessage = null,
                        collapsedFileIds = if (it.scope == GitReviewScope.Branch) progress.collapsedFileIDs else it.collapsedFileIds,
                        viewedFileIds = if (it.scope == GitReviewScope.Branch) progress.viewedFileIDs else it.viewedFileIds,
                    )
                }
            }.onFailure { error ->
                if (error is CancellationException || generation != branchGeneration) return@onFailure
                branchJob = null
                branchReviewProgress = null
                if (_state.value.scope == GitReviewScope.Branch) review = null
                _state.update { state ->
                    val next = state.copy(
                        branchReview = null,
                        branchErrorMessage = error.friendlyGitMessage("Repository status unavailable"),
                        isLoadingBranch = false,
                    )
                    if (state.scope == GitReviewScope.Branch) {
                        next.copy(
                            selectedPath = null,
                            diff = null,
                            collapsedFileIds = emptySet(),
                            viewedFileIds = emptySet(),
                        )
                    } else {
                        next
                    }
                }
            }
        }
    }

    /**
     * Reads the branch's pull request in the background, apart from status/branches, mirroring
     * iOS `refreshPullRequest(force:)`: without `force` a read in flight or one from the last
     * [PULL_REQUEST_FRESHNESS_MS] stands; `force` re-reads after a branch switch or a push.
     * Repository root comes from the webui `git-info` repo path; a blank root, out-of-screen
     * suspension, or a failed read shows no link. The answer belongs to the branch read on.
     */
    fun refreshPullRequest(force: Boolean = false) {
        if (pullRequestReadsSuspended) return
        val branch = _state.value.branch ?: return
        if (!force) {
            if (pullRequestJob?.isActive == true) return
            if (nowMs() < pullRequestFreshUntilMs && _state.value.pullRequestBranch == branch) return
        }
        pullRequestJob?.cancel()
        val generation = ++pullRequestGeneration
        pullRequestJob = viewModelScope.launch {
            val root = runSuspendCatching { repository.info(sessionId) }.getOrNull()
                ?.repo?.trim()?.takeIf { it.isNotEmpty() }
            val shipInfo = if (root == null) GitShipInfo.Unavailable else repository.shipInfo(root)
            if (generation != pullRequestGeneration) return@launch
            pullRequestJob = null
            pullRequestFreshUntilMs = nowMs() + PULL_REQUEST_FRESHNESS_MS
            _state.update {
                it.copy(
                    pullRequest = shipInfo.pullRequest,
                    ghReady = shipInfo.ghReady,
                    pullRequestBranch = branch,
                )
            }
        }
    }

    /**
     * Stops a read still out so its answer never lands, and starts none until
     * [resumePullRequestReads]; the last answer stands (iOS `suspendPullRequestReads`, at
     * `onCleared`/off-screen granularity this screen's lifecycle offers).
     */
    fun suspendPullRequestReads() {
        pullRequestReadsSuspended = true
        pullRequestFreshUntilMs = 0L
        pullRequestJob?.cancel()
        pullRequestJob = null
        pullRequestGeneration++
    }

    /** Lets reads start again once the Git screen is back (iOS `resumePullRequestReads`). */
    fun resumePullRequestReads() {
        pullRequestReadsSuspended = false
    }

    /** Copy Link feedback: iOS copies to the pasteboard silently; the screen shows "Copied". */
    fun notePullRequestLinkCopied() {
        _state.update { it.copy(notice = "Copied") }
    }

    override fun onCleared() {
        suspendPullRequestReads()
        super.onCleared()
    }

    fun updateNewBranchName(value: String) {
        val boundedValue = SavedStatePolicy.boundedInput(value)
        savedStateHandle?.setBoundedString(SAVED_NEW_BRANCH_NAME, boundedValue)
        _state.update { it.copy(newBranchName = boundedValue, error = null) }
    }

    fun selectFile(file: GitFileChange, kind: String = file.defaultDiffKind()) {
        loadDiff(file, kind, reveal = true)
    }

    /** Folds or unfolds one file as the user's own choice (iOS `ReviewDiffProgress.toggleFile`). */
    fun toggleFileCollapsed(fileId: String) {
        if (currentReviewFiles().none { it.reviewFileId() == fileId }) return
        val review = review ?: return
        review.toggleFile(fileId)
        publishReview()
    }

    /**
     * Marks one file viewed or clears the mark (iOS `ReviewDiffProgress.toggleViewed`): marking a
     * file viewed also folds it; un-viewing leaves it folded.
     */
    fun toggleFileViewed(fileId: String) {
        if (currentReviewFiles().none { it.reviewFileId() == fileId }) return
        val review = review ?: return
        review.toggleViewed(fileId)
        publishReview()
    }

    /** Opens a file the user chose, settling its fold so no default refolds it. */
    fun revealFile(fileId: String) {
        if (currentReviewFiles().none { it.reviewFileId() == fileId }) return
        val review = review ?: return
        review.reveal(fileId)
        publishReview()
    }

    private fun loadDiff(file: GitFileChange, kind: String, reveal: Boolean) {
        val path = file.reviewFileId() ?: return
        if (reveal) {
            review?.reveal(path)
            publishReview()
        }
        val scope = _state.value.scope
        diffJob?.cancel()
        diffJob = viewModelScope.launch {
            _state.update { it.copy(selectedPath = path, selectedKind = kind, diff = null, error = null) }
            runSuspendCatching {
                if (scope == GitReviewScope.Branch) {
                    val root = branchRoot ?: throw ApiError.InvalidResponse("Repository root is unavailable.")
                    repository.branchDiff(root, path)
                } else {
                    repository.diff(sessionId, path, kind)
                }
            }
                .onSuccess { diff ->
                    if (_state.value.selectedPath != path || _state.value.selectedKind != kind) return@onSuccess
                    val diffError = diff.error
                    if (diffError == null) {
                        loadedDiffs[path] = diff
                        failedDiffs.remove(path)
                    } else {
                        failedDiffs[path] = diffError
                        loadedDiffs.remove(path)
                    }
                    val patch = ReviewDiffProgress.patchFor(file, reviewFileState(path))
                    if (patch != null) loadedPatches[path] = patch else loadedPatches.remove(path)
                    review?.apply(reviewStates(), loadedPatches)
                    val currentReview = review
                    _state.update {
                        if (it.selectedPath == path && it.selectedKind == kind) {
                            it.copy(
                                diff = diff,
                                error = diffError,
                                collapsedFileIds = currentReview?.collapsedFileIDs ?: it.collapsedFileIds,
                                viewedFileIds = currentReview?.viewedFileIDs ?: it.viewedFileIds,
                            )
                        } else {
                            it
                        }
                    }
                }
                .onFailure { error ->
                    if (error is CancellationException) return@onFailure
                    if (_state.value.selectedPath != path || _state.value.selectedKind != kind) return@onFailure
                    failedDiffs[path] = error.friendlyGitMessage("Could not load diff.")
                    loadedDiffs.remove(path)
                    loadedPatches.remove(path)
                    review?.apply(reviewStates(), loadedPatches)
                    publishReview()
                    _state.update {
                        if (it.selectedPath == path && it.selectedKind == kind) {
                            it.copy(error = error.friendlyGitMessage("Could not load diff."))
                        } else {
                            it
                        }
                    }
                }
        }
    }

    private fun publishReview() {
        val review = review ?: return
        _state.update {
            it.copy(
                collapsedFileIds = review.collapsedFileIDs,
                viewedFileIds = review.viewedFileIDs,
            )
        }
    }

    private fun reviewFileState(fileId: String): ReviewDiffFileState =
        loadedDiffs[fileId]?.let { ReviewDiffFileState.Loaded(it) }
            ?: failedDiffs[fileId]?.let { ReviewDiffFileState.Failed(it) }
            ?: ReviewDiffFileState.Loading

    private fun reviewStates(): Map<String, ReviewDiffFileState> =
        currentReviewFiles().mapNotNull { file ->
            file.reviewFileId()?.let { id -> id to reviewFileState(id) }
        }.toMap()

    private fun currentReviewFiles(): List<GitFileChange> =
        if (_state.value.scope == GitReviewScope.Branch) {
            _state.value.branchReview?.files.orEmpty()
        } else {
            _state.value.files
        }

    fun togglePathSelection(file: GitFileChange) {
        val path = file.serverPath() ?: return
        _state.update { state ->
            val selected = state.selectedPaths.toMutableSet()
            if (!selected.add(path)) selected.remove(path)
            state.copy(selectedPaths = selected, error = null, notice = null)
        }
    }

    fun clearSelection() {
        _state.update { it.copy(selectedPaths = emptySet(), error = null) }
    }

    fun updateCommitMessage(value: String) {
        val boundedValue = SavedStatePolicy.boundedInput(value)
        savedStateHandle?.setBoundedString(SAVED_COMMIT_MESSAGE, boundedValue)
        _state.update { it.copy(commitMessage = boundedValue, messageWasTruncated = false) }
    }

    fun updatePushAfterCommit(value: Boolean) {
        savedStateHandle?.set(SAVED_PUSH_AFTER_COMMIT, value)
        _state.update { it.copy(pushAfterCommit = value) }
    }

    fun stageSelected() {
        mutateSelected("Staged") { path -> repository.stage(sessionId, listOf(path)) }
    }

    fun unstageSelected() {
        val state = _state.value
        val file = state.files.firstOrNull { it.serverPath() == state.selectedPath && it.staged == true }
        val path = file?.serverPath()
        if (path == null) {
            _state.update { it.copy(error = "Select a staged file to unstage.") }
            return
        }
        mutate("Unstaged") { repository.unstage(sessionId, listOf(path)) }
    }

    fun stageSelectedOrAll() {
        mutateTargetPaths("Staged") { paths -> repository.stage(sessionId, paths) }
    }

    fun unstageSelectedOrAll() {
        mutateTargetPaths("Unstaged", predicate = { it.staged == true }) { paths ->
            repository.unstage(sessionId, paths)
        }
    }

    fun requestDiscardSelected() {
        val state = _state.value
        val path = state.selectedPath ?: return
        requestDiscard(listOf(path))
    }

    fun requestDiscardSelectedOrAll() {
        requestDiscard(targetPaths())
    }

    private fun requestDiscard(paths: List<String>) {
        if (paths.isEmpty()) return
        val targets = _state.value.files.filter { it.serverPath() in paths }
        _state.update {
            it.copy(
                showDiscardConfirm = true,
                pendingDiscardPaths = paths,
                pendingDiscardDeletesFiles = targets.any { file -> file.discardMayDeleteFile() },
                error = null,
            )
        }
    }

    fun dismissDiscardConfirm() {
        _state.update { it.copy(showDiscardConfirm = false, pendingDiscardPaths = emptyList(), pendingDiscardDeletesFiles = false) }
    }

    fun confirmDiscardSelected() {
        val state = _state.value
        val paths = state.pendingDiscardPaths
        if (paths.isEmpty()) return
        val stagedPaths = state.files
            .filter { it.serverPath() in paths && it.staged == true }
            .mapNotNull { it.serverPath() }
        val deleteUntracked = state.pendingDiscardDeletesFiles
        _state.update { it.copy(showDiscardConfirm = false, pendingDiscardPaths = emptyList(), pendingDiscardDeletesFiles = false) }
        mutate("Discarded") {
            if (stagedPaths.isNotEmpty()) {
                val unstage = repository.unstage(sessionId, stagedPaths)
                if (unstage.error != null) return@mutate unstage
            }
            repository.discard(sessionId, paths, deleteUntracked)
        }
    }

    /** Opens the Create Pull Request confirmation when the menu entry is offered (#1873). */
    fun requestCreatePullRequest() {
        val current = _state.value
        if (!current.canCreatePullRequest || current.isMutating) return
        _state.update { it.copy(showCreatePullRequestConfirm = true, error = null) }
    }

    fun dismissCreatePullRequestConfirm() {
        _state.update { it.copy(showCreatePullRequestConfirm = false) }
    }

    /**
     * Creates the branch's GitHub pull request after confirmation (#1873, iOS
     * `GitWorkspaceViewModel.createPullRequest`): the expected branch is the one the dialog
     * named, the fresh PR replaces the stored ship-info at once, and failure leaves the
     * generic message instead of the host's path.
     */
    fun confirmCreatePullRequest() {
        val snapshot = _state.value
        val branch = snapshot.branch ?: return
        _state.update { it.copy(showCreatePullRequestConfirm = false) }
        if (!snapshot.canCreatePullRequest || snapshot.isMutating) return
        if (!beginMutation()) return
        _state.update { it.copy(notice = "Creating pull request...") }
        viewModelScope.launch {
            runSuspendCatching {
                val root = repository.repositoryRoot(sessionId)
                    ?: throw GitActionException(GitRepository.PULL_REQUEST_FAILED_MESSAGE)
                repository.createPullRequest(root, expectedBranch = branch)
            }.onSuccess { pullRequest ->
                if (pullRequest == null) {
                    _state.update {
                        it.copy(
                            isMutating = false,
                            notice = null,
                            error = GitRepository.PULL_REQUEST_FAILED_MESSAGE,
                        )
                    }
                    refreshPullRequest(force = true)
                    return@onSuccess
                }
                pullRequestJob?.cancel()
                pullRequestJob = null
                pullRequestGeneration++
                pullRequestFreshUntilMs = nowMs() + PULL_REQUEST_FRESHNESS_MS
                _state.update {
                    it.copy(
                        isMutating = false,
                        pullRequest = pullRequest,
                        pullRequestBranch = branch,
                        ghReady = true,
                        notice = "Pull request open",
                        error = null,
                    )
                }
                refresh(clearNotice = false, clearError = true)
            }.onFailure { error ->
                _state.update {
                    it.copy(
                        isMutating = false,
                        notice = null,
                        error = error.friendlyGitMessage(GitRepository.PULL_REQUEST_FAILED_MESSAGE),
                    )
                }
                refreshPullRequest(force = true)
            }
        }
    }

    fun fetch() {
        mutate("Fetched") { repository.fetch(sessionId) }
    }

    fun pull() {
        mutate("Pulled") { repository.pull(sessionId) }
    }

    fun requestPush() {
        _state.update { it.copy(showPushConfirm = true, error = null) }
    }

    fun dismissPushConfirm() {
        _state.update { it.copy(showPushConfirm = false) }
    }

    fun confirmPush() {
        _state.update { it.copy(showPushConfirm = false) }
        mutate("Pushed") { repository.push(sessionId) }
    }

    fun requestCheckout(option: GitBranchOption) {
        if (option.isCurrent) return
        _state.update {
            it.copy(
                pendingCheckout = GitCheckoutSelection(
                    ref = option.name,
                    mode = option.mode,
                    track = option.mode == "remote",
                ),
                error = null,
            )
        }
    }

    fun requestCreateBranch() {
        val name = _state.value.newBranchName.trim()
        if (name.isBlank()) {
            _state.update { it.copy(error = "Enter a branch name.") }
            return
        }
        val baseRef = _state.value.branch ?: "HEAD"
        _state.update {
            it.copy(
                pendingCheckout = GitCheckoutSelection(ref = baseRef, mode = "local", newBranch = name),
                error = null,
            )
        }
    }

    fun dismissCheckoutConfirm() {
        _state.update { it.copy(pendingCheckout = null, pendingDirtyCheckout = null) }
    }

    fun confirmCheckout() {
        val target = _state.value.pendingCheckout ?: return
        checkout(target, stashingChanges = false)
    }

    fun confirmDirtyCheckout() {
        val target = _state.value.pendingDirtyCheckout ?: return
        checkout(target, stashingChanges = true)
    }

    fun generateCommitMessage() {
        if (!beginMutation()) return
        viewModelScope.launch {
            val paths = _state.value.selectedPaths.toList()
            runSuspendCatching {
                if (paths.isEmpty()) {
                    repository.commitMessage(sessionId)
                } else {
                    repository.commitMessageSelected(sessionId, paths)
                }
            }
                .onSuccess { response ->
                    val responseError = response.failureMessage("The server could not generate a commit message.")
                    val suggested = response.message?.trim().orEmpty()
                    val boundedSuggested = SavedStatePolicy.boundedInput(suggested)
                    _state.update {
                        when {
                            responseError != null -> it.copy(
                                isMutating = false,
                                error = responseError,
                                notice = null,
                            )
                            suggested.isEmpty() -> it.copy(
                                isMutating = false,
                                error = "No commit message could be generated.",
                                notice = null,
                            )
                            else -> it.copy(
                                commitMessage = boundedSuggested,
                                messageWasTruncated = response.truncated == true,
                                isMutating = false,
                                error = null,
                                notice = "Generated commit message.",
                            )
                        }
                    }
                    if (responseError == null && boundedSuggested.isNotBlank()) {
                        savedStateHandle?.setBoundedString(SAVED_COMMIT_MESSAGE, boundedSuggested)
                    }
                }
                .onFailure { error -> _state.update { it.copy(isMutating = false, error = error.friendlyGitMessage("Could not generate commit message.")) } }
        }
    }

    fun commit() {
        val state = _state.value
        if (state.files.none { it.staged == true }) {
            _state.update { it.copy(error = "Stage at least one file before committing all changes.") }
            return
        }
        runCommit(paths = null)
    }

    fun commitSelected() {
        val paths = _state.value.selectedPaths.toList()
        if (paths.isEmpty()) {
            _state.update { it.copy(error = "Select at least one file to commit selected changes.") }
            return
        }
        runCommit(paths = paths)
    }

    private fun runCommit(paths: List<String>?) {
        val message = _state.value.commitMessage.trim()
        if (message.isBlank()) {
            _state.update { it.copy(error = "Enter a commit message.") }
            return
        }
        if (!beginMutation()) return
        viewModelScope.launch {
            val shouldPush = _state.value.pushAfterCommit
            runSuspendCatching {
                if (paths == null) {
                    repository.commit(sessionId, message)
                } else {
                    repository.commitSelected(sessionId, message, paths)
                }
            }.onSuccess { response ->
                val responseError = response.failureMessage("The server could not commit these changes.")
                if (responseError != null) {
                    _state.update { it.copy(isMutating = false, error = responseError) }
                    return@onSuccess
                }

                val pushError = if (shouldPush) pushAfterCommitOrError() else null
                val notice = buildCommitNotice(response, shouldPush && pushError == null)
                _state.update {
                    it.copy(
                        isMutating = false,
                        commitMessage = "",
                        messageWasTruncated = false,
                        selectedPaths = emptySet(),
                        diff = null,
                        error = pushError,
                        notice = notice,
                    )
                }
                savedStateHandle?.set(SAVED_COMMIT_MESSAGE, "")
                // Commit & push can create the branch's PR (iOS force after push).
                if (shouldPush && pushError == null) refreshPullRequest(force = true)
                refresh(clearNotice = false, clearError = false)
            }.onFailure { error ->
                _state.update { it.copy(isMutating = false, error = error.friendlyGitMessage("Could not commit changes.")) }
            }
        }
    }

    private suspend fun pushAfterCommitOrError(): String? =
        runSuspendCatching { repository.push(sessionId) }
            .fold(
                onSuccess = { response ->
                    response.failureMessage("Push failed.")?.let { "Committed, but the push failed. $it" }
                },
                onFailure = { error -> "Committed, but the push failed. ${error.friendlyGitMessage("Push failed.")}" },
            )

    private fun buildCommitNotice(response: GitCommitResponse, pushed: Boolean): String {
        val sha = response.shortSha ?: response.sha?.take(7)
        val suffix = when {
            pushed && sha != null -> " and pushed $sha"
            pushed -> " and pushed"
            sha != null -> " $sha"
            else -> ""
        }
        return "Committed$suffix."
    }

    private fun mutateSelected(success: String, action: suspend (String) -> GitMutationResponse) {
        val path = _state.value.selectedPath ?: return
        mutate(success) { action(path) }
    }

    private fun mutateTargetPaths(
        success: String,
        predicate: (GitFileChange) -> Boolean = { true },
        action: suspend (List<String>) -> GitMutationResponse,
    ) {
        val selectedPaths = _state.value.selectedPaths
        val paths = _state.value.files
            .filter(predicate)
            .filter { file ->
                val path = file.serverPath()
                path != null && (selectedPaths.isEmpty() || path in selectedPaths)
            }
            .mapNotNull { it.serverPath() }
        if (paths.isEmpty()) {
            _state.update { it.copy(error = "No changed files to update.") }
            return
        }
        mutate(success) { action(paths) }
    }

    private fun targetPaths(): List<String> {
        val state = _state.value
        return state.files
            .filter { file ->
                val path = file.serverPath()
                path != null && (state.selectedPaths.isEmpty() || path in state.selectedPaths)
            }
            .mapNotNull { it.serverPath() }
    }

    private fun mutate(success: String, action: suspend () -> GitMutationResponse) {
        if (!beginMutation()) return
        viewModelScope.launch {
            runSuspendCatching { action() }
                .onSuccess { response ->
                    val responseError = response.failureMessage("The server rejected this git action.")
                    if (responseError == null) {
                        _state.update { it.copy(isMutating = false, notice = response.message ?: success, diff = null) }
                        // A push can create/update the branch's PR (iOS force after push).
                        if (success == "Pushed") refreshPullRequest(force = true)
                        refresh(clearNotice = false)
                    } else {
                        _state.update { it.copy(isMutating = false, error = responseError) }
                    }
                }
                .onFailure { error -> _state.update { it.copy(isMutating = false, error = error.friendlyGitMessage("Git action failed.")) } }
        }
    }

    private fun checkout(target: GitCheckoutSelection, stashingChanges: Boolean) {
        if (!beginMutation()) return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    pendingCheckout = null,
                    pendingDirtyCheckout = null,
                    error = null,
                    notice = null,
                )
            }
            runSuspendCatching {
                if (stashingChanges) {
                    repository.stashCheckout(sessionId, target.ref, target.mode, target.newBranch, target.track)
                } else {
                    repository.checkout(sessionId, target.ref, target.mode, target.newBranch, target.track)
                }
            }.onSuccess { response ->
                val responseError = response.failureMessage("The server could not switch branches.")
                val message = response.message ?: "Switched to ${response.currentBranch ?: target.displayName}."
                _state.update {
                    it.copy(
                        isMutating = false,
                        newBranchName = if (target.newBranch != null && responseError == null) "" else it.newBranchName,
                        error = responseError,
                        notice = if (responseError == null) message else null,
                    )
                }
                if (target.newBranch != null && responseError == null) {
                    savedStateHandle?.set(SAVED_NEW_BRANCH_NAME, "")
                }
                refresh(clearNotice = responseError != null, clearError = responseError == null)
            }.onFailure { error ->
                if (!stashingChanges && error.isDirtyWorktree()) {
                    _state.update {
                        it.copy(
                            isMutating = false,
                            pendingDirtyCheckout = target,
                            error = null,
                        )
                    }
                } else {
                    _state.update { it.copy(isMutating = false, error = error.friendlyGitMessage("Could not switch branches.")) }
                }
            }
        }
    }

    private fun beginMutation(): Boolean {
        if (_state.value.isMutating) return false
        _state.update { it.copy(isMutating = true, error = null, notice = null) }
        return true
    }

    private companion object {
        const val SAVED_COMMIT_MESSAGE = "git_commit_message"
        const val SAVED_NEW_BRANCH_NAME = "git_new_branch_name"
        const val SAVED_PUSH_AFTER_COMMIT = "git_push_after_commit"
        /** How long a pull-request read stands before opening again reads it (iOS 60s). */
        const val PULL_REQUEST_FRESHNESS_MS = 60_000L
    }
}

private fun GitBranchesResponse?.toOptions(currentFallback: String?): List<GitBranchOption> {
    val branchSet = this?.branches ?: return emptyList()
    val current = branchSet.current ?: this.current ?: currentFallback
    val local = branchSet.local.orEmpty()
        .mapNotNull { it.toOption("local", current) }
    val remote = branchSet.remote.orEmpty()
        .filterNot { it.name?.endsWith("/HEAD") == true }
        .mapNotNull { it.toOption("remote", current) }
    return local + remote
}

private fun GitBranchRef.toOption(mode: String, current: String?): GitBranchOption? {
    val branchName = name?.takeIf { it.isNotBlank() } ?: return null
    return GitBranchOption(
        name = branchName,
        mode = mode,
        subject = subject,
        upstream = upstream,
        ahead = ahead,
        behind = behind,
        isCurrent = branchName == current || branchName.substringAfterLast('/') == current,
        isDefault = isDefault,
    )
}

private fun Throwable.isDirtyWorktree(): Boolean =
    (this as? ApiError.Http)?.body?.contains("dirty_worktree", ignoreCase = true) == true ||
        message?.contains("dirty_worktree", ignoreCase = true) == true

private fun Throwable.friendlyGitMessage(fallback: String): String {
    if (this is GitActionException) return message ?: fallback
    val body = (this as? ApiError.Http)?.body.orEmpty()
    if (body.contains("destructive_git_disabled", ignoreCase = true)) {
        return "Writes disabled on server. Enable HERMES_WEBUI_WORKSPACE_GIT_DESTRUCTIVE=1 on the server to use this."
    }
    if (body.contains("active_stream", ignoreCase = true)) {
        return "Wait for the active response to finish before changing this repository."
    }
    return message ?: fallback
}

private fun GitFileChange.serverPath(): String? = reviewFileId()

private fun GitFileChange.defaultDiffKind(): String = reviewDiffKind()

private fun GitFileChange.discardMayDeleteFile(): Boolean {
    val statusText = status.orEmpty()
    return untracked == true ||
        statusText.contains("untracked", ignoreCase = true) ||
        statusText.equals("A", ignoreCase = true) ||
        statusText.contains("added", ignoreCase = true) ||
        statusText.contains("renamed", ignoreCase = true)
}
