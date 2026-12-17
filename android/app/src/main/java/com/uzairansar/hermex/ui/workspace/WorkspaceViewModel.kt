package com.uzairansar.hermex.ui.workspace

import androidx.lifecycle.ViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.uzairansar.hermex.ui.SavedStatePolicy
import com.uzairansar.hermex.ui.setBoundedString
import com.uzairansar.hermex.core.runSuspendCatching
import com.uzairansar.hermex.core.model.FileResponse
import com.uzairansar.hermex.core.model.WorkspaceEntry
import com.uzairansar.hermex.core.model.WorkspaceRoot
import com.uzairansar.hermex.data.repository.WorkspaceRepository
import com.uzairansar.hermex.ui.chat.ComposerFilePathMatch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class WorkspaceUiState(
    val roots: List<WorkspaceRoot> = emptyList(),
    val currentPath: String? = null,
    val searchText: String = "",
    val entries: List<WorkspaceEntry> = emptyList(),
    val preview: FileResponse? = null,
    val binaryPreview: BinaryPreview? = null,
    val isLoading: Boolean = true,
    val isPreviewLoading: Boolean = false,
    val error: String? = null,
    /** The latest settled workspace-wide search, stamped with the workspace and query it answered. */
    val workspaceSearch: WorkspaceSearchSettlement? = null,
)

data class BinaryPreview(
    val path: String,
    val bytes: ByteArray?,
    val isImage: Boolean,
    val mimeType: String,
    val kind: WorkspacePreviewKind = WorkspacePreviewKind.Unavailable,
    /** iOS `loadQuickLook` too-large state: known size over the 25 MiB cap, not downloaded. */
    val tooLarge: Boolean = false,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BinaryPreview) return false
        return path == other.path &&
            isImage == other.isImage &&
            mimeType == other.mimeType &&
            kind == other.kind &&
            tooLarge == other.tooLarge &&
            when {
                bytes == null -> other.bytes == null
                other.bytes == null -> false
                else -> bytes.contentEquals(other.bytes)
            }
    }

    override fun hashCode(): Int {
        var result = path.hashCode()
        result = 31 * result + (bytes?.contentHashCode() ?: 0)
        result = 31 * result + isImage.hashCode()
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + kind.hashCode()
        result = 31 * result + tooLarge.hashCode()
        return result
    }
}

class WorkspaceViewModel(
    private val sessionId: String,
    private val repository: WorkspaceRepository,
    private val savedStateHandle: SavedStateHandle? = null,
    /** The host's workspace-wide search; null on a host without one, which filters the folder only. */
    private val fileSearch: WorkspaceFileSearch? = null,
    /** The workspace the search answers for (iOS `files?.scope`); null leaves the search off. */
    private val searchScope: String? = null,
    /** Waits out typing before a search asks the host; tests pass one that returns at once. */
    private val searchDebounce: suspend () -> Unit = { delay(WORKSPACE_SEARCH_DEBOUNCE_MILLIS) },
) : ViewModel() {
    private val _state = MutableStateFlow(
        WorkspaceUiState(
            currentPath = savedStateHandle?.get<String>(SAVED_CURRENT_PATH)
                ?.let { SavedStatePolicy.boundedInput(it) },
            searchText = savedStateHandle?.get<String>(SAVED_SEARCH_TEXT)
                ?.let { SavedStatePolicy.boundedInput(it, SavedStatePolicy.MaximumSearchCharacters) }
                .orEmpty(),
        ),
    )
    val state: StateFlow<WorkspaceUiState> = _state
    private var refreshJob: Job? = null
    private var refreshGeneration = 0L
    private var previewJob: Job? = null
    private var previewGeneration = 0L
    private var workspaceSearchJob: Job? = null
    /** Bumped per search so a reply that lands after a newer query never publishes. */
    private var workspaceSearchGeneration = 0L

    init {
        refresh()
        searchWorkspace(_state.value.searchText)
    }

    fun refresh() {
        val path = _state.value.currentPath
        val generation = ++refreshGeneration
        previewJob?.cancel()
        previewGeneration += 1
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            _state.update { it.copy(isLoading = true, error = null, preview = null, binaryPreview = null) }
            runSuspendCatching {
                coroutineScope {
                    val roots = async { runSuspendCatching { repository.workspaces() } }
                    val list = repository.list(sessionId, path)
                    roots.await().getOrNull() to list
                }
            }.onSuccess { (roots, list) ->
                if (generation != refreshGeneration) return@onSuccess
                _state.update {
                    if (it.currentPath != path) return@update it
                    val resolvedPath = (list.path ?: path)?.let { value -> SavedStatePolicy.boundedInput(value) }
                    savedStateHandle?.setBoundedString(SAVED_CURRENT_PATH, resolvedPath)
                    it.copy(
                        roots = roots ?: it.roots,
                        currentPath = resolvedPath,
                        entries = list.entries.orEmpty().sortedWith(compareBy<WorkspaceEntry> { entry ->
                            if (entry.type == "directory" || entry.type == "dir") 0 else 1
                        }.thenBy { entry -> entry.name ?: entry.path.orEmpty() }),
                        isLoading = false,
                    )
                }
            }.onFailure { error ->
                if (error is CancellationException || generation != refreshGeneration) return@onFailure
                _state.update {
                    if (it.currentPath == path) {
                        it.copy(isLoading = false, error = error.message ?: "Could not load workspace.")
                    } else {
                        it
                    }
                }
            }
        }
    }

    fun open(entry: WorkspaceEntry) {
        val path = entry.path?.takeIf { it.trim().isNotEmpty() }
            ?: entry.name?.takeIf { it.trim().isNotEmpty() }
            ?: return
        val isDirectory = entry.type == "directory" || entry.type == "dir" || entry.type == "folder"
        if (isDirectory) {
            loadPath(path)
        } else {
            preview(path, entry.size)
        }
    }

    fun openRoot(root: WorkspaceRoot) {
        loadPath(root.path)
    }

    fun goRoot() {
        loadPath(null)
    }

    fun loadPath(path: String?) {
        previewJob?.cancel()
        previewGeneration += 1
        val boundedPath = path?.let { value -> SavedStatePolicy.boundedInput(value) }
        savedStateHandle?.setBoundedString(SAVED_CURRENT_PATH, boundedPath)
        _state.update { it.copy(currentPath = boundedPath, preview = null, binaryPreview = null, isPreviewLoading = false) }
        refresh()
    }

    fun goUp() {
        val current = _state.value.currentPath?.trimEnd('/', '\\') ?: return
        val parent = current.substringBeforeLast('/', missingDelimiterValue = "")
            .ifBlank { current.substringBeforeLast('\\', missingDelimiterValue = "") }
            .ifBlank { null }
        loadPath(parent)
    }

    fun updateSearchText(value: String) {
        val boundedValue = SavedStatePolicy.boundedInput(value, SavedStatePolicy.MaximumSearchCharacters)
        savedStateHandle?.setBoundedString(SAVED_SEARCH_TEXT, boundedValue, SavedStatePolicy.MaximumSearchCharacters)
        _state.update { it.copy(searchText = boundedValue) }
        searchWorkspace(boundedValue)
    }

    /**
     * Asks the host for the files matching [query] across the workspace [searchScope] names, once
     * the typing settles (iOS `FileBrowserViewModel.searchWorkspace(_:in:using:)`,
     * `FileBrowserViewModel.swift:291-308`). Only the latest query ever publishes. A short or
     * path-shaped query, or no search at all, clears the answer: the loaded folder alone filters
     * it, as before.
     */
    fun searchWorkspace(query: String) {
        val generation = ++workspaceSearchGeneration
        workspaceSearchJob?.cancel()
        _state.update { it.copy(workspaceSearch = null) }
        val scope = searchScope
        val search = fileSearch
        val trimmed = query.trim()
        if (scope == null || search == null || !WorkspaceFileSearchPolicy.searchesEveryFolder(trimmed)) return

        workspaceSearchJob = viewModelScope.launch {
            val state = try {
                searchDebounce()
                // Folders aren't shown: opening one would list every folder above it.
                WorkspaceSearchState.Found(WorkspaceFileSearchPolicy.filesOnly(search.search(trimmed)))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                WorkspaceSearchState.Unavailable
            }
            if (generation != workspaceSearchGeneration) return@launch
            _state.update { it.copy(workspaceSearch = WorkspaceSearchSettlement(scope, trimmed, state)) }
        }
    }

    /** The Workspace section's Try Again: runs the same query again (iOS `searchAttempt`). */
    fun retryWorkspaceSearch() {
        searchWorkspace(_state.value.searchText)
    }

    /**
     * The Workspace section for the current query in [searchScope] (iOS
     * `workspaceSearchState(for:in:hiding:)`, `FileBrowserViewModel.swift:313-320`): null when it
     * doesn't search, `Searching` until this query's own answer lands, then the host's files minus
     * those the loaded folder already shows.
     */
    fun workspaceSearchState(): WorkspaceSearchState? {
        val snapshot = _state.value
        val shownPaths = snapshot.entries
            .filter { it.matchesSearch(snapshot.searchText) }
            .mapNotNull { it.path ?: it.name }
            .toSet()
        return WorkspaceFileSearchPolicy.stateFor(
            query = snapshot.searchText,
            scope = searchScope,
            settled = snapshot.workspaceSearch,
            shownPaths = shownPaths,
        )
    }

    /**
     * Opens a Workspace hit as a file without listing or expanding every folder above it (iOS
     * `openWorkspaceHit(_:)`, `FileBrowserViewModel.swift:325-329`): the preview reads the path
     * straight from the host.
     */
    fun openWorkspaceHit(match: ComposerFilePathMatch) {
        if (match.isDirectory) return
        preview(match.path)
    }

    fun reportError(message: String) {
        _state.update { it.copy(error = message) }
    }

    fun closePreview() {
        previewJob?.cancel()
        previewGeneration += 1
        _state.update { it.copy(preview = null, binaryPreview = null, isPreviewLoading = false) }
    }

    private fun preview(path: String, knownSizeBytes: Long? = null) {
        previewJob?.cancel()
        val generation = ++previewGeneration
        previewJob = viewModelScope.launch {
            _state.update { it.copy(isPreviewLoading = true, error = null, preview = null, binaryPreview = null) }
            val kind = WorkspaceFilePreviewPolicy.previewKind(path)
            if (kind == WorkspacePreviewKind.Unavailable) {
                // iOS BinaryFilePreview.unavailable: never downloaded to preview.
                if (generation != previewGeneration) return@launch
                _state.update {
                    it.copy(
                        binaryPreview = BinaryPreview(
                            path = path,
                            bytes = null,
                            isImage = false,
                            mimeType = WorkspaceFilePreviewPolicy.mimeType(path),
                            kind = kind,
                        ),
                        isPreviewLoading = false,
                    )
                }
                return@launch
            }
            if (kind != WorkspacePreviewKind.Text) {
                if (WorkspaceFilePreviewPolicy.exceedsPreviewLimit(knownSizeBytes)) {
                    // iOS loadQuickLook: a knownSize over the 25 MB cap skips the download.
                    if (generation != previewGeneration) return@launch
                    _state.update {
                        it.copy(
                            binaryPreview = BinaryPreview(
                                path = path,
                                bytes = null,
                                isImage = false,
                                mimeType = WorkspaceFilePreviewPolicy.mimeType(path),
                                kind = kind,
                                tooLarge = true,
                            ),
                            isPreviewLoading = false,
                        )
                    }
                    return@launch
                }
                loadBinaryPreview(path, kind, generation)
                return@launch
            }
            runSuspendCatching { repository.file(sessionId, path) }
                .onSuccess { preview ->
                    if (generation != previewGeneration) return@onSuccess
                    if (shouldRenderWorkspaceTextPreview(preview.content)) {
                        _state.update { it.copy(preview = preview, isPreviewLoading = false) }
                    } else {
                        _state.update {
                            it.copy(
                                binaryPreview = BinaryPreview(
                                    path = path,
                                    bytes = null,
                                    isImage = false,
                                    mimeType = WorkspaceFilePreviewPolicy.mimeType(path),
                                    kind = WorkspacePreviewKind.Unavailable,
                                ),
                                isPreviewLoading = false,
                            )
                        }
                    }
                }
                .onFailure { error ->
                    if (error is CancellationException) return@onFailure
                    if (generation != previewGeneration) return@onFailure
                    _state.update { it.copy(isPreviewLoading = false, error = error.message ?: "Could not open file.") }
                }
        }
    }

    private suspend fun loadBinaryPreview(
        path: String,
        kind: WorkspacePreviewKind = WorkspaceFilePreviewPolicy.previewKind(path),
        generation: Long = previewGeneration,
    ) {
        runSuspendCatching { repository.rawFile(sessionId, path) }
            .onSuccess { bytes ->
                if (generation != previewGeneration) return@onSuccess
                _state.update {
                    it.copy(
                        binaryPreview = BinaryPreview(
                            path = path,
                            bytes = bytes,
                            isImage = kind == WorkspacePreviewKind.Image,
                            mimeType = WorkspaceFilePreviewPolicy.mimeType(path),
                            kind = kind,
                        ),
                        isPreviewLoading = false,
                    )
                }
            }
            .onFailure { error ->
                if (error is CancellationException) return@onFailure
                if (generation == previewGeneration) {
                    _state.update { it.copy(isPreviewLoading = false, error = error.message ?: "Could not open file.") }
                }
            }
    }

    private companion object {
        const val SAVED_CURRENT_PATH = "workspace_current_path"
        const val SAVED_SEARCH_TEXT = "workspace_search_text"
        /** iOS `FileBrowserViewModel.init` default: 250 ms after the last keystroke. */
        const val WORKSPACE_SEARCH_DEBOUNCE_MILLIS = 250L
    }

}

internal fun shouldRenderWorkspaceTextPreview(content: String?): Boolean {
    val text = content ?: return false
    if ('\u0000' in text) return false
    if (text.isEmpty()) return true
    val suspicious = text.count { character ->
        (character.code < 32 && character != '\n' && character != '\r' && character != '\t') ||
            character == '\uFFFD'
    }
    return suspicious <= maxOf(8, text.length / 100)
}
