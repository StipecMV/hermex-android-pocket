package com.uzairansar.hermex.ui.move

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.uzairansar.hermex.data.secure.ServerAccount
import com.uzairansar.hermex.move.MoveDestinationProfile
import com.uzairansar.hermex.move.MoveJournalKey
import com.uzairansar.hermex.move.MoveJournalOpened
import com.uzairansar.hermex.move.MovePause
import com.uzairansar.hermex.move.MoveStartFailure
import com.uzairansar.hermex.move.MoveToHermesEnvironment
import com.uzairansar.hermex.move.MoveToHermesLocation
import com.uzairansar.hermex.move.MoveToHermesProfileMapping
import com.uzairansar.hermex.move.MoveToHermesReview
import com.uzairansar.hermex.move.MoveToHermesRunner
import com.uzairansar.hermex.move.MoveToHermesScan
import com.uzairansar.hermex.move.MoveToHermesState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The Move to Hermes screen's model (#147), ported from iOS `MoveToHermesModel`: it reads what
 * Review shows without changing either server (the destination's Profile roster and a scan), then
 * hands the frozen Review to [MoveToHermesRunner.start], which owns everything after it. The
 * screen then shows the runner's state.
 *
 * The screen owns every task it runs ([work]), so leaving it (`close`) cancels the scan, which
 * changed nothing, or pauses a move, whose journal Resume picks up. Nothing is deleted before
 * Done.
 *
 * Android differences, each deliberate (see `docs/porting/decisions.md` § F8):
 * - There is no saved per-server Hermes sign-in, so the destination is always a configured
 *   dashboard the user picks (iOS's D step), never an implicit saved host.
 * - There is no move record: the journal is the record, so a paused move is found by opening the
 *   journals of the configured destinations, and Done deletes it.
 * - There is no import step, draft store or push-pairing carry, so Review counts what a scan
 *   found and the report lists metadata writes only.
 */
class MoveToHermesViewModel(
    private val source: ServerAccount,
    destinations: List<ServerAccount>,
    private val environment: MoveToHermesEnvironment,
    private val scopeOverride: CoroutineScope? = null,
) : ViewModel() {

    /** The screen's coroutine scope: the ViewModel's own, unless a test supplies one. */
    private val scope: CoroutineScope get() = scopeOverride ?: viewModelScope

    private val _state = MutableStateFlow(
        MoveToHermesUiState(
            source = source,
            destinations = destinations.filter { it.id != source.id },
        ),
    )

    /** What the screen renders; a Compose route collects this. */
    val state: StateFlow<MoveToHermesUiState> = _state.asStateFlow()

    private var runner: MoveToHermesRunner? = null
    private var entries: List<MoveToHermesScan.Entry> = emptyList()

    /** The screen's one task: a scan, or a pass. Replaced by the next call. */
    private var work: Job? = null

    /** The live step a pass reports while it runs. */
    private var stepJob: Job? = null

    // MARK: Opening

    /** Shows where this source's move stands, or asks which host takes it (iOS `open`). */
    fun open() {
        work?.cancel()
        _state.update { it.copy(screen = MoveToHermesScreen.Loading) }
        work = scope.launch {
            when (val held = findJournal()) {
                null -> _state.update { it.copy(screen = MoveToHermesScreen.ChooseHost) }
                else -> restore(held.destination, held.opened)
            }
        }
    }

    private class HeldJournal(val destination: ServerAccount, val opened: MoveJournalOpened)

    /** The first configured destination whose journal exists, in registry order. */
    private suspend fun findJournal(): HeldJournal? {
        for (destination in _state.value.destinations) {
            when (val opened = environment.openJournal(key(destination))) {
                MoveJournalOpened.Missing -> Unit
                else -> return HeldJournal(destination, opened)
            }
        }
        return null
    }

    private suspend fun restore(destination: ServerAccount, opened: MoveJournalOpened) {
        _state.update { it.copy(destination = destination) }
        val runner = environment.runner(source, destination).also { runner = it }
        when (opened) {
            is MoveJournalOpened.Ready -> {
                // A finished journal shows its report again; an unfinished one waits for Resume.
                if (opened.journal.finishedReport != null) {
                    beginPass(runner)
                    afterPass(runner, runner.resume())
                } else {
                    _state.update {
                        it.copy(screen = MoveToHermesScreen.Paused(MovePause.WorkLeft), snapshot = runner.snapshot())
                    }
                }
            }
            MoveJournalOpened.Damaged ->
                _state.update { it.copy(screen = MoveToHermesScreen.Paused(MovePause.Damaged)) }
            MoveJournalOpened.Unreadable ->
                _state.update { it.copy(screen = MoveToHermesScreen.Paused(MovePause.Unreadable)) }
            MoveJournalOpened.Missing ->
                _state.update { it.copy(screen = MoveToHermesScreen.ChooseHost) }
        }
    }

    // MARK: Choosing a host and scanning

    /** D's pick of a configured Hermes host: scan against it. */
    fun choose(destination: ServerAccount) {
        if (destination.id == source.id) return
        _state.update { it.copy(destination = destination) }
        scan()
    }

    /**
     * Reads what Review shows (iOS A1b): the destination's Profiles, the source's chats and where
     * each chat is. Changes nothing on either server.
     */
    fun scan() {
        val destination = _state.value.destination ?: return
        work?.cancel()
        work = scope.launch { scan(destination) }
    }

    /** Try Again after the check stopped where it happened. */
    fun retryScan() = scan()

    private suspend fun scan(destination: ServerAccount) {
        entries = emptyList()
        _state.update {
            it.copy(screen = MoveToHermesScreen.Checking, checking = MoveCheckingUi(), review = null)
        }
        val profiles = try {
            environment.destinationProfiles(destination)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            _state.update {
                it.copy(
                    checking = it.checking.copy(
                        hostError = error.message?.takeIf { message -> message.isNotBlank() }?.let(MoveCopy::Key),
                    ),
                )
            }
            return
        }
        if (profiles.isEmpty()) {
            _state.update {
                it.copy(
                    checking = it.checking.copy(
                        hostError = MoveCopy.format("Couldn’t read %@’s Profiles. Try again.", name(destination)),
                    ),
                )
            }
            return
        }
        _state.update { it.copy(checking = it.checking.copy(signedIn = true)) }
        val transport = environment.reads(source, destination)
        val result = try {
            MoveToHermesScan.run(transport, profiles.map { it.name }) { located, total ->
                _state.update { state ->
                    state.copy(checking = state.checking.copy(chats = total, located = located))
                }
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            _state.update { it.copy(checking = it.checking.copy(sourceFailed = true)) }
            return
        }
        if (!scope.isActive) return
        if (result.running.isNotEmpty()) {
            _state.update { it.copy(screen = MoveToHermesScreen.Refused(MoveRefusal.Running(result.running.size))) }
            return
        }
        entries = result.entries
        val review = review(result, profiles)
        _state.update {
            it.copy(screen = MoveToHermesScreen.Review, review = review, mapping = initialMapping(review))
        }
    }

    /** Review's Profiles: every source Profile the scan listed, with its chat count (iOS `review`). */
    private fun review(result: MoveToHermesScan.Result, destinationProfiles: List<MoveDestinationProfile>): MoveReviewUi {
        val chatCounts = result.entries.groupingBy { it.chat.profile }.eachCount()
        val names = chatCounts.keys.sortedWith(compareBy({ if (it == "default") "" else it }))
        val choices = names.map { profile ->
            MoveProfileChoiceUi(
                source = profile,
                chats = chatCounts[profile] ?: 0,
                sameName = destinationProfiles.any { it.name == profile },
            )
        }
        val review = MoveReviewUi(
            hermesProfiles = destinationProfiles.map { it.name },
            hermesDefault = destinationProfiles.firstOrNull { it.isDefault }?.name,
            profiles = choices,
            onlyProfile = result.onlyProfile,
        )
        val mapping = initialMapping(review)
        return review.copy(counts = counts(result.entries, mapping))
    }

    /**
     * A same-name destination Profile is preselected, else the host's default; a host with one
     * Profile has nowhere else to send an unmatched one, so that Profile is preselected too
     * (#562). Any other unmatched Profile is left for Review to choose.
     */
    private fun initialMapping(review: MoveReviewUi): Map<String, MoveProfileDestination> = buildMap {
        val fallback = review.hermesDefault?.takeIf { review.hermesProfiles.contains(it) }
            ?: review.hermesProfiles.singleOrNull()
        for (choice in review.profiles) {
            val destination = when {
                choice.sameName -> MoveProfileDestination.Hermes(choice.source)
                fallback != null -> MoveProfileDestination.Hermes(fallback)
                else -> null
            }
            if (destination != null) put(choice.source, destination)
        }
    }

    /** Review's counts under the current mapping (iOS A2). */
    private fun counts(entries: List<MoveToHermesScan.Entry>, mapping: Map<String, MoveProfileDestination>): MoveReviewCountsUi {
        var present = 0
        var notCopied = 0
        var unchecked = 0
        for (entry in entries) {
            when (entry.location) {
                is MoveToHermesLocation.Present -> present += 1
                MoveToHermesLocation.Unknown, is MoveToHermesLocation.Ambiguous -> unchecked += 1
                MoveToHermesLocation.Missing -> if (mapping[entry.chat.profile] is MoveProfileDestination.Hermes) {
                    notCopied += 1
                }
            }
        }
        return MoveReviewCountsUi(present = present, notCopied = notCopied, unchecked = unchecked)
    }

    /** The destination Profile one source Profile's chats go to, as Review's picker sets it. */
    fun chooseProfile(sourceProfile: String, destinationProfile: String) {
        setMapping(sourceProfile, MoveProfileDestination.Hermes(destinationProfile))
    }

    /** Keeps one source Profile's chats on the source (iOS `pick(.keepOnWebui)`, #562). */
    fun keepOnWebui(sourceProfile: String) {
        setMapping(sourceProfile, MoveProfileDestination.KeepOnWebui)
    }

    private fun setMapping(sourceProfile: String, destination: MoveProfileDestination) {
        val mapping = _state.value.mapping.toMutableMap().apply { put(sourceProfile, destination) }
        _state.update {
            it.copy(mapping = mapping, review = it.review?.copy(counts = counts(entries, mapping)))
        }
    }

    /** The first source Profile still without a choice; Move waits for it (iOS `unchosenProfile`). */
    fun unchosenProfile(): String? =
        _state.value.review?.profiles?.firstOrNull { _state.value.mapping[it.source] == null }?.source

    // MARK: Running

    /** Freezes Review and starts the move (iOS `move`). */
    fun move() {
        val destination = _state.value.destination ?: return
        val review = _state.value.review ?: return
        if (unchosenProfile() != null) return
        val mapping = _state.value.mapping
        val frozen = MoveToHermesReview(
            firstMove = true,
            profiles = review.profiles.mapNotNull { choice ->
                (mapping[choice.source] as? MoveProfileDestination.Hermes)
                    ?.let { MoveToHermesProfileMapping(choice.source, it.profile) }
            },
            keptOnWebui = review.profiles.filter { mapping[it.source] == MoveProfileDestination.KeepOnWebui }.map { it.source },
            hermesProfiles = review.hermesProfiles,
            entries = entries,
            onlyProfile = review.onlyProfile,
        )
        val runner = environment.runner(source, destination).also { runner = it }
        runPass(runner) { it.start(frozen) }
    }

    /** Another pass, resuming from the journal (iOS `resume`). */
    fun resume() {
        val runner = runner ?: return
        runPass(runner) { it.resume() }
    }

    /** Finish with What's Done: sends nothing, then shows the report (iOS `finishEarly`). */
    fun finishEarly() {
        val runner = runner ?: return
        runPass(runner) { it.finishEarly() }
    }

    /** Done: acknowledges the report, which deletes its journal. The route then leaves the screen. */
    suspend fun done() {
        runner?.acknowledge()
        environment.release()
    }

    /** Start Over after a damaged journal: deletes it and scans again (no move record to repeat). */
    fun startOver() {
        val destination = _state.value.destination ?: return
        work?.cancel()
        stepJob?.cancel()
        work = scope.launch {
            runner?.acknowledge()
            environment.discardJournal(key(destination))
            scan(destination)
        }
    }

    /** The screen closed: a scan stops with nothing changed, a pass pauses where it is (iOS `close`). */
    fun close() {
        work?.cancel()
        work = null
        stepJob?.cancel()
        stepJob = null
        environment.release()
    }

    override fun onCleared() {
        close()
        super.onCleared()
    }

    /**
     * Runs one runner call as the screen's task, showing its live step, then the runner's state
     * with the counts a pause shows (iOS `runPass`).
     */
    private fun runPass(runner: MoveToHermesRunner, call: suspend (MoveToHermesRunner) -> MoveToHermesState) {
        work?.cancel()
        beginPass(runner)
        work = scope.launch {
            val result = try {
                call(runner)
            } catch (cancellation: CancellationException) {
                throw cancellation
            }
            afterPass(runner, result)
        }
    }

    /** Marks a pass running and follows its step until [afterPass] stops it. */
    private fun beginPass(runner: MoveToHermesRunner) {
        stepJob?.cancel()
        _state.update { it.copy(screen = MoveToHermesScreen.Progress(null)) }
        stepJob = scope.launch {
            runner.state.collect { state ->
                if (state is MoveToHermesState.Running) {
                    _state.update { it.copy(screen = MoveToHermesScreen.Progress(state.step)) }
                }
            }
        }
    }

    private suspend fun afterPass(runner: MoveToHermesRunner, result: MoveToHermesState) {
        stepJob?.cancel()
        stepJob = null
        val snapshot = try {
            runner.snapshot()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            null
        }
        _state.update { state ->
            when (result) {
                is MoveToHermesState.Finished ->
                    state.copy(screen = MoveToHermesScreen.Finished(result.report), snapshot = snapshot)
                is MoveToHermesState.Paused -> state.copy(
                    screen = when (val pause = result.pause) {
                        // iOS reports a pass stopped by its own caller as work left (3A).
                        MovePause.Cancelled -> MoveToHermesScreen.Paused(MovePause.WorkLeft)
                        is MovePause.Streaming -> MoveToHermesScreen.Refused(MoveRefusal.Running(pause.chats))
                        MovePause.SourceUnreadable -> MoveToHermesScreen.Refused(MoveRefusal.SourceUnreadable)
                        else -> MoveToHermesScreen.Paused(pause)
                    },
                    snapshot = snapshot,
                )
                is MoveToHermesState.NotStarted ->
                    state.copy(screen = MoveToHermesScreen.CouldNotStart(result.failure), snapshot = snapshot)
                is MoveToHermesState.Running ->
                    state.copy(screen = MoveToHermesScreen.Progress(result.step), snapshot = snapshot)
                MoveToHermesState.Idle -> state.copy(
                    // A start cancelled before its journal was written has nothing to resume.
                    screen = if (snapshot != null) {
                        MoveToHermesScreen.Paused(MovePause.WorkLeft)
                    } else {
                        MoveToHermesScreen.CouldNotStart(MoveStartFailure.JOURNAL)
                    },
                    snapshot = snapshot,
                )
            }
        }
    }

    private fun key(destination: ServerAccount) = MoveJournalKey(source.id, destination.id)

    private fun name(server: ServerAccount) = MoveToHermesPresentation.name(server)
}
