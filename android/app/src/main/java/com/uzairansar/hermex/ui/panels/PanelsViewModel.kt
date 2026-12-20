package com.uzairansar.hermex.ui.panels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.uzairansar.hermex.core.runSuspendCatching
import com.uzairansar.hermex.core.model.CronCreateRequest
import com.uzairansar.hermex.core.model.CronDeliveryPlatform
import com.uzairansar.hermex.core.model.CronJob
import com.uzairansar.hermex.core.model.CronMissedRuns
import com.uzairansar.hermex.core.model.CronOutputResponse
import com.uzairansar.hermex.core.model.CronRunDetailResponse
import com.uzairansar.hermex.core.model.CronRunSummary
import com.uzairansar.hermex.core.model.CronUpdateRequest
import com.uzairansar.hermex.core.model.InsightsResponse
import com.uzairansar.hermex.core.model.MemoryResponse
import com.uzairansar.hermex.core.model.SessionSummary
import com.uzairansar.hermex.core.model.SkillContentResponse
import com.uzairansar.hermex.core.model.SkillSummary
import com.uzairansar.hermex.core.model.isConfirmedMutation
import com.uzairansar.hermex.data.repository.PanelsRepository
import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.providerlimits.ProviderLimitCard
import com.uzairansar.hermex.ui.SavedStatePolicy
import com.uzairansar.hermex.ui.setBoundedEncodedState
import com.uzairansar.hermex.ui.setBoundedString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.Serializable

@Serializable
data class CronTaskDraft(
    val editingJobId: String? = null,
    val name: String = "",
    val prompt: String = "",
    val schedule: String = "",
    val deliver: String = "local",
    val initialDeliver: String? = null,
    val skillsText: String = "",
    val model: String = "",
    val provider: String = "",
    val profile: String = "",
    val toastNotifications: Boolean = true,
    val missedRuns: CronMissedRuns = CronMissedRuns.ServerDefault,
) {
    val isEditing: Boolean get() = editingJobId != null
    val skills: List<String>
        get() = skillsText
            .split(',', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
}

data class CronDeliverPickerOption(
    val value: String,
    val label: String,
    val isCustom: Boolean,
)

internal fun taskSkillsToggled(skillsText: String, name: String): String {
    val target = name.trim()
    if (target.isEmpty()) return skillsText
    val current = skillsText
        .split(',', '\n')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    val next = if (target in current) {
        current.toMutableList().apply { remove(target) }
    } else {
        current + target
    }
    return next.joinToString(", ")
}

internal fun taskSkillsPickerRows(
    skills: List<SkillSummary>,
    selection: List<String>,
): List<SkillSummary> {
    val known = skills.mapNotNull { it.name?.trim()?.takeIf { name -> name.isNotEmpty() } }.toSet()
    val missing = selection.filter { it !in known }
    if (missing.isEmpty()) return skills
    return missing.map { SkillSummary(name = it) } + skills
}

internal fun filterTaskSkills(skills: List<SkillSummary>, query: String): List<SkillSummary> {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return skills
    return skills.filter { skill ->
        listOfNotNull(skill.name, skill.category, skill.description)
            .any { it.contains(trimmed, ignoreCase = true) }
    }
}

internal fun cronDeliverPickerOptions(
    serverOptions: List<CronDeliveryPlatform>?,
    currentValue: String,
    initialValue: String? = null,
): List<CronDeliverPickerOption>? {
    val seenValues = mutableSetOf<String>()
    val options = serverOptions.orEmpty().mapNotNull { option ->
        val value = option.value?.trim().orEmpty()
        if (value.isEmpty() || !seenValues.add(value)) return@mapNotNull null
        CronDeliverPickerOption(
            value = value,
            label = option.label?.trim()?.takeIf { it.isNotEmpty() } ?: value,
            isCustom = false,
        )
    }.toMutableList()
    if (options.isEmpty()) return null

    val current = currentValue.trim()
    if (current.isEmpty()) return null

    val knownValues = options.mapTo(mutableSetOf()) { it.value }
    initialValue?.trim()?.takeIf { it.isNotEmpty() && knownValues.add(it) }?.let { initial ->
        options += CronDeliverPickerOption(initial, initial, isCustom = true)
    }
    if (knownValues.add(current)) {
        options += CronDeliverPickerOption(current, current, isCustom = true)
    }
    return options
}

enum class AnalyticsTimeframe(
    val title: String,
    val serverDays: Int,
) {
    Today("Today", 1),
    Last7Days("Last 7 Days", 7),
    Last30Days("Last 30 Days", 30),
    AllTime("All Time", 365),
}

data class PanelsUiState(
    val isLoading: Boolean = true,
    val isMutating: Boolean = false,
    val crons: List<CronJob> = emptyList(),
    val tracksLiveRuns: Boolean = false,
    val stoppingCronIds: Set<String> = emptySet(),
    val actionNotice: String? = null,
    val cronDeliveryOptions: List<CronDeliveryPlatform>? = null,
    val runningCrons: Map<String, Double> = emptyMap(),
    val taskDraft: CronTaskDraft? = null,
    val selectedCronDetail: CronJob? = null,
    val selectedCronOutput: CronOutputResponse? = null,
    val isLoadingCronOutput: Boolean = false,
    val selectedCronRuns: List<CronRunSummary> = emptyList(),
    val cronRunTotal: Int? = null,
    val cronRunOffset: Int = 0,
    val isLoadingCronHistory: Boolean = false,
    val isLoadingMoreCronHistory: Boolean = false,
    val cronHistoryError: String? = null,
    val selectedCronRun: CronRunSummary? = null,
    val selectedCronRunOutput: CronRunDetailResponse? = null,
    val isLoadingCronRunOutput: Boolean = false,
    val cronRunOutputError: String? = null,
    val pendingDeleteCron: CronJob? = null,
    val skills: List<SkillSummary> = emptyList(),
    val isLoadingSkills: Boolean = false,
    val skillSearchText: String = "",
    val togglingSkillNames: Set<String> = emptySet(),
    val selectedSkillName: String? = null,
    val selectedSkill: SkillContentResponse? = null,
    val selectedSkillFileName: String? = null,
    val selectedSkillFileContent: String? = null,
    val isLoadingSkillFile: Boolean = false,
    val memory: MemoryResponse? = null,
    val memorySection: String = "memory",
    val memoryDraft: String = "",
    val editingMemorySection: String? = null,
    val insights: InsightsResponse? = null,
    val selectedInsightsTimeframe: AnalyticsTimeframe = AnalyticsTimeframe.Last30Days,
    val insightSessions: List<SessionSummary> = emptyList(),
    val insightsDataSource: InsightsDataSource = InsightsDataSource.Local,
    val insightsFallbackReason: String? = null,
    /** The provider limits cards (`GET /api/provider/quota`, #433); the widget snapshot carries them. */
    val providerLimits: List<ProviderLimitCard> = emptyList(),
    /** The ids of [providerLimits] the latest refresh failed to update (#1408). */
    val providerLimitsStale: Set<String> = emptySet(),
    val isLoadingProviderLimits: Boolean = false,
    val refreshErrors: Map<String, String> = emptyMap(),
    val notice: String? = null,
    val error: String? = null,
) {
    val canLoadMoreCronRuns: Boolean
        get() = cronRunHistoryCanLoadMore(cronRunOffset, cronRunTotal)

    val remainingCronRunCount: Int
        get() = cronRunHistoryRemainingCount(cronRunTotal, selectedCronRuns.size)
}

internal const val CRON_HISTORY_PAGE_SIZE = 50

internal fun cronRunHistoryCanLoadMore(offset: Int, total: Int?): Boolean =
    total != null && offset < total

internal fun cronRunHistoryRemainingCount(total: Int?, loadedCount: Int): Int =
    maxOf(0, (total ?: 0) - loadedCount)

class PanelsViewModel(
    private val repository: PanelsRepository,
    private val savedStateHandle: SavedStateHandle? = null,
    private val providerLimitsLoader: ProviderLimitsLoader? = null,
) : ViewModel() {
    private val restoredTaskDraft = savedStateHandle?.get<String>(SAVED_TASK_DRAFT)
        ?.let {
            runCatching {
                HermesJson.decodeFromString<CronTaskDraft>(it)
                    .let { draft -> draft.copy(initialDeliver = draft.initialDeliver ?: draft.deliver) }
                    .boundedForPersistence()
            }.getOrNull()
        }
    private val _state = MutableStateFlow(
        PanelsUiState(
            taskDraft = restoredTaskDraft,
            memorySection = savedStateHandle?.get<String>(SAVED_MEMORY_SECTION)
                ?.let { SavedStatePolicy.boundedInput(it) }
                ?: "memory",
            memoryDraft = savedStateHandle?.get<String>(SAVED_MEMORY_DRAFT).orEmpty(),
            editingMemorySection = savedStateHandle?.get<String>(SAVED_EDITING_MEMORY_SECTION)
                ?.let { SavedStatePolicy.boundedInput(it) },
        ),
    )
    val state: StateFlow<PanelsUiState> = _state
    private var refreshJob: Job? = null
    private var refreshGeneration: Long = 0
    private var cronDetailJob: Job? = null
    private var cronHistoryJob: Job? = null
    private var cronHistoryGeneration: Long = 0
    private var cronRunOutputJob: Job? = null
    private var cronRunOutputToken: Long = 0
    private var skillDetailJob: Job? = null
    private var skillFileJob: Job? = null
    private var providerLimitsJob: Job? = null
    private var providerLimitsGeneration: Long = 0
    /** Latest-read guards for quiet host-change refreshes (#1885); older replies are dropped. */
    private var tasksReadGeneration: Long = 0
    private var skillsReadGeneration: Long = 0

    init {
        refresh()
    }

    fun refresh(clearNotice: Boolean = true) {
        refreshProviderLimits()
        refreshJob?.cancel()
        val generation = ++refreshGeneration
        refreshJob = viewModelScope.launch {
            val snapshot = _state.value
            val selectedInsightsTimeframe = snapshot.selectedInsightsTimeframe
            _state.update {
                it.copy(
                    isLoading = true,
                    error = null,
                    refreshErrors = emptyMap(),
                    notice = if (clearNotice) null else it.notice,
                )
            }
            try {
                coroutineScope {
                    launch {
                        try {
                            val memory = repository.memory()
                            if (refreshGeneration != generation) return@launch
                            _state.update { state ->
                                val currentSection = state.memorySection
                                state.copy(
                                    memory = memory,
                                    memoryDraft = if (state.editingMemorySection != null) {
                                        state.memoryDraft
                                    } else {
                                        memory.sectionText(currentSection)
                                    },
                                    refreshErrors = state.refreshErrors - "Memory",
                                )
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Throwable) {
                            recordRefreshError("Memory", error, "Could not load memory.", generation)
                        }
                    }
                    launch {
                        val tasksRead = ++tasksReadGeneration
                        try {
                            val crons = repository.crons()
                            if (refreshGeneration != generation || tasksRead != tasksReadGeneration) return@launch
                            _state.update { state ->
                                val running = runningElapsedWithLive(crons, state.runningCrons)
                                val sorted = crons.sortedForTasks(running)
                                val currentDetailId = state.selectedCronDetail?.stableId
                                state.copy(
                                    crons = sorted,
                                    tracksLiveRuns = tracksLiveRuns(crons),
                                    runningCrons = running,
                                    selectedCronDetail = currentDetailId?.let { id ->
                                        sorted.firstOrNull { it.stableId == id }
                                    },
                                    refreshErrors = state.refreshErrors - "Tasks",
                                )
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Throwable) {
                            recordRefreshError("Tasks", error, "Could not load tasks.", generation)
                        }
                    }
                    launch {
                        try {
                            val options = repository.cronDeliveryOptions().platforms
                            if (refreshGeneration != generation) return@launch
                            _state.update { it.copy(cronDeliveryOptions = options) }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Throwable) {
                            // Older servers may not expose delivery options. Keep the
                            // editor's free-text field rather than failing all panels.
                        }
                    }
                    if (!repository.isHermesHost) {
                        launch {
                            try {
                                val runningCrons = repository.cronStatus().runningJobDurations
                                if (refreshGeneration != generation) return@launch
                                _state.update { state ->
                                    val merged = runningElapsedWithLive(state.crons, runningCrons)
                                    val sorted = state.crons.sortedForTasks(merged)
                                    val currentDetailId = state.selectedCronDetail?.stableId
                                    state.copy(
                                        crons = sorted,
                                        runningCrons = merged,
                                        selectedCronDetail = currentDetailId?.let { id ->
                                            sorted.firstOrNull { it.stableId == id }
                                        },
                                        refreshErrors = state.refreshErrors - "Task status",
                                    )
                                }
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Throwable) {
                                recordRefreshError("Task status", error, "Could not load running task status.", generation)
                            }
                        }
                    }
                    launch {
                        val skillsRead = ++skillsReadGeneration
                        try {
                            val skills = repository.skills()
                            if (refreshGeneration != generation || skillsRead != skillsReadGeneration) return@launch
                            _state.update { it.copy(skills = skills, refreshErrors = it.refreshErrors - "Skills") }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Throwable) {
                            recordRefreshError("Skills", error, "Could not load skills.", generation)
                        }
                    }
                    launch {
                        try {
                            val insights = repository.insights(selectedInsightsTimeframe.serverDays)
                            if (refreshGeneration != generation) return@launch
                            _state.update {
                                it.copy(
                                    insights = insights,
                                    selectedInsightsTimeframe = selectedInsightsTimeframe,
                                    insightSessions = emptyList(),
                                    insightsDataSource = InsightsDataSource.Server,
                                    insightsFallbackReason = null,
                                    refreshErrors = it.refreshErrors - "Insights",
                                )
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (insightsError: Throwable) {
                            if (repository.isHermesHost) {
                                // A Hermes host's sessions carry no token fields and its list is
                                // capped: never replace real analytics with a zero local fallback.
                                recordRefreshError("Insights", insightsError, "Could not load insights.", generation)
                                return@launch
                            }
                            try {
                                val sessions = repository.sessions()
                                if (refreshGeneration != generation) return@launch
                                _state.update {
                                    it.copy(
                                        insights = null,
                                        selectedInsightsTimeframe = selectedInsightsTimeframe,
                                        insightSessions = sessions,
                                        insightsDataSource = InsightsDataSource.LocalFallback,
                                        insightsFallbackReason = insightsError.message,
                                        refreshErrors = it.refreshErrors - "Insights",
                                    )
                                }
                            } catch (error: CancellationException) {
                                throw error
                            } catch (fallbackError: Throwable) {
                                recordRefreshError("Insights", fallbackError, "Could not load insights.", generation)
                                if (refreshGeneration == generation) {
                                    _state.update { it.copy(insightsFallbackReason = insightsError.message) }
                                }
                            }
                        }
                    }
                }
            } finally {
                if (refreshGeneration == generation) {
                    _state.update { it.copy(isLoading = false) }
                }
            }
        }
    }

    /**
     * Loads the provider limits beside the rest of the panels (#433, iOS
     * `InsightsViewModel.loadLimits`). Deliberately not part of `refresh`'s coroutineScope so a
     * slow quota probe never holds the analytics load; the loader hands its cards to the Limits
     * widget's snapshot publisher.
     */
    private fun refreshProviderLimits() {
        val loader = providerLimitsLoader ?: return
        providerLimitsJob?.cancel()
        val generation = ++providerLimitsGeneration
        providerLimitsJob = viewModelScope.launch {
            _state.update { it.copy(isLoadingProviderLimits = true) }
            try {
                val result = loader.load(previousCards = _state.value.providerLimits)
                if (providerLimitsGeneration != generation) return@launch
                _state.update {
                    it.copy(
                        providerLimits = result.cards,
                        providerLimitsStale = result.stale,
                        refreshErrors = it.refreshErrors - "Limits",
                    )
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                // Quota is a bonus panel: a failure never puts an error over the analytics.
            } finally {
                if (providerLimitsGeneration == generation) {
                    _state.update { it.copy(isLoadingProviderLimits = false) }
                }
            }
        }
    }

    /**
     * Quiet Tasks refresh on the host's `cron.changed` (#1885, iOS `TasksViewModel.refresh`):
     * never shows the panels spinner or clears rows, keeps the list on a failed read, and only
     * the newest read applies.
     */
    fun refreshTasksQuietly() {
        val read = ++tasksReadGeneration
        viewModelScope.launch {
            runSuspendCatching { repository.crons() }
                .onSuccess { crons ->
                    if (read != tasksReadGeneration) return@onSuccess
                    _state.update { state ->
                        val running = runningElapsedWithLive(crons, state.runningCrons)
                        val sorted = crons.sortedForTasks(running)
                        val currentDetailId = state.selectedCronDetail?.stableId
                        state.copy(
                            crons = sorted,
                            tracksLiveRuns = tracksLiveRuns(crons),
                            runningCrons = running,
                            selectedCronDetail = currentDetailId?.let { id ->
                                sorted.firstOrNull { it.stableId == id }
                            },
                            refreshErrors = state.refreshErrors - "Tasks",
                        )
                    }
                }
        }
    }

    /**
     * Quiet Skills refresh on the host's `skills.changed` (#1885, iOS
     * `SkillsViewModel.refresh`): no spinner, keeps rows on failure, newest read wins.
     */
    fun refreshSkillsQuietly() {
        val read = ++skillsReadGeneration
        viewModelScope.launch {
            runSuspendCatching { repository.skills() }
                .onSuccess { skills ->
                    if (read != skillsReadGeneration) return@onSuccess
                    _state.update { it.copy(skills = skills, refreshErrors = it.refreshErrors - "Skills") }
                }
        }
    }

    fun refreshSkills() {
        if (_state.value.isLoadingSkills) return
        _state.update { it.copy(isLoadingSkills = true, refreshErrors = it.refreshErrors - "Skills") }
        viewModelScope.launch {
            runSuspendCatching { repository.skills() }
                .onSuccess { skills ->
                    _state.update {
                        it.copy(
                            skills = skills,
                            isLoadingSkills = false,
                            refreshErrors = it.refreshErrors - "Skills",
                        )
                    }
                }
                .onFailure { error ->
                    if (error is CancellationException) return@onFailure
                    _state.update {
                        it.copy(
                            isLoadingSkills = false,
                            refreshErrors = it.refreshErrors +
                                ("Skills" to (error.message ?: "Could not load skills.")),
                        )
                    }
                }
        }
    }

    private fun recordRefreshError(
        section: String,
        error: Throwable,
        fallback: String,
        generation: Long,
    ) {
        if (refreshGeneration != generation) return
        _state.update {
            it.copy(refreshErrors = it.refreshErrors + (section to (error.message ?: fallback)))
        }
    }

    fun selectInsightsTimeframe(timeframe: AnalyticsTimeframe) {
        if (_state.value.selectedInsightsTimeframe == timeframe) return
        _state.update {
            it.copy(
                selectedInsightsTimeframe = timeframe,
                insights = null,
                insightSessions = emptyList(),
                insightsDataSource = InsightsDataSource.Local,
                insightsFallbackReason = null,
                error = null,
                notice = null,
            )
        }
        refresh()
    }

    fun runCron(job: CronJob) {
        mutate("Task started.") {
            val id = job.serverJobId ?: return@mutate "Task id unavailable."
            val response = repository.runCron(id)
            when {
                !response.error.isNullOrBlank() -> response.error
                response.ok == false && response.status == "already_running" ->
                    "Task is already running${response.elapsed?.let { " (${String.format(java.util.Locale.US, "%.1f", it)}s)" }.orEmpty()}."
                else -> response.mutationError("The server could not start this task.")
            }
        }
    }

    fun offersStop(job: CronJob): Boolean =
        taskOffersStop(job, _state.value.tracksLiveRuns, _state.value.runningCrons.runningElapsedFor(job) != null)

    val offersMissedRuns: Boolean
        get() = taskOffersMissedRuns(_state.value.tracksLiveRuns)

    fun isStopping(job: CronJob): Boolean = job.serverJobId in _state.value.stoppingCronIds

    /**
     * Stops the running Task in flight (#1872): POST cancel, keep the schedule, and say
     * whether the run stopped or finished before the cancel landed. The map of running jobs
     * is updated locally; the following quiet refresh reconciles with the host.
     */
    fun stopCron(job: CronJob) {
        val id = job.serverJobId ?: return
        if (id in _state.value.stoppingCronIds || _state.value.isMutating) return
        _state.update {
            it.copy(
                stoppingCronIds = it.stoppingCronIds + id,
                actionNotice = null,
                error = null,
                notice = null,
            )
        }
        viewModelScope.launch {
            val result = runSuspendCatching { repository.cancelCron(id) }
            result.fold(
                onSuccess = { response ->
                    val stopped = response.cancelled
                    _state.update { state ->
                        state.copy(
                            stoppingCronIds = state.stoppingCronIds - id,
                            runningCrons = if (stopped) state.runningCrons - id else state.runningCrons,
                            actionNotice = if (stopped) {
                                stopBanner(true, job.lastStatus)
                            } else {
                                response.detail?.trim()?.takeIf { it.isNotEmpty() }
                            },
                        )
                    }
                    if (stopped) refresh(clearNotice = false) else refreshTasksQuietly()
                },
                onFailure = { error ->
                    if (error is CancellationException) return@fold
                    _state.update { state ->
                        state.copy(
                            stoppingCronIds = state.stoppingCronIds - id,
                            error = error.message ?: "The server could not stop this task.",
                        )
                    }
                },
            )
        }
    }

    fun pauseOrResumeCron(job: CronJob) {
        mutate(if (job.isPaused) "Task resumed." else "Task paused.") {
            val id = job.serverJobId ?: return@mutate "Task id unavailable."
            if (job.isPaused) {
                repository.resumeCron(id).mutationError("The server could not resume this task.")
            } else {
                repository.pauseCron(id).mutationError("The server could not pause this task.")
            }
        }
    }

    fun loadCronOutput(job: CronJob) {
        openCronDetail(job)
    }

    fun openCronDetail(job: CronJob) {
        val id = job.serverJobId ?: return
        cronDetailJob?.cancel()
        cronHistoryJob?.cancel()
        cronRunOutputJob?.cancel()
        cronRunOutputToken += 1
        val historyGeneration = ++cronHistoryGeneration
        cronDetailJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    selectedCronDetail = job,
                    selectedCronOutput = null,
                    isLoadingCronOutput = true,
                    selectedCronRuns = emptyList(),
                    cronRunTotal = null,
                    cronRunOffset = 0,
                    isLoadingCronHistory = true,
                    isLoadingMoreCronHistory = false,
                    cronHistoryError = null,
                    selectedCronRun = null,
                    selectedCronRunOutput = null,
                    isLoadingCronRunOutput = false,
                    cronRunOutputError = null,
                    error = null,
                    notice = null,
                )
            }
            coroutineScope {
                launch {
                    runSuspendCatching { repository.cronOutput(id) }
                        .onSuccess { output ->
                            _state.update {
                                if (it.selectedCronDetail?.stableId == id) {
                                    it.copy(selectedCronOutput = output, isLoadingCronOutput = false)
                                } else {
                                    it
                                }
                            }
                        }
                        .onFailure { error ->
                            if (error is CancellationException) return@onFailure
                            _state.update {
                                if (it.selectedCronDetail?.stableId == id) {
                                    it.copy(isLoadingCronOutput = false, error = error.message ?: "Could not load task output.")
                                } else {
                                    it
                                }
                            }
                        }
                }
                launch {
                    fetchAndApplyFirstCronHistoryPage(jobId = id, generation = historyGeneration)
                }
            }
        }
    }

    private suspend fun fetchAndApplyFirstCronHistoryPage(jobId: String, generation: Long) {
        val result = runSuspendCatching {
            repository.cronHistory(jobId, offset = 0, limit = CRON_HISTORY_PAGE_SIZE)
        }
        if (generation != cronHistoryGeneration) return
        _state.update { state ->
            if (state.selectedCronDetail?.serverJobId != jobId) return@update state
            result.fold(
                onSuccess = { response ->
                    state.copy(
                        selectedCronRuns = response.runs.orEmpty().filter { !it.filename.isNullOrBlank() },
                        cronRunTotal = response.total,
                        cronRunOffset = CRON_HISTORY_PAGE_SIZE,
                        isLoadingCronHistory = false,
                        isLoadingMoreCronHistory = false,
                        cronHistoryError = null,
                    )
                },
                onFailure = { error ->
                    state.copy(
                        isLoadingCronHistory = false,
                        isLoadingMoreCronHistory = false,
                        cronHistoryError = error.message ?: "Could not load run history.",
                    )
                },
            )
        }
    }

    fun loadMoreCronHistory() {
        val snapshot = _state.value
        val jobId = snapshot.selectedCronDetail?.serverJobId ?: return
        if (!snapshot.canLoadMoreCronRuns || snapshot.isLoadingCronHistory || snapshot.isLoadingMoreCronHistory) return

        val offset = snapshot.cronRunOffset
        val generation = cronHistoryGeneration
        cronHistoryJob?.cancel()
        cronHistoryJob = viewModelScope.launch {
            _state.update { state ->
                if (state.selectedCronDetail?.serverJobId != jobId) {
                    state
                } else {
                    state.copy(isLoadingMoreCronHistory = true, cronHistoryError = null)
                }
            }
            val result = runSuspendCatching {
                repository.cronHistory(jobId, offset = offset, limit = CRON_HISTORY_PAGE_SIZE)
            }
            if (generation != cronHistoryGeneration) return@launch
            _state.update { state ->
                if (state.selectedCronDetail?.serverJobId != jobId) return@update state
                result.fold(
                    onSuccess = { response ->
                        val seen = state.selectedCronRuns.mapNotNullTo(mutableSetOf()) { it.filename }
                        val appended = response.runs.orEmpty().filter { run ->
                            val filename = run.filename
                            !filename.isNullOrBlank() && seen.add(filename)
                        }
                        state.copy(
                            selectedCronRuns = state.selectedCronRuns + appended,
                            cronRunTotal = response.total ?: state.cronRunTotal,
                            cronRunOffset = offset + CRON_HISTORY_PAGE_SIZE,
                            isLoadingMoreCronHistory = false,
                            cronHistoryError = null,
                        )
                    },
                    onFailure = { error ->
                        state.copy(
                            isLoadingMoreCronHistory = false,
                            cronHistoryError = error.message ?: "Could not load run history.",
                        )
                    },
                )
            }
        }
    }

    fun retryCronHistory() {
        val jobId = _state.value.selectedCronDetail?.serverJobId ?: return
        cronHistoryJob?.cancel()
        val generation = ++cronHistoryGeneration
        cronHistoryJob = viewModelScope.launch {
            _state.update { state ->
                if (state.selectedCronDetail?.serverJobId != jobId) {
                    state
                } else {
                    state.copy(isLoadingCronHistory = true, cronHistoryError = null)
                }
            }
            fetchAndApplyFirstCronHistoryPage(jobId = jobId, generation = generation)
        }
    }

    fun openCronRunOutput(run: CronRunSummary) {
        val filename = run.filename?.takeIf { it.isNotBlank() } ?: return
        val jobId = _state.value.selectedCronDetail?.serverJobId ?: return
        cronRunOutputJob?.cancel()
        val token = ++cronRunOutputToken
        cronRunOutputJob = viewModelScope.launch {
            _state.update { state ->
                if (state.selectedCronDetail?.serverJobId != jobId) {
                    state
                } else {
                    state.copy(
                        selectedCronRun = run,
                        selectedCronRunOutput = null,
                        isLoadingCronRunOutput = true,
                        cronRunOutputError = null,
                    )
                }
            }
            runSuspendCatching { repository.cronRunDetail(jobId, filename) }
                .onSuccess { response ->
                    _state.update { state ->
                        if (token != cronRunOutputToken || state.selectedCronRun?.filename != filename) {
                            state
                        } else {
                            state.copy(selectedCronRunOutput = response, isLoadingCronRunOutput = false)
                        }
                    }
                }
                .onFailure { error ->
                    if (error is CancellationException) return@onFailure
                    _state.update { state ->
                        if (token != cronRunOutputToken || state.selectedCronRun?.filename != filename) {
                            state
                        } else {
                            state.copy(
                                isLoadingCronRunOutput = false,
                                cronRunOutputError = error.message ?: "Could not load run output.",
                            )
                        }
                    }
                }
        }
    }

    fun retryCronRunOutput() {
        _state.value.selectedCronRun?.let(::openCronRunOutput)
    }

    fun dismissCronRunOutput() {
        cronRunOutputJob?.cancel()
        cronRunOutputToken += 1
        _state.update {
            it.copy(
                selectedCronRun = null,
                selectedCronRunOutput = null,
                isLoadingCronRunOutput = false,
                cronRunOutputError = null,
            )
        }
    }

    fun refreshCronDetailOutput() {
        val job = _state.value.selectedCronDetail ?: return
        openCronDetail(job)
    }

    fun dismissCronDetail() {
        cronDetailJob?.cancel()
        cronHistoryJob?.cancel()
        cronRunOutputJob?.cancel()
        cronRunOutputToken += 1
        cronHistoryGeneration += 1
        _state.update {
            it.copy(
                selectedCronDetail = null,
                selectedCronOutput = null,
                isLoadingCronOutput = false,
                selectedCronRuns = emptyList(),
                cronRunTotal = null,
                cronRunOffset = 0,
                isLoadingCronHistory = false,
                isLoadingMoreCronHistory = false,
                cronHistoryError = null,
                selectedCronRun = null,
                selectedCronRunOutput = null,
                isLoadingCronRunOutput = false,
                cronRunOutputError = null,
            )
        }
    }

    fun openCreateTask() {
        setTaskDraft(CronTaskDraft(initialDeliver = "local"))
    }

    fun openEditTask(job: CronJob) {
        val deliver = job.deliver ?: "local"
        setTaskDraft(
            CronTaskDraft(
                    editingJobId = job.serverJobId,
                    name = job.name.orEmpty(),
                    prompt = job.prompt ?: job.command.orEmpty(),
                    schedule = job.editableScheduleText,
                    deliver = deliver,
                    initialDeliver = deliver,
                    skillsText = job.skills.orEmpty().joinToString(", "),
                    model = job.model.orEmpty(),
                    provider = job.provider.orEmpty(),
                    profile = job.profile.orEmpty(),
                    toastNotifications = job.toastNotifications ?: true,
                    missedRuns = CronMissedRuns.from(job.catchUp),
            ),
        )
    }

    fun updateTaskDraft(draft: CronTaskDraft) {
        val boundedDraft = draft.boundedForPersistence()
        savedStateHandle?.setBoundedEncodedState(SAVED_TASK_DRAFT, HermesJson.encodeToString(boundedDraft))
        _state.update { it.copy(taskDraft = boundedDraft, error = null) }
    }

    fun dismissTaskEditor() {
        savedStateHandle?.remove<String>(SAVED_TASK_DRAFT)
        _state.update { it.copy(taskDraft = null) }
    }

    fun saveTaskDraft() {
        val draft = _state.value.taskDraft ?: return
        val prompt = draft.prompt.trim()
        val schedule = draft.schedule.trim()
        if (prompt.isBlank()) {
            _state.update { it.copy(error = "Prompt is required.") }
            return
        }
        if (schedule.isBlank()) {
            _state.update { it.copy(error = "Schedule is required.") }
            return
        }
        mutate(if (draft.isEditing) "Task updated." else "Task created.") {
            val editingJob = draft.editingJobId?.let { id -> _state.value.crons.firstOrNull { it.serverJobId == id } }
            val error = if (draft.isEditing) {
                repository.updateCron(
                    CronUpdateRequest(
                        jobId = draft.editingJobId ?: return@mutate "Task id unavailable.",
                        prompt = prompt,
                        schedule = schedule,
                        name = draft.name.trim().ifBlank { null },
                        deliver = draft.deliver.trim().ifBlank { null },
                        skills = draft.skills,
                        model = draft.model.trim().ifBlank { null },
                        provider = draft.provider.trim().ifBlank { null },
                        profile = draft.profile.trim().ifBlank { null },
                        toastNotifications = draft.toastNotifications,
                        catchUp = draft.missedRuns.catchUp,
                        sendsCatchUp = editingJob?.let { draft.missedRuns.isChangedFrom(it) } ?: false,
                    ),
                ).mutationError("The server could not update this task.")
            } else {
                repository.createCron(
                    CronCreateRequest(
                        prompt = prompt,
                        schedule = schedule,
                        name = draft.name.trim().ifBlank { null },
                        deliver = draft.deliver.trim().ifBlank { null },
                        skills = draft.skills,
                        model = draft.model.trim().ifBlank { null },
                        provider = draft.provider.trim().ifBlank { null },
                        profile = draft.profile.trim().ifBlank { null },
                        toastNotifications = draft.toastNotifications,
                        catchUp = draft.missedRuns.catchUp,
                    ),
                ).mutationError("The server could not create this task.")
            }
            if (error == null) {
                savedStateHandle?.remove<String>(SAVED_TASK_DRAFT)
                _state.update { it.copy(taskDraft = null) }
            }
            error
        }
    }

    fun requestDeleteCron(job: CronJob) {
        _state.update { it.copy(pendingDeleteCron = job, error = null) }
    }

    fun dismissDeleteCron() {
        _state.update { it.copy(pendingDeleteCron = null) }
    }

    fun confirmDeleteCron() {
        val job = _state.value.pendingDeleteCron ?: return
        mutate("Task deleted.") {
            val id = job.serverJobId ?: return@mutate "Task id unavailable."
            repository.deleteCron(id).mutationError("The server could not delete this task.")
        }
        _state.update { it.copy(pendingDeleteCron = null) }
    }

    fun loadSkill(skill: SkillSummary) {
        val name = skill.name ?: return
        skillDetailJob?.cancel()
        skillDetailJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    isMutating = true,
                    error = null,
                    notice = null,
                    selectedSkillName = name,
                    selectedSkill = null,
                    selectedSkillFileName = null,
                    selectedSkillFileContent = null,
                    isLoadingSkillFile = false,
                )
            }
            runSuspendCatching { repository.skillContent(name) }
                .onSuccess { detail ->
                    _state.update {
                        if (it.selectedSkillName == name) it.copy(selectedSkill = detail, isMutating = false) else it
                    }
                }
                .onFailure { error ->
                    if (error is CancellationException) return@onFailure
                    _state.update {
                        if (it.selectedSkillName == name) {
                            it.copy(isMutating = false, error = error.message ?: "Could not load skill.")
                        } else {
                            it
                        }
                    }
                }
        }
    }

    fun dismissSkillDetail() {
        skillDetailJob?.cancel()
        skillFileJob?.cancel()
        _state.update {
            it.copy(
                selectedSkillName = null,
                selectedSkill = null,
                selectedSkillFileName = null,
                selectedSkillFileContent = null,
                isMutating = false,
                isLoadingSkillFile = false,
            )
        }
    }

    fun loadSkillLinkedFile(fileName: String) {
        val name = _state.value.selectedSkillName ?: _state.value.selectedSkill?.name ?: return
        skillFileJob?.cancel()
        skillFileJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    selectedSkillFileName = fileName,
                    selectedSkillFileContent = null,
                    isLoadingSkillFile = true,
                    error = null,
                    notice = null,
                )
            }
            runSuspendCatching { repository.skillContent(name, fileName) }
                .onSuccess { detail ->
                    _state.update {
                        if (it.selectedSkillName != name || it.selectedSkillFileName != fileName) return@update it
                        it.copy(
                            selectedSkillFileContent = detail.content ?: detail.error ?: "",
                            isLoadingSkillFile = false,
                        )
                    }
                }
                .onFailure { error ->
                    if (error is CancellationException) return@onFailure
                    _state.update {
                        if (it.selectedSkillName != name || it.selectedSkillFileName != fileName) return@update it
                        it.copy(
                            selectedSkillFileContent = "Could not load file: ${error.message ?: "Unknown error"}",
                            isLoadingSkillFile = false,
                        )
                    }
                }
        }
    }

    fun dismissSkillLinkedFile() {
        skillFileJob?.cancel()
        _state.update {
            it.copy(
                selectedSkillFileName = null,
                selectedSkillFileContent = null,
                isLoadingSkillFile = false,
            )
        }
    }

    fun updateSkillSearchText(value: String) {
        _state.update { it.copy(skillSearchText = value, error = null) }
    }

    fun toggleSkill(skill: SkillSummary) {
        val name = skill.toggleSkillName ?: return
        if (!skill.canToggleSkill || name in _state.value.togglingSkillNames) return
        val enable = skill.disabled == true
        val optimisticDisabled = !enable
        viewModelScope.launch {
            _state.update {
                it.copy(
                    skills = it.skills.withSkillDisabled(name, optimisticDisabled),
                    togglingSkillNames = it.togglingSkillNames + name,
                    error = null,
                    notice = null,
                )
            }
            runSuspendCatching { repository.toggleSkill(name, enable) }
                .onSuccess { response ->
                    val confirmed = response.error.isNullOrBlank() && response.ok != false && (
                        response.ok == true ||
                            (response.name?.trim() == name && response.enabled == enable)
                        )
                    if (confirmed) {
                        _state.update {
                            it.copy(
                                togglingSkillNames = it.togglingSkillNames - name,
                                notice = if (enable) "Skill enabled." else "Skill disabled.",
                            )
                        }
                        refresh(clearNotice = false)
                    } else {
                        _state.update {
                            it.copy(
                                skills = it.skills.withSkillDisabled(name, skill.disabled),
                                togglingSkillNames = it.togglingSkillNames - name,
                                error = response.error ?: "The server could not update this skill.",
                            )
                        }
                    }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            skills = it.skills.withSkillDisabled(name, skill.disabled),
                            togglingSkillNames = it.togglingSkillNames - name,
                            error = error.message ?: "Could not update skill.",
                        )
                    }
                }
        }
    }

    fun selectMemorySection(section: String) {
        val memory = _state.value.memory
        savedStateHandle?.setBoundedString(SAVED_MEMORY_SECTION, section)
        persistMemoryDraft(memory.sectionText(section), editingSection = null)
        _state.update { it.copy(memorySection = section, memoryDraft = memory.sectionText(section), error = null, notice = null) }
    }

    fun openMemoryEditor(section: String) {
        val memory = _state.value.memory
        savedStateHandle?.setBoundedString(SAVED_MEMORY_SECTION, section)
        persistMemoryDraft(memory.sectionText(section), editingSection = section)
        _state.update {
            it.copy(
                memorySection = section,
                memoryDraft = memory.sectionText(section),
                editingMemorySection = section,
                error = null,
                notice = null,
            )
        }
    }

    fun dismissMemoryEditor() {
        savedStateHandle?.remove<String>(SAVED_EDITING_MEMORY_SECTION)
        _state.update { it.copy(editingMemorySection = null) }
    }

    fun updateMemoryDraft(value: String) {
        persistMemoryDraft(value, editingSection = _state.value.editingMemorySection)
        _state.update { it.copy(memoryDraft = value, error = null) }
    }

    fun saveMemory() {
        val section = _state.value.memorySection
        val content = _state.value.memoryDraft
        mutate(
            success = "Memory saved.",
            afterSuccess = {
                savedStateHandle?.remove<String>(SAVED_EDITING_MEMORY_SECTION)
                _state.update { it.copy(editingMemorySection = null) }
            },
        ) {
            val response = repository.writeMemory(section, content)
            if (response.isConfirmedMutation()) null else response.error ?: "The server did not confirm the memory update."
        }
    }

    private fun mutate(
        success: String,
        afterSuccess: () -> Unit = {},
        action: suspend () -> String?,
    ) {
        if (_state.value.isMutating) return
        _state.update { it.copy(isMutating = true, error = null, notice = null) }
        viewModelScope.launch {
            runSuspendCatching { action() }
                .onSuccess { error ->
                    if (error == null) {
                        _state.update { it.copy(isMutating = false, notice = success) }
                        afterSuccess()
                        refresh(clearNotice = false)
                    } else {
                        _state.update { it.copy(isMutating = false, error = error) }
                    }
                }
                .onFailure { error -> _state.update { it.copy(isMutating = false, error = error.message ?: "Panel action failed.") } }
        }
    }

    private fun setTaskDraft(draft: CronTaskDraft) {
        val boundedDraft = draft.boundedForPersistence()
        savedStateHandle?.setBoundedEncodedState(SAVED_TASK_DRAFT, HermesJson.encodeToString(boundedDraft))
        _state.update { it.copy(taskDraft = boundedDraft, error = null, notice = null) }
    }

    private fun persistMemoryDraft(value: String, editingSection: String?) {
        val handle = savedStateHandle ?: return
        if (value.length <= SavedStatePolicy.MaximumEncodedStateCharacters) {
            handle.set(SAVED_MEMORY_DRAFT, value)
            handle.setBoundedString(SAVED_EDITING_MEMORY_SECTION, editingSection)
        } else {
            handle.remove<String>(SAVED_MEMORY_DRAFT)
            handle.remove<String>(SAVED_EDITING_MEMORY_SECTION)
        }
    }

    private companion object {
        const val SAVED_TASK_DRAFT = "panels_task_draft"
        const val SAVED_MEMORY_SECTION = "panels_memory_section"
        const val SAVED_MEMORY_DRAFT = "panels_memory_draft"
        const val SAVED_EDITING_MEMORY_SECTION = "panels_editing_memory_section"
    }
}

private fun CronTaskDraft.boundedForPersistence(): CronTaskDraft = copy(
    editingJobId = editingJobId?.let { SavedStatePolicy.boundedInput(it) },
    name = SavedStatePolicy.boundedInput(name),
    prompt = SavedStatePolicy.boundedInput(prompt),
    schedule = SavedStatePolicy.boundedInput(schedule),
    deliver = SavedStatePolicy.boundedInput(deliver),
    initialDeliver = initialDeliver?.let { SavedStatePolicy.boundedInput(it) },
    skillsText = SavedStatePolicy.boundedInput(skillsText),
    model = SavedStatePolicy.boundedInput(model),
    provider = SavedStatePolicy.boundedInput(provider),
    profile = SavedStatePolicy.boundedInput(profile),
)

val CronJob.stableId: String?
    get() = jobId ?: id ?: name

val CronJob.serverJobId: String?
    get() = jobId ?: id

private fun com.uzairansar.hermex.core.model.CronMutationResponse.mutationError(fallback: String): String? =
    error?.trim()?.takeIf { it.isNotBlank() } ?: fallback.takeUnless { isConfirmedMutation() }

val CronJob.displayName: String
    get() = name?.takeIf { it.isNotBlank() }
        ?: prompt?.lineSequence()?.firstOrNull()?.take(60)
        ?: stableId
        ?: "Task"

val CronJob.scheduleText: String
    get() = scheduleDisplay
        ?: schedule?.displayText
        ?: command
        ?: "manual"

val CronJob.isPaused: Boolean
    get() = paused == true || state.equals("paused", ignoreCase = true)

val CronJob.editableScheduleText: String
    get() = schedule?.displayText ?: scheduleDisplay.orEmpty()

fun Map<String, Double>.runningElapsedFor(job: CronJob): Double? =
    job.jobId?.let { this[it] } ?: job.id?.let { this[it] }

val SkillSummary.toggleSkillName: String?
    get() = name?.trim()?.takeIf { it.isNotEmpty() }

val SkillSummary.canToggleSkill: Boolean
    get() = disabled != null && toggleSkillName != null

private fun MemoryResponse?.sectionText(section: String): String {
    if (this == null) return ""
    return when (section) {
        "user" -> user.orEmpty()
        "soul" -> soul.orEmpty()
        else -> memory.plainText().orEmpty()
    }
}

private fun JsonElement?.plainText(): String? {
    if (this == null) return null
    return (this as? JsonPrimitive)?.contentOrNull ?: toString()
}

private fun List<SkillSummary>.withSkillDisabled(name: String, disabled: Boolean?): List<SkillSummary> =
    map { skill ->
        if (skill.toggleSkillName == name) {
            skill.copy(disabled = disabled, enabled = disabled?.not())
        } else {
            skill
        }
    }

private fun runningElapsedWithLive(crons: List<CronJob>, running: Map<String, Double>): Map<String, Double> {
    if (crons.isEmpty()) return running
    val merged = running.toMutableMap()
    crons.forEach { job ->
        val id = job.serverJobId ?: return@forEach
        if (job.isCurrentlyRunning && id !in merged) merged[id] = 0.0
    }
    return merged
}

private fun List<CronJob>.sortedForTasks(runningCrons: Map<String, Double>): List<CronJob> =
    sortedWith { left, right ->
        val leftRunning = runningCrons.runningElapsedFor(left) != null
        val rightRunning = runningCrons.runningElapsedFor(right) != null
        val leftNext = left.nextRunAt?.epochSeconds
        val rightNext = right.nextRunAt?.epochSeconds
        when {
            leftRunning && !rightRunning -> -1
            !leftRunning && rightRunning -> 1
            leftNext != null && rightNext != null -> leftNext.compareTo(rightNext)
            leftNext != null -> -1
            rightNext != null -> 1
            else -> String.CASE_INSENSITIVE_ORDER.compare(left.displayName, right.displayName)
        }
    }
