package com.uzairansar.hermex.ui.settings

import com.uzairansar.hermex.core.model.HermesUpdateOutcome
import com.uzairansar.hermex.core.model.HermesUpdateReceipt
import com.uzairansar.hermex.core.model.HermesUpdateStatus
import com.uzairansar.hermex.core.model.HermesUpdateWait
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * One update of a Hermes host started from Settings (#211), as a pure reducer of what the host
 * answers. iOS `Features/Settings/HermesUpdateMachine.swift:17-224`, ported field for field: the
 * model reads what [nextRead] names about every 3 seconds and hands the answer to [handle], with
 * the time since the model began.
 *
 * The host's receipt is the outcome, over any exit code: the update restarts the dashboard,
 * which then no longer tracks the process and can report an exit code from an earlier run's
 * receipt. A receipt counts once it differs from [baseline], the one the host held before this
 * run; an exit code counts only while the dashboard still tracks the process ([pid]), and a
 * null one keeps waiting. A read that gets no answer means the dashboard is restarting. A
 * receipt that says success is done once `/api/health` answers on the release it installed.
 * Silence for [SILENCE_LIMIT] means the dashboard isn't coming back, and [CEILING] ends a wait
 * that hasn't finished on what the host last said. Both count only time the app watched: a gap
 * between two answers longer than [LONGEST_READ] (the app was suspended, or another server was
 * active) counts as one read.
 */
class HermesUpdateMachine(
    /** The receipt the host held before this run started. */
    val baseline: HermesUpdateReceipt?,
    /** The update process the host started; null when it didn't say. */
    val pid: Int?,
    at: Duration,
) {
    sealed interface State {
        /** Whether the run has stopped moving: nothing is read until the user asks. */
        val isSettled: Boolean

        /** The host is running the update and answering. */
        data object Applying : State {
            override val isSettled: Boolean = false
        }

        /** The host pauses the update until the work it names finishes (#1910). */
        data class Waiting(val wait: HermesUpdateWait) : State {
            override val isSettled: Boolean = false
        }

        /** The host took Cancel and is ending the update (#1910). */
        data object Cancelling : State {
            override val isSettled: Boolean = false
        }

        /** The host cancelled the update (#1910). */
        data object Cancelled : State {
            override val isSettled: Boolean = true
        }

        /** Hermes doesn't answer: the update is restarting the dashboard. */
        data object Recovering : State {
            override val isSettled: Boolean = false
        }

        /** The receipt says success and Hermes answers on [version], the release it installed. */
        data class Done(val version: String?) : State {
            override val isSettled: Boolean = true
        }

        /** The host's own words for a run that stopped part way; null when it gave none. */
        data class Partial(val summary: String?) : State {
            override val isSettled: Boolean = true
        }

        /** The run failed; the summary is the host's own words, null when it gave none. */
        data class Failed(val summary: String?) : State {
            override val isSettled: Boolean = true
        }

        /**
         * The update finished, but the dashboard didn't come back: silent for [SILENCE_LIMIT], or
         * still answering on [running], another release than the update installed.
         */
        data class NeedsDashboardRestart(val running: String?) : State {
            override val isSettled: Boolean = true
        }

        /** The host still runs the update at the ceiling. */
        data object StillRunning : State {
            override val isSettled: Boolean = true
        }
    }

    /** The read the model makes next. */
    enum class Read { Status, Receipt, Health }

    sealed interface Event {
        data class Status(val status: HermesUpdateStatus) : Event

        /** The status route answered 404: this host has no such action, so the receipt is read. */
        data object StatusMissing : Event

        /** The receipt route answered; null for its 404, no receipt yet. */
        data class Receipt(val receipt: HermesUpdateReceipt?) : Event

        /** `/api/health` answered with the running release. */
        data class Health(val version: String?) : Event

        /** A read got no answer from Hermes: a dropped connection, or a proxy's or tunnel's 5xx. */
        data object Unreachable : Event
    }

    var state: State = State.Applying
        private set

    /** "Check again" on a run that stopped without an outcome: its first answer decides. */
    var isRechecking: Boolean = false
        private set

    /** The host action this run waits on (#1910); null until a status names it. */
    var actionID: String? = null
        private set

    /** This run's receipt once it reports success, while the dashboard comes back. */
    private var succeeded: HermesUpdateReceipt? = null

    /** The process exited 0 while the dashboard still tracked it, and left no receipt. */
    private var exitedCleanly = false
    private var statusIsMissing = false
    private var lines: List<String> = emptyList()
    private var lastAnswer: Duration = at
    private var waitStarted: Duration = at

    /** When the last event arrived, to tell a read from a gap nobody watched. */
    private var lastEvent: Duration = at

    /** When the host said the run had finished, for a dashboard back on another release. */
    private var finishedAt: Duration? = null

    /** Whether the model stops reading. */
    val isSettled: Boolean get() = state.isSettled && !isRechecking

    val nextRead: Read?
        get() = when {
            isSettled -> null
            isFinished -> Read.Health
            statusIsMissing -> Read.Receipt
            else -> Read.Status
        }

    /** The host said the run ended well; only the dashboard's release is left to wait for. */
    private val isFinished: Boolean get() = succeeded != null || exitedCleanly

    fun handle(event: Event, now: Duration) {
        if (isSettled) return
        skipUnwatched(now)
        if (isRechecking) {
            isRechecking = false
            when (event) {
                Event.Unreachable -> return
                is Event.Health -> if (!isInstalled(event.version)) {
                    state = State.NeedsDashboardRestart(event.version)
                    return
                }
                else -> {
                    state = State.Applying
                    waitStarted = now
                }
            }
        }
        when (event) {
            Event.Unreachable ->
                if (SILENCE_LIMIT <= now - lastAnswer) {
                    state = State.NeedsDashboardRestart(running = null)
                } else if (state == State.Applying) {
                    state = State.Recovering
                }
            Event.StatusMissing -> {
                answered(now)
                statusIsMissing = true
            }
            is Event.Status -> {
                answered(now)
                lines = event.status.lines
                actionID = actionID ?: event.status.wait?.actionID
                val wait = event.status.wait
                val receipt = event.status.receipt
                if (wait != null && wait.isCancelled) {
                    state = State.Cancelled
                } else if (wait != null && (wait.isCancelling || wait.isWaiting)) {
                    state = if (wait.isCancelling) State.Cancelling else State.Waiting(wait)
                    waitStarted = now
                } else if (receipt != null && isThisRun(receipt)) {
                    finish(receipt, now)
                } else if (!event.status.running) {
                    val code = event.status.exitCode
                    if (code != null && pid != null && event.status.pid == pid) {
                        if (code == 0) {
                            exitedCleanly = true
                            finishedAt = now
                        } else {
                            state = State.Failed(summary())
                        }
                    }
                }
            }
            is Event.Receipt -> {
                answered(now)
                val receipt = event.receipt
                if (receipt != null && isThisRun(receipt)) finish(receipt, now)
            }
            is Event.Health -> {
                answered(now)
                val finished = finishedAt
                if (isInstalled(event.version)) {
                    state = State.Done(version = event.version ?: succeeded?.postVersion)
                } else if (finished != null && SILENCE_LIMIT <= now - finished) {
                    state = State.NeedsDashboardRestart(running = event.version)
                }
            }
        }
        // A finished run waits on the dashboard's release under `SILENCE_LIMIT` alone.
        if (!state.isSettled && !isFinished && CEILING <= now - waitStarted) expire()
    }

    /**
     * Ends a wait the model stopped watching, on what the host last said: still running if it
     * answered and hadn't finished, the dashboard to restart otherwise.
     */
    fun expire() {
        if (state.isSettled) return
        state = if (state == State.Recovering || isFinished) {
            State.NeedsDashboardRestart(running = null)
        } else {
            State.StillRunning
        }
    }

    /**
     * "Check again" on a run that ended without an outcome. A dashboard that is still silent, or
     * still on another release, leaves the card as it is; one that answers is watched again.
     */
    fun checkAgain() {
        if (state is State.NeedsDashboardRestart || state == State.StillRunning) isRechecking = true
    }

    /** Moves the limits' clocks past time nobody watched, so a gap counts as one read. */
    private fun skipUnwatched(now: Duration) {
        val unwatched = now - lastEvent - LONGEST_READ
        lastEvent = now
        if (unwatched <= Duration.ZERO) return
        lastAnswer += unwatched
        waitStarted += unwatched
        finishedAt = finishedAt?.plus(unwatched)
    }

    /** Cancel asked of the waiting run (#1910): the state shows Cancelling until the host answers. */
    fun cancelRequested() {
        if (!state.isSettled) state = State.Cancelling
    }

    private fun answered(now: Duration) {
        lastAnswer = now
        when (state) {
            State.Recovering, is State.Waiting, State.Cancelling -> state = State.Applying
            else -> Unit
        }
    }

    /** Settles a receipt this run wrote. One still running is waited on. */
    private fun finish(receipt: HermesUpdateReceipt, now: Duration) {
        when (receipt.outcome) {
            null, HermesUpdateOutcome.Running -> return
            HermesUpdateOutcome.Success -> {
                succeeded = receipt
                if (finishedAt == null) finishedAt = now
            }
            HermesUpdateOutcome.Partial -> state = State.Partial(summary())
            else -> state = State.Failed(summary())
        }
    }

    /**
     * The host's own words for a run that stopped: the last line of its update log marked as
     * a failure (✗) or a warning (⚠), else its last line, without the marker (iOS
     * `HermesUpdateMachine.summary`).
     */
    private fun summary(): String? = summaryOf(lines)

    /** A receipt other than the one the host held before this run. */
    private fun isThisRun(receipt: HermesUpdateReceipt): Boolean {
        val before = baseline ?: return true
        val started = receipt.startedAt
        val startedBefore = before.startedAt
        if (started != null && startedBefore != null) return started != startedBefore
        return receipt != before
    }

    /**
     * Whether the dashboard answers on the release the update installed. Without either
     * release, an answer is all there is to go on.
     */
    private fun isInstalled(version: String?): Boolean {
        val installed = succeeded?.postVersion
        if (version == null || installed == null) return true
        return version == installed
    }

    companion object {
        /** No answer for this long means the dashboard isn't coming back. */
        val SILENCE_LIMIT: Duration = 120.seconds

        /** How long one wait watches before it stops on what the host last said. */
        val CEILING: Duration = 600.seconds

        /**
         * The longest one read takes while the app watches: the cadence, plus a request that
         * times out and a sign-in again. A longer gap is time nobody watched.
         */
        val LONGEST_READ: Duration = 60.seconds

        /** The host's own words for a run that stopped: its last ✗ or ⚠ line, else its last line. */
        internal fun summaryOf(lines: List<String>): String? {
            val markers = setOf('\u2717', '\u26A0', '\uFE0F')
            val shown = lines.map { it.trim() }
                .filter { it.isNotEmpty() && !(it.startsWith("===") && it.endsWith("===")) }
            val marked = shown.lastOrNull { it.firstOrNull() in markers }
            val line = marked ?: shown.lastOrNull() ?: return null
            val words = line.trim { it in markers || it.isWhitespace() }
            return words.ifEmpty { null }
        }
    }
}
