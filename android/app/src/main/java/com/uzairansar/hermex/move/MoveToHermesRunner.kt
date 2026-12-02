package com.uzairansar.hermex.move

import com.uzairansar.hermex.move.MoveToHermesReconcile.Operation
import com.uzairansar.hermex.move.MoveToHermesReconcile.Planned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive

/**
 * The source server's streaming chats (iOS R4): a Move waits while any chat is still receiving a
 * reply, so no reply is lost mid-move.
 */
fun interface MoveRunningProbe {
    /**
     * The chats the source is streaming into right now, or null when its list can't be read, which
     * is unknown, never "none".
     */
    suspend fun running(): Set<String>?

    companion object {
        /** A probe for a caller that has nothing to wait for, such as a source that is gone. */
        fun none(): MoveRunningProbe = MoveRunningProbe { emptySet() }
    }
}

/** What a runner is doing, for callers rather than for rendering (#147 renders it). */
sealed interface MoveToHermesState {
    data object Idle : MoveToHermesState

    data class Running(val step: MoveStep) : MoveToHermesState

    data class Paused(val pause: MovePause) : MoveToHermesState

    data class Finished(val report: MoveToHermesReport) : MoveToHermesState

    /** Nothing was journaled or changed. */
    data class NotStarted(val failure: MoveStartFailure) : MoveToHermesState
}

/** The passes a runner reports as it works (iOS `MoveToHermesRunner.Step`). */
enum class MoveStep {
    RECONCILING,
    FINISHING,
}

/** Why a pass stopped with work its caller can resume. */
sealed interface MovePause {
    /** The caller cancelled the pass: it stops at the next request. */
    data object Cancelled : MovePause

    /** The pass ended with work a resume can try again. */
    data object WorkLeft : MovePause

    /** The journal couldn't be written; nothing more was sent. */
    data object SaveFailed : MovePause

    /** The journal can't be trusted. Start over from a fresh scan. */
    data object Damaged : MovePause

    /** The journal can't be read right now. Try again later. */
    data object Unreadable : MovePause

    /** The source is streaming into [chats] chats, so a pass waits. */
    data class Streaming(val chats: Int) : MovePause

    /** The source's list couldn't be read, so a streaming chat can't be ruled out. */
    data object SourceUnreadable : MovePause
}

/** Why nothing was started. */
enum class MoveStartFailure {
    /** This move already has a journal: resume or finish it first. */
    ALREADY_STARTED,

    /** The journal couldn't be written, so nothing was started. */
    JOURNAL,
}

/** What a paused or finished move works out to, for a caller that shows counts (#147). */
data class MoveSnapshot(
    /** The report as things stand, or the saved final report. */
    val report: MoveToHermesReport,
    /** Every chat the scan listed. */
    val total: Int,
    /** Writes a resume would send. */
    val changesLeft: Int,
    /** Chats in Hermes whose titles, pins and folders aren't planned yet. */
    val unplanned: Int,
)

/**
 * Runs one Move to Hermes after the user confirms it, and resumes it after any interruption
 * (#1216).
 *
 * A pass after [start]:
 * 1. Waits while the source is streaming into a chat ([MoveRunningProbe]).
 * 2. Plans the chats in [MoveToHermesReview] that Hermes holds, logging the plan before anything
 *    is sent; a write logged with no result is only ever settled by reading, never resent.
 * 3. Applies the planned writes, journaling each one before it goes out, at most
 *    [MoveToHermesRequests.PER_SERVER] requests in flight.
 * 4. Reports; a pass with work left pauses for [resume], and [finishEarly] ends it with what is
 *    left reported as it stands.
 *
 * The journal is the only state: every pass folds it again, so a pass after a process death
 * performs only what the journal doesn't already show as done.
 *
 * Android has no import ("copy") step or draft store yet, so this runner writes metadata only;
 * iOS's copy, push-pairing and draft passes are not ported (see `docs/porting/decisions.md` § F8).
 */
class MoveToHermesRunner(
    /** The source and destination this runner moves between; also the journal's key. */
    val key: MoveJournalKey,
    private val storage: MoveToHermesJournalStorage,
    private val reads: MoveToHermesReadTransport,
    private val writes: MoveToHermesWrites,
    private val running: MoveRunningProbe = MoveRunningProbe.none(),
) {
    private val _state = MutableStateFlow<MoveToHermesState>(MoveToHermesState.Idle)

    /** What the last call left the move doing; a caller renders this. */
    val state: StateFlow<MoveToHermesState> = _state.asStateFlow()

    private var journal: MoveToHermesJournal? = null

    /**
     * Freezes [review] into a new journal, then runs the first pass. A move that already has a
     * journal isn't started again: it is resumed. A lost or damaged journal on a move whose record
     * says it never completed is recovered as a first pass over [MoveToHermesReview.recovering].
     */
    suspend fun start(review: MoveToHermesReview): MoveToHermesState {
        if (!storage.claim(key)) return publish(MoveToHermesState.NotStarted(MoveStartFailure.ALREADY_STARTED))
        try {
            var recovering = false
            when (storage.open(key)) {
                is MoveJournalOpened.Ready ->
                    return publish(MoveToHermesState.NotStarted(MoveStartFailure.ALREADY_STARTED))
                MoveJournalOpened.Missing -> Unit
                MoveJournalOpened.Damaged -> {
                    storage.discard(key)
                    recovering = true
                }
                MoveJournalOpened.Unreadable ->
                    return publish(MoveToHermesState.NotStarted(MoveStartFailure.ALREADY_STARTED))
            }
            val frozen = review.copy(recovering = recovering)
            val created = try {
                storage.create(key, frozen)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                return publish(MoveToHermesState.NotStarted(MoveStartFailure.JOURNAL))
            }
            journal = created
            if (!currentCoroutineContext().isActive) {
                created.discard()
                journal = null
                return publish(MoveToHermesState.Idle)
            }
            return runPass()
        } finally {
            storage.release(key)
        }
    }

    /**
     * Picks the move up from its journal: another pass, or the report again when the move already
     * has one. Nothing is picked up when there is no journal.
     */
    suspend fun resume(): MoveToHermesState {
        if (!storage.claim(key)) return _state.value
        try {
            journal = when (val opened = storage.open(key)) {
                is MoveJournalOpened.Ready -> opened.journal
                MoveJournalOpened.Missing -> return publish(MoveToHermesState.Idle)
                MoveJournalOpened.Damaged -> return publish(MoveToHermesState.Paused(MovePause.Damaged))
                MoveJournalOpened.Unreadable -> return publish(MoveToHermesState.Paused(MovePause.Unreadable))
            }
            return runPass()
        } finally {
            storage.release(key)
        }
    }

    /**
     * Finish with What's Done: ends a paused move now, with what is left reported as it stands.
     * Sends nothing.
     */
    suspend fun finishEarly(): MoveToHermesState {
        if (!storage.claim(key)) return _state.value
        try {
            val opened = when (val read = storage.open(key)) {
                is MoveJournalOpened.Ready -> read.journal
                MoveJournalOpened.Missing -> return publish(MoveToHermesState.Idle)
                MoveJournalOpened.Damaged -> return publish(MoveToHermesState.Paused(MovePause.Damaged))
                MoveJournalOpened.Unreadable -> return publish(MoveToHermesState.Paused(MovePause.Unreadable))
            }
            journal = opened
            return finish(opened, early = true)
        } finally {
            storage.release(key)
        }
    }

    /** Done: deletes the journal once the report has been handed over. */
    suspend fun acknowledge() {
        if (_state.value !is MoveToHermesState.Finished || storage.isClaimed(key)) return
        val held = journal
        if (held != null) held.discard() else storage.discard(key)
        journal = null
        _state.value = MoveToHermesState.Idle
    }

    /**
     * Where the move stands, read from the journal without changing [state]; null when there is
     * nothing to read or another runner holds it.
     */
    suspend fun snapshot(): MoveSnapshot? {
        val opened = journal ?: run {
            if (storage.isClaimed(key)) return null
            when (val read = storage.open(key)) {
                is MoveJournalOpened.Ready -> read.journal
                else -> return null
            }
        }
        val progress = MoveToHermesProgress(opened.review, opened.events)
        return MoveSnapshot(
            report = opened.finishedReport ?: progress.report(),
            total = opened.review.entries.size,
            changesLeft = progress.operationsToApply.size,
            unplanned = progress.unplannedTargets.size,
        )
    }

    // MARK: Pass

    private suspend fun runPass(): MoveToHermesState {
        val journal = journal ?: return _state.value
        if (journal.finishedReport != null) return finish(journal, early = false)
        when (val streaming = running.running()) {
            null -> return publish(MoveToHermesState.Paused(MovePause.SourceUnreadable))
            else -> if (streaming.isNotEmpty()) {
                return publish(MoveToHermesState.Paused(MovePause.Streaming(streaming.size)))
            }
        }
        try {
            reconcile(journal)
        } catch (cancellation: CancellationException) {
            publish(MoveToHermesState.Paused(MovePause.Cancelled))
            throw cancellation
        } catch (_: MoveJournalFailure) {
            return publish(MoveToHermesState.Paused(MovePause.SaveFailed))
        }
        val progress = MoveToHermesProgress(journal.review, journal.events)
        if (!currentCoroutineContext().isActive) return publish(MoveToHermesState.Paused(MovePause.Cancelled))
        if (progress.hasWorkLeft) return publish(MoveToHermesState.Paused(MovePause.WorkLeft))
        return finish(journal, early = false)
    }

    /**
     * Plans what isn't planned, settles the writes left in flight by a previous pass, then applies
     * the rest. Throws [MoveJournalFailure] when an intent can't be stored, before acting on it.
     */
    private suspend fun reconcile(journal: MoveToHermesJournal) {
        var progress = MoveToHermesProgress(journal.review, journal.events)
        val unplanned = progress.unplannedTargets
        if (unplanned.isNotEmpty()) {
            _state.value = MoveToHermesState.Running(MoveStep.RECONCILING)
            val planned = MoveToHermesReconcile.plan(unplanned, reads).filterValues { it != Planned.Unreadable }
            if (planned.isNotEmpty()) journal.append(MoveJournalEvent.Plans(planned))
        }
        progress = MoveToHermesProgress(journal.review, journal.events)
        val inFlight = progress.inFlightOperations
        if (inFlight.isNotEmpty() && currentCoroutineContext().isActive) {
            for ((operation, outcome) in MoveToHermesReconcile.settle(inFlight, reads)) {
                journal.append(MoveJournalEvent.Changed(operation, outcome))
            }
        }
        val operations = progress.operationsToApply
        if (operations.isEmpty() || !currentCoroutineContext().isActive) return
        _state.value = MoveToHermesState.Running(MoveStep.RECONCILING)
        var failure: MoveJournalFailure? = null
        val sent = LinkedHashMap<MoveToHermesProgress.ChangeKey, Operation>()
        val outcomes = MoveToHermesReconcile.apply(operations, reads, writes) { operation ->
            try {
                journal.append(MoveJournalEvent.Changing(operation))
            } catch (journalFailure: MoveJournalFailure) {
                failure = journalFailure
                throw journalFailure
            }
            sent[MoveToHermesProgress.ChangeKey.of(operation)] = operation
        }
        // A cancelled pass keeps its logged intents and no outcomes: a write that may have gone out
        // is settled by reading on the next pass, never resent.
        for (operation in operations) {
            val outcome = outcomes[operation] ?: continue
            // Logged as the write last sent, so a suffixed title retry reports the title it tried.
            journal.append(
                MoveJournalEvent.Changed(sent[MoveToHermesProgress.ChangeKey.of(operation)] ?: operation, outcome),
            )
        }
        failure?.let { throw it }
    }

    /**
     * Logs the report, before the move is reported finished, and keeps the journal for
     * [acknowledge]. A report already logged is reused, so a finish after a failed hand-over
     * reports the same thing.
     */
    private suspend fun finish(journal: MoveToHermesJournal, early: Boolean): MoveToHermesState {
        _state.value = MoveToHermesState.Running(MoveStep.FINISHING)
        val saved = journal.finishedReport
        val report = saved ?: run {
            val progress = MoveToHermesProgress(journal.review, journal.events)
            val report = progress.report(finishedEarly = early && progress.hasWorkLeft)
            try {
                journal.append(MoveJournalEvent.Finished(report))
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: MoveJournalFailure) {
                return publish(MoveToHermesState.Paused(MovePause.SaveFailed))
            }
            report
        }
        return publish(MoveToHermesState.Finished(report))
    }

    private fun publish(state: MoveToHermesState): MoveToHermesState {
        _state.value = state
        return state
    }
}
